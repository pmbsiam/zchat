package com.zchat.app

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val Violet = Color(0xFFB39DFF)

class MainActivity : ComponentActivity() {
    private val auth get() = FirebaseAuth.getInstance()
    var foreground by mutableStateOf(false)
        private set

    override fun onStart() {
        super.onStart(); foreground = true
    }

    override fun onStop() {
        foreground = false
        auth.currentUser?.let { Store.setOnline(it.uid, false) }
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Violet)) {
                Surface(Modifier.fillMaxSize().safeDrawingPadding()) { App() }
            }
        }
    }

    @Composable
    private fun App() {
        var uid by remember { mutableStateOf(auth.currentUser?.uid) }
        if (uid == null) Login { uid = auth.currentUser?.uid } else Home(uid!!) {
            Store.setOnline(uid!!, false)
            auth.signOut()
            googleClient().signOut()
            uid = null
        }
    }

    private fun googleClient() = GoogleSignIn.getClient(
        this, GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(getString(R.string.default_web_client_id)).requestEmail().build()
    )

    fun toast(text: String?) = Toast.makeText(this, text ?: "Error", Toast.LENGTH_LONG).show()

    @Composable
    private fun Login(done: () -> Unit) {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            try {
                val account = GoogleSignIn.getSignedInAccountFromIntent(res.data)
                    .getResult(Exception::class.java)
                auth.signInWithCredential(GoogleAuthProvider.getCredential(account.idToken, null))
                    .addOnSuccessListener {
                        val u = it.user!!
                        Store.db.collection("users").document(u.uid).set(
                            mapOf("name" to (u.displayName ?: ""), "email" to (u.email ?: "")), SetOptions.merge()
                        )
                        done()
                    }
                    .addOnFailureListener { toast(it.message) }
            } catch (e: Exception) {
                toast("Login failed: ${e.message}")
            }
        }
        Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Z chat", fontSize = 40.sp, color = Violet)
            Spacer(Modifier.height(32.dp))
            Button({ launcher.launch(googleClient().signInIntent) }) { Text("Google দিয়ে লগইন") }
        }
    }

    @Composable
    fun Chat(me: User, peer: User, status: String, back: () -> Unit) {
        var messages by remember { mutableStateOf(listOf<Msg>()) }
        var draft by remember { mutableStateOf("") }
        var sending by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val cid = chatId(me.uid, peer.uid)
        val header = "${me.name} <${me.email}> → ${peer.name} <${peer.email}>"

        DisposableEffect(cid, foreground) {
            val listener = Store.db.collection("chats").document(cid).collection("messages")
                .orderBy("time").limitToLast(200)
                .addSnapshotListener(MetadataChanges.INCLUDE) { snap, _ ->
                    if (snap == null) return@addSnapshotListener
                    messages = snap.documents.map {
                        Msg(
                            it.id, it.getString("from") ?: "", it.getString("text") ?: "",
                            it.getString("fileId"), it.getString("fileName"), it.getString("mime"),
                            it.getLong("time") ?: 0, it.getBoolean("seen") == true, it.metadata.hasPendingWrites()
                        )
                    }
                    if (foreground) snap.documents
                        .filter { it.getString("from") != me.uid && it.getBoolean("seen") != true }
                        .forEach { it.reference.update("seen", true) }
                }
            onDispose { listener.remove() }
        }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            sending = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                        var name = "file"
                        contentResolver.query(uri, null, null, null, null)?.use {
                            if (it.moveToFirst()) name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                        }
                        val bytes = contentResolver.openInputStream(uri)!!.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                check(out.size() <= Telegram.MAX_BYTES) { "ফাইল ১৯ MB-র বেশি" }
                            }
                            out.toByteArray()
                        }
                        val fileId = Telegram.upload(bytes, name, mime, header)
                        Store.send(me, peer, "", fileId, name, mime)
                    }
                } catch (e: Exception) {
                    toast(e.message)
                }
                sending = false
            }
        }

        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(back) { Text("←", fontSize = 22.sp) }
                Column(Modifier.weight(1f)) {
                    Text(peer.name.ifBlank { peer.email }, fontSize = 18.sp)
                    Text(status, fontSize = 12.sp)
                }
                TextButton({ toast("অডিও কল শীঘ্রই আসছে") }) { Text("📞") }
                TextButton({ toast("ভিডিও কল শীঘ্রই আসছে") }) { Text("🎥") }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true) {
                items(messages.asReversed(), key = { it.id }) { Bubble(it, it.from == me.uid) }
            }
            if (sending) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ picker.launch("*/*") }, enabled = !sending) { Text("📎") }
                OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("মেসেজ লিখুন") })
                TextButton({
                    val text = draft.trim()
                    if (text.isEmpty()) return@TextButton
                    draft = ""
                    Store.send(me, peer, text)
                    scope.launch(Dispatchers.IO) { runCatching { Telegram.backupText("$header\n$text") } }
                }) { Text("পাঠান") }
            }
        }
    }

    @Composable
    private fun Bubble(m: Msg, mine: Boolean) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var file by remember(m.id) { mutableStateOf<File?>(null) }
        val isImage = m.mime?.startsWith("image/") == true
        fun target() = File(cacheDir, "${m.id}_${(m.fileName ?: "file").replace('/', '_')}")

        LaunchedEffect(m.id) {
            if (isImage && m.fileId != null) file = withContext(Dispatchers.IO) {
                runCatching { Telegram.download(m.fileId, target()) }.getOrNull()
            }
        }
        fun open() = scope.launch {
            try {
                val f = withContext(Dispatchers.IO) { Telegram.download(m.fileId!!, target()) }
                val uri = FileProvider.getUriForFile(context, "$packageName.files", f)
                startActivity(
                    Intent(Intent.ACTION_VIEW).setDataAndType(uri, m.mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                )
            } catch (e: Exception) {
                toast(e.message)
            }
        }

        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
            Column(
                Modifier.widthIn(max = 280.dp)
                    .background(if (mine) Color(0xFF4A2F8F) else Color(0xFF22262B), RoundedCornerShape(12.dp))
                    .clickable(enabled = m.fileId != null) { open() }
                    .padding(10.dp)
            ) {
                if (m.fileId != null) {
                    val bitmap = remember(file) {
                        file?.takeIf { isImage }?.let {
                            BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = 4 })
                        }
                    }
                    if (bitmap != null) Image(bitmap.asImageBitmap(), m.fileName, Modifier.fillMaxWidth())
                    else Text("📄 ${m.fileName}")
                } else Text(m.text)
                val tick = if (!mine) "" else if (m.pending) " 🕓" else if (m.seen) " ✓✓" else " ✓"
                Text(DateFormat.format("h:mm a", m.time).toString() + tick, fontSize = 10.sp)
            }
        }
    }
}
