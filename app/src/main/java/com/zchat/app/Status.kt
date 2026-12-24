package com.zchat.app

import android.graphics.BitmapFactory
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class Status(
    val id: String, val uid: String, val name: String, val text: String, val fileId: String?, val time: Long
)

/** Text and photo updates that disappear from the list after 24 hours. */
@Composable
fun MainActivity.Statuses(me: User) {
    var list by remember { mutableStateOf(listOf<Status>()) }
    var draft by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf<Status?>(null) }
    var photo by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        val listener = Store.db.collection("statuses")
            .whereGreaterThan("time", System.currentTimeMillis() - 86_400_000)
            .addSnapshotListener { snap, e ->
                if (e != null) toast(e.message)
                if (snap != null) list = snap.documents.map {
                    Status(
                        it.id, it.getString("uid") ?: "", it.getString("name") ?: "",
                        it.getString("text") ?: "", it.getString("fileId"), it.getLong("time") ?: 0
                    )
                }.sortedByDescending { it.time }
            }
        onDispose { listener.remove() }
    }

    fun post(text: String, fileId: String?) {
        Store.db.collection("statuses").add(
            mapOf(
                "uid" to me.uid, "name" to me.title, "text" to text,
                "fileId" to fileId, "time" to System.currentTimeMillis()
            )
        ).addOnFailureListener { toast(it.message) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val id = withContext(Dispatchers.IO) {
                    val (bytes, name, mime) = readFile(uri)
                    Telegram.upload(bytes, name, mime, "স্ট্যাটাস: ${me.title} <${me.email}>")
                }
                post(draft.trim(), id)
                draft = ""
            } catch (e: Exception) {
                toast(e.message)
            }
            busy = false
        }
    }

    shown?.let { s ->
        LaunchedEffect(s.id) {
            photo = null
            if (s.fileId != null) photo = withContext(Dispatchers.IO) {
                runCatching { Telegram.download(s.fileId, File(cacheDir, "status_${s.id}")) }
                    .getOrNull()
            }
        }
        AlertDialog(
            onDismissRequest = { shown = null },
            title = { Text(s.name) },
            text = {
                Column {
                    val bitmap = remember(photo) {
                        photo?.let { BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = 2 }) }
                    }
                    if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 400.dp))
                    else if (s.fileId != null) Text("ছবি লোড হচ্ছে…")
                    Text(s.text)
                }
            },
            confirmButton = { TextButton({ shown = null }) { Text("বন্ধ") } },
            dismissButton = {
                if (s.uid == me.uid) TextButton({
                    Store.db.collection("statuses").document(s.id).delete()
                    shown = null
                }) { Text("ডিলিট") }
            }
        )
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), placeholder = { Text("স্ট্যাটাস লিখুন") })
        Row {
            TextButton({ post(draft.trim(), null); draft = "" }, enabled = draft.isNotBlank()) { Text("পোস্ট করুন") }
            TextButton({ picker.launch("image/*") }, enabled = !busy) { Text("📷 ছবি") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn {
            items(list, key = { it.id }) { s ->
                ListItem(
                    headlineContent = { Text(if (s.uid == me.uid) "আমার স্ট্যাটাস" else s.name) },
                    supportingContent = { Text(if (s.fileId != null) "📷 ${s.text}" else s.text, maxLines = 1) },
                    trailingContent = { Text(DateFormat.format("h:mm a", s.time).toString()) },
                    modifier = Modifier.clickable { shown = s }
                )
            }
        }
    }
}
