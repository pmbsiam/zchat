package com.zchat.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun MainActivity.Chat(me: User, room: Room, subtitle: String, users: List<User>, back: () -> Unit) {
    var messages by remember(room.id) { mutableStateOf(listOf<Msg>()) }
    var draft by remember(room.id) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var replyTo by remember(room.id) { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Msg?>(null) }
    var typing by remember(room.id) { mutableStateOf(mapOf<String, Long>()) }
    var tick by remember { mutableStateOf(System.currentTimeMillis()) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    val voiceFile = remember { File(cacheDir, "voice.m4a") }
    val scope = rememberCoroutineScope()

    fun name(uid: String) = users.find { it.uid == uid }?.title ?: ""
    val header = "${me.title} <${me.email}> → ${room.title}"

    LaunchedEffect(Unit) { while (true) { delay(3000); tick = System.currentTimeMillis() } }

    DisposableEffect(room.id, foreground) {
        val messageListener = Store.chat(room.id).collection("messages")
            .orderBy("time").limitToLast(300)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snap, _ ->
                if (snap == null) return@addSnapshotListener
                messages = snap.documents.map {
                    Msg(
                        it.id, it.getString("from") ?: "", it.getString("text") ?: "",
                        it.getString("fileId"), it.getString("fileName"), it.getString("mime"),
                        it.getLong("time") ?: 0, it.getBoolean("seen") == true,
                        it.metadata.hasPendingWrites(), it.getString("reply"), it.getBoolean("deleted") == true
                    )
                }
                if (foreground) snap.documents
                    .filter { it.getString("from") != me.uid && it.getBoolean("seen") != true }
                    .forEach { it.reference.update("seen", true) }
            }
        val chatListener = Store.chat(room.id).addSnapshotListener { snap, _ ->
            typing = snap?.data?.entries
                ?.filter { it.key.startsWith("typing_") && it.key != "typing_${me.uid}" }
                ?.associate { it.key.removePrefix("typing_") to (it.value as? Long ?: 0L) } ?: emptyMap()
        }
        onDispose { messageListener.remove(); chatListener.remove() }
    }
    DisposableEffect(Unit) { onDispose { recorder?.release() } }

    // Tell the others that I am typing, at most once every few seconds.
    val typingStamp = if (draft.isBlank()) 0L else tick
    LaunchedEffect(typingStamp) {
        if (typingStamp != 0L && messages.isNotEmpty()) Store.chat(room.id)
            .set(mapOf("typing_${me.uid}" to System.currentTimeMillis()), SetOptions.merge())
    }

    fun sendFile(read: () -> Triple<ByteArray, String, String>) {
        sending = true
        val reply = replyTo
        replyTo = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val (bytes, fileName, mime) = read()
                    val fileId = Telegram.upload(bytes, fileName, mime, header)
                    Store.send(me, room, "", reply, fileId, fileName, mime)
                }
            } catch (e: Exception) {
                toast(e.message)
            }
            sending = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) sendFile { readFile(uri) }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) toast("এবার 🎤 চেপে রেকর্ড শুরু করুন")
    }

    fun toggleRecording() {
        val active = recorder
        if (active != null) {
            recorder = null
            val ok = runCatching { active.stop() }.isSuccess
            active.release()
            if (ok) sendFile { Triple(voiceFile.readBytes(), "voice_${System.currentTimeMillis()}.m4a", "audio/mp4") }
        } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            try {
                @Suppress("DEPRECATION")
                val r = MediaRecorder()
                r.setAudioSource(MediaRecorder.AudioSource.MIC)
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setOutputFile(voiceFile.path)
                r.prepare()
                r.start()
                recorder = r
            } catch (e: Exception) {
                toast(e.message)
            }
        }
    }

    selected?.let { m ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("মেসেজ") },
            text = { Text(m.fileName ?: m.text, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton({
                    replyTo = "${name(m.from)}: ${m.fileName ?: m.text}".take(80)
                    selected = null
                }) { Text("রিপ্লাই") }
            },
            dismissButton = {
                if (m.from == me.uid) TextButton({
                    Store.delete(room, m, m.id == messages.lastOrNull()?.id)
                    selected = null
                }) { Text("সবার জন্য ডিলিট") }
            }
        )
    }

    val typers = typing.filter { tick - it.value < 6000 }.keys
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(back) { Text("←", fontSize = 22.sp) }
            Column(Modifier.weight(1f)) {
                Text(room.title, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (typers.isEmpty()) subtitle
                    else if (room.isGroup) "${name(typers.first())} টাইপ করছেন…" else "টাইপ করছেন…",
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            TextButton({ toast("অডিও কল শীঘ্রই আসছে") }) { Text("📞") }
            TextButton({ toast("ভিডিও কল শীঘ্রই আসছে") }) { Text("🎥") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true) {
            items(messages.asReversed(), key = { it.id }) { m ->
                Bubble(m, m.from == me.uid, if (room.isGroup && m.from != me.uid) name(m.from) else null) { selected = m }
            }
        }
        if (sending) LinearProgressIndicator(Modifier.fillMaxWidth())
        replyTo?.let {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("↩ $it", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.Gray)
                TextButton({ replyTo = null }) { Text("✕") }
            }
        }
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ picker.launch("*/*") }, enabled = !sending) { Text("📎") }
            OutlinedTextField(
                draft, { draft = it }, Modifier.weight(1f), maxLines = 5,
                placeholder = { Text(if (recorder != null) "রেকর্ড হচ্ছে… ⏹ চাপলে যাবে" else "মেসেজ লিখুন") }
            )
            if (draft.isBlank()) TextButton({ toggleRecording() }, enabled = !sending) {
                Text(if (recorder != null) "⏹" else "🎤", fontSize = 20.sp)
            } else TextButton({
                val text = draft.trim()
                draft = ""
                Store.send(me, room, text, replyTo) { toast(it) }
                replyTo = null
                if (Telegram.ready) scope.launch(Dispatchers.IO) {
                    runCatching { Telegram.backupText("$header\n$text") }
                }
            }) { Text("পাঠান") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MainActivity.Bubble(m: Msg, mine: Boolean, sender: String?, select: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember(m.id) { mutableStateOf<File?>(null) }
    var player by remember(m.id) { mutableStateOf<MediaPlayer?>(null) }
    val isImage = m.mime?.startsWith("image/") == true
    val isAudio = m.mime?.startsWith("audio/") == true
    fun target() = File(cacheDir, "${m.id}_${(m.fileName ?: "file").replace('/', '_')}")

    LaunchedEffect(m.id, m.fileId) {
        if (isImage && m.fileId != null) file = withContext(Dispatchers.IO) {
            runCatching { Telegram.download(m.fileId, target()) }.getOrNull()
        }
    }
    DisposableEffect(m.id) { onDispose { player?.release() } }

    fun open() {
        val id = m.fileId ?: return
        player?.let {
            it.release()
            player = null
            return
        }
        scope.launch {
            try {
                val f = withContext(Dispatchers.IO) { Telegram.download(id, target()) }
                if (isAudio) {
                    player = MediaPlayer().apply {
                        setDataSource(f.path)
                        setOnCompletionListener { it.release(); player = null }
                        prepare()
                        start()
                    }
                } else {
                    val uri = FileProvider.getUriForFile(context, "$packageName.files", f)
                    startActivity(
                        Intent(Intent.ACTION_VIEW).setDataAndType(uri, m.mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    )
                }
            } catch (e: Exception) {
                toast(e.message)
            }
        }
    }

    Box(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Column(
            Modifier.widthIn(max = 290.dp)
                .background(if (mine) Color(0xFF4A2F8F) else Color(0xFF22262B), RoundedCornerShape(12.dp))
                .combinedClickable(onClick = { open() }, onLongClick = { if (!m.deleted) select() })
                .padding(10.dp)
        ) {
            if (sender != null) Text(sender, fontSize = 12.sp, color = Color(0xFF7FD1FF))
            if (m.reply != null) Text("↩ ${m.reply}", fontSize = 12.sp, color = Color(0xFFBBBBBB), maxLines = 2)
            if (m.deleted) Text("🚫 মেসেজ মুছে ফেলা হয়েছে", color = Color.Gray)
            else if (m.fileId != null) {
                val bitmap = remember(file) {
                    file?.takeIf { isImage }?.let {
                        BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = 4 })
                    }
                }
                if (bitmap != null) Image(bitmap.asImageBitmap(), m.fileName, Modifier.fillMaxWidth())
                else if (isAudio) Text(if (player != null) "⏸ ভয়েস মেসেজ" else "▶ ভয়েস মেসেজ")
                else Text("📄 ${m.fileName}")
            } else Text(m.text)
            val ticks = if (!mine) "" else if (m.pending) " 🕓" else if (m.seen) " ✓✓" else " ✓"
            Text(DateFormat.format("h:mm a", m.time).toString() + ticks, fontSize = 10.sp, color = Color.LightGray)
        }
    }
}
