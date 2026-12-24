package com.zchat.app

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class User(
    val uid: String, val name: String, val email: String, val online: Boolean,
    val lastSeen: Long, val photo: String = "", val about: String = ""
) {
    val title get() = name.ifBlank { email }
}

/** A conversation: one-to-one or group. */
data class Room(val id: String, val title: String, val members: List<String>, val isGroup: Boolean)

data class Msg(
    val id: String, val from: String, val text: String, val fileId: String?,
    val fileName: String?, val mime: String?, val time: Long, val seen: Boolean,
    val pending: Boolean, val reply: String?, val deleted: Boolean
)

fun chatId(a: String, b: String) = listOf(a, b).sorted().joinToString("_")

/** Telegram Bot API. Blocking calls: run them off the main thread. */
object Telegram {
    // The Bot API only lets a bot download files up to 20 MB.
    const val MAX_BYTES = 19 * 1024 * 1024
    val ready get() = BuildConfig.BOT_TOKEN.isNotEmpty()

    private val http = OkHttpClient.Builder()
        .writeTimeout(2, TimeUnit.MINUTES).readTimeout(2, TimeUnit.MINUTES).build()
    private val base get() = "https://api.telegram.org/bot${BuildConfig.BOT_TOKEN}"

    private fun call(method: String, body: MultipartBody): JSONObject {
        check(ready) { "এই বিল্ডে Telegram টোকেন নেই, তাই মিডিয়া কাজ করবে না" }
        http.newCall(Request.Builder().url("$base/$method").post(body).build()).execute().use {
            val json = JSONObject(it.body!!.string())
            check(json.optBoolean("ok")) { json.optString("description", "Telegram error") }
            return json.getJSONObject("result")
        }
    }

    private fun form() = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("chat_id", BuildConfig.CHANNEL_ID)

    fun backupText(caption: String) {
        call("sendMessage", form().addFormDataPart("text", caption.take(4000)).build())
    }

    fun upload(bytes: ByteArray, name: String, mime: String, caption: String): String {
        val body = form()
            .addFormDataPart("caption", caption.take(1000))
            .addFormDataPart("disable_content_type_detection", "true")
            .addFormDataPart("document", name, bytes.toRequestBody(mime.toMediaTypeOrNull()))
            .build()
        val result = call("sendDocument", body)
        val file = listOf("document", "video", "audio", "animation", "voice", "sticker")
            .firstNotNullOf { result.optJSONObject(it) }
        return file.getString("file_id")
    }

    fun download(fileId: String, target: File): File {
        if (target.exists()) return target
        val path = call("getFile", form().addFormDataPart("file_id", fileId).build()).getString("file_path")
        val url = "https://api.telegram.org/file/bot${BuildConfig.BOT_TOKEN}/$path"
        http.newCall(Request.Builder().url(url).build()).execute().use { res ->
            check(res.isSuccessful) { "Download failed" }
            val part = File(target.path + ".part")
            part.outputStream().use { res.body!!.byteStream().copyTo(it) }
            part.renameTo(target)
        }
        return target
    }
}

/** Firestore keeps the live index; Telegram keeps the backup copy and the media. */
object Store {
    val db get() = FirebaseFirestore.getInstance()
    fun chat(id: String) = db.collection("chats").document(id)

    fun setOnline(uid: String, online: Boolean) {
        db.collection("users").document(uid).set(
            mapOf("online" to online, "lastSeen" to System.currentTimeMillis()), SetOptions.merge()
        )
    }

    fun createGroup(name: String, members: List<String>, creator: User, fail: (String?) -> Unit) {
        db.collection("chats").document().set(
            mapOf(
                "isGroup" to true, "name" to name, "members" to members,
                "lastMessage" to "${creator.title} গ্রুপ খুলেছেন", "lastFrom" to creator.uid,
                "updatedAt" to System.currentTimeMillis()
            )
        ).addOnFailureListener { fail(it.message) }
    }

    fun send(
        me: User, room: Room, text: String, reply: String? = null,
        fileId: String? = null, fileName: String? = null, mime: String? = null,
        fail: (String?) -> Unit = {}
    ) {
        val now = System.currentTimeMillis()
        val data = mutableMapOf<String, Any>(
            "lastMessage" to (fileName ?: text).take(100), "lastFrom" to me.uid,
            "updatedAt" to now, "count_${me.uid}" to FieldValue.increment(1)
        )
        if (!room.isGroup) data["members"] = room.members.sorted()
        chat(room.id).set(data, SetOptions.merge()).addOnFailureListener { fail(it.message) }
        chat(room.id).collection("messages").add(
            mapOf(
                "from" to me.uid, "text" to text, "fileId" to fileId, "fileName" to fileName,
                "mime" to mime, "time" to now, "seen" to false, "reply" to reply
            )
        ).addOnFailureListener { fail(it.message) }
    }

    fun delete(room: Room, m: Msg, isLast: Boolean) {
        chat(room.id).collection("messages").document(m.id).update(
            mapOf("deleted" to true, "text" to "", "fileId" to null, "fileName" to null, "reply" to null)
        )
        if (isLast) chat(room.id).update("lastMessage", "মেসেজ মুছে ফেলা হয়েছে")
    }
}
