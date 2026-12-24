package com.zchat.app

import android.media.RingtoneManager
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.delay

private data class Preview(val text: String, val time: Long, val mine: Boolean)

@Composable
private fun Avatar(user: User, size: Int = 52) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(Color(0xFF4A2F8F)),
        contentAlignment = Alignment.Center
    ) {
        Text(user.name.ifBlank { user.email }.take(1).uppercase(), fontSize = (size / 2.5).sp, color = Color.White)
        if (user.photo.isNotBlank()) AsyncImage(
            user.photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop
        )
    }
}

private fun shortTime(time: Long): String =
    if (DateUtils.isToday(time)) DateFormat.format("h:mm a", time).toString()
    else DateFormat.format("dd/MM/yy", time).toString()

@Composable
private fun Empty(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = Color.Gray)
    }
}

@Composable
fun MainActivity.Home(uid: String, logout: () -> Unit) {
    var users by remember { mutableStateOf(listOf<User>()) }
    var previews by remember { mutableStateOf(mapOf<String, Preview>()) }
    var peerId by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(0) }

    LaunchedEffect(foreground) {
        FirebaseAuth.getInstance().currentUser?.let { u ->
            Store.db.collection("users").document(u.uid).set(
                mapOf(
                    "name" to (u.displayName ?: ""), "email" to (u.email ?: ""),
                    "photo" to (u.photoUrl?.toString() ?: "")
                ), SetOptions.merge()
            ).addOnFailureListener { error = it.message }
        }
        while (foreground) {
            Store.setOnline(uid, true)
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }

    DisposableEffect(uid) {
        val userListener = Store.db.collection("users").addSnapshotListener { snap, e ->
            if (e != null) error = e.message
            if (snap != null) users = snap.documents.map {
                User(
                    it.id, it.getString("name") ?: "", it.getString("email") ?: "",
                    it.getBoolean("online") == true, it.getLong("lastSeen") ?: 0,
                    it.getString("photo") ?: ""
                )
            }
        }
        var first = true
        val chatListener = Store.db.collection("chats").whereArrayContains("members", uid)
            .addSnapshotListener { snap, e ->
                if (e != null) error = e.message
                if (snap == null) return@addSnapshotListener
                previews = snap.documents.associate {
                    it.id to Preview(
                        it.getString("lastMessage") ?: "", it.getLong("updatedAt") ?: 0,
                        it.getString("lastFrom") == uid
                    )
                }
                val incoming = snap.documentChanges.any {
                    it.type != DocumentChange.Type.REMOVED && it.document.getString("lastFrom") != uid
                }
                if (!first && incoming && foreground) {
                    val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    RingtoneManager.getRingtone(this@Home, sound)?.play()
                }
                first = false
            }
        onDispose { userListener.remove(); chatListener.remove() }
    }

    val me = users.find { it.uid == uid }
    val peer = users.find { it.uid == peerId }
    fun status(u: User) = when {
        u.online && now - u.lastSeen < 70_000 -> "অনলাইন"
        u.lastSeen == 0L -> "অফলাইন"
        else -> "শেষ দেখা " + DateFormat.format("dd MMM, h:mm a", u.lastSeen)
    }

    if (me != null && peer != null) {
        BackHandler { peerId = null }
        Chat(me, peer, status(peer)) { peerId = null }
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                listOf("💬" to "চ্যাট", "⭕" to "আপডেট", "📞" to "কল", "👤" to "আমি").forEachIndexed { i, item ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i },
                        icon = { Text(item.first, fontSize = 20.sp) }, label = { Text(item.second) }
                    )
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text("Z chat", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
            error?.let {
                Text("সমস্যা: $it", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
            }
            when (tab) {
                0 -> {
                    OutlinedTextField(
                        query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        placeholder = { Text("খুঁজুন") }, singleLine = true, shape = RoundedCornerShape(28.dp)
                    )
                    val list = users.filter {
                        it.uid != uid && (it.name.contains(query, true) || it.email.contains(query, true))
                    }.sortedByDescending { previews[chatId(uid, it.uid)]?.time ?: 0 }
                    if (list.isEmpty()) Empty("এখনো কেউ নেই। আরেকজন তাঁর Google অ্যাকাউন্ট দিয়ে Z chat-এ লগইন করলে এখানে দেখা যাবে।")
                    else LazyColumn {
                        items(list, key = { it.uid }) { u ->
                            val p = previews[chatId(uid, u.uid)]
                            Row(
                                Modifier.fillMaxWidth().clickable { peerId = u.uid }.padding(16.dp, 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Avatar(u)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Row {
                                        Text(u.name.ifBlank { u.email }, Modifier.weight(1f), fontSize = 17.sp,
                                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (p != null) Text(shortTime(p.time), fontSize = 12.sp, color = Color.Gray)
                                    }
                                    Text(
                                        if (p == null) status(u) else (if (p.mine) "আপনি: " else "") + p.text,
                                        fontSize = 14.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                1 -> Empty("স্ট্যাটাস আপডেট এখনো তৈরি হয়নি")
                2 -> Empty("অডিও ও ভিডিও কল পরে যোগ হবে")
                else -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    me?.let {
                        Avatar(it, 96)
                        Spacer(Modifier.height(12.dp))
                        Text(it.name, fontSize = 20.sp)
                        Text(it.email, color = Color.Gray)
                    }
                    Spacer(Modifier.height(24.dp))
                    Button(logout) { Text("লগআউট") }
                }
            }
        }
    }
}
