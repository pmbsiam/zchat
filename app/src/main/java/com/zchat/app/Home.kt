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
private data class Group(val id: String, val name: String, val members: List<String>)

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
    var groups by remember { mutableStateOf(listOf<Group>()) }
    var groupId by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var groupName by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var about by remember { mutableStateOf<String?>(null) }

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
                    it.getString("photo") ?: "", it.getString("about") ?: ""
                )
            }
        }
        var first = true
        var newest = 0L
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
                groups = snap.documents.filter { it.getBoolean("isGroup") == true }.map {
                    Group(
                        it.id, it.getString("name") ?: "",
                        (it.get("members") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                    )
                }
                val incoming = snap.documentChanges.any {
                    it.type != DocumentChange.Type.REMOVED && it.document.getString("lastFrom") != uid &&
                        (it.document.getLong("updatedAt") ?: 0) > newest
                }
                newest = maxOf(newest, snap.documents.maxOfOrNull { it.getLong("updatedAt") ?: 0 } ?: 0)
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

    val group = groups.find { it.id == groupId }
    if (me != null && peer != null) {
        BackHandler { peerId = null }
        Chat(me, Room(chatId(uid, peer.uid), peer.title, listOf(uid, peer.uid), false),
            status(peer) + if (peer.about.isNotBlank()) " · ${peer.about}" else "", users) { peerId = null }
        return
    }
    if (me != null && group != null) {
        BackHandler { groupId = null }
        Chat(me, Room(group.id, group.name, group.members, true),
            users.filter { it.uid in group.members }.joinToString { it.title }, users) { groupId = null }
        return
    }

    if (creating && me != null) AlertDialog(
        onDismissRequest = { creating = false },
        title = { Text("নতুন গ্রুপ") },
        text = {
            Column {
                OutlinedTextField(groupName, { groupName = it }, placeholder = { Text("গ্রুপের নাম") })
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(users.filter { it.uid != uid }, key = { it.uid }) { u ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                picked = if (u.uid in picked) picked - u.uid else picked + u.uid
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(u.uid in picked, null)
                            Spacer(Modifier.width(8.dp))
                            Text(u.title)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                Store.createGroup(groupName.trim(), picked.toList() + uid, me) { toast(it) }
                creating = false; groupName = ""; picked = emptySet()
            }, enabled = groupName.isNotBlank() && picked.isNotEmpty()) { Text("তৈরি করুন") }
        },
        dismissButton = { TextButton({ creating = false }) { Text("বাতিল") } }
    )

    Scaffold(
        floatingActionButton = {
            if (tab == 0) ExtendedFloatingActionButton({ creating = true }) { Text("+ গ্রুপ") }
        },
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
                    val shownGroups = groups.filter { it.name.contains(query, true) }
                        .sortedByDescending { previews[it.id]?.time ?: 0 }
                    if (list.isEmpty() && shownGroups.isEmpty()) Empty("এখনো কেউ নেই। আরেকজন তাঁর Google অ্যাকাউন্ট দিয়ে Z chat-এ লগইন করলে এখানে দেখা যাবে।")
                    else LazyColumn {
                        items(shownGroups, key = { it.id }) { g ->
                            val p = previews[g.id]
                            ListItem(
                                leadingContent = { Text("👥", fontSize = 30.sp) },
                                headlineContent = { Text(g.name) },
                                supportingContent = { Text(p?.text ?: "", maxLines = 1) },
                                trailingContent = { if (p != null) Text(shortTime(p.time)) },
                                modifier = Modifier.clickable { groupId = g.id }
                            )
                        }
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
                1 -> me?.let { Statuses(it) }
                2 -> Empty("অডিও ও ভিডিও কল পরে যোগ হবে")
                else -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    me?.let {
                        Avatar(it, 96)
                        Spacer(Modifier.height(12.dp))
                        Text(it.name, fontSize = 20.sp)
                        Text(it.email, color = Color.Gray)
                    }
                    Spacer(Modifier.height(16.dp))
                    OutlinedTextField(
                        about ?: me?.about ?: "", { about = it }, Modifier.fillMaxWidth(),
                        label = { Text("About") }
                    )
                    TextButton({
                        Store.db.collection("users").document(uid)
                            .set(mapOf("about" to (about ?: "").trim()), SetOptions.merge())
                            .addOnSuccessListener { toast("সেভ হয়েছে") }
                    }, enabled = about != null) { Text("সেভ করুন") }
                    Spacer(Modifier.height(24.dp))
                    Button(logout) { Text("লগআউট") }
                }
            }
        }
    }
}
