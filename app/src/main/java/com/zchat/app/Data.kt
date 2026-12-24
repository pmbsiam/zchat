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

data class User(val uid: String, val name: String, val email: String, val online: Boolean, val lastSeen: Long, val photo: String = "")

data class Msg(
    val id: String, val from: String, val text: String, val fileId: String?,
    val fileName: String?, val mime: String?, val time: Long, val seen: Boolean, val pending: Boolean
)

fun chatId(a: String, b: String) = listOf(a, b).sorted().joinToString("_")

/** Telegram Bot API. Blocking calls: run them off the main thread. */
object Telegram {
    // The Bot API only lets a bot download files up to 20 MB.
    const val MAX_BYTES = 19 * 1024 * 1024

    private val http = OkHttpClient.Builder()
        .writeTimeout(2, TimeUnit.MINUTES).readTimeout(2, TimeUnit.MINUTES).build()
    private val base get() = "https://api.telegram.org/bot${BuildConfig.BOT_TOKEN}"

    private fun call(method: String, body: MultipartBody): JSONObject {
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

    fun setOnline(uid: String, online: Boolean) {
        db.collection("users").document(uid).set(
            mapOf("online" to online, "lastSeen" to System.currentTimeMillis()), SetOptions.merge()
        )
    }

    fun send(me: User, to: User, text: String, fileId: String? = null, fileName: String? = null, mime: String? = null) {
        val cid = chatId(me.uid, to.uid)
        val chat = db.collection("chats").document(cid)
        val now = System.currentTimeMillis()
        chat.set(
            mapOf(
                "members" to listOf(me.uid, to.uid).sorted(),
                "lastMessage" to (fileName ?: text).take(100),
                "lastFrom" to me.uid,
                "updatedAt" to now,
                "count_${me.uid}" to FieldValue.increment(1)
            ), SetOptions.merge()
        )
        chat.collection("messages").add(
            mapOf(
                "from" to me.uid, "text" to text, "fileId" to fileId,
                "fileName" to fileName, "mime" to mime, "time" to now, "seen" to false
            )
        )
    }
}
