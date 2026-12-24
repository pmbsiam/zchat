package com.zchat.app

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider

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

    /** Reads a picked file. Blocking: call off the main thread. */
    fun readFile(uri: Uri): Triple<ByteArray, String, String> {
        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
        var name = "file"
        contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
        }
        val out = java.io.ByteArrayOutputStream()
        contentResolver.openInputStream(uri)!!.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                check(out.size() <= Telegram.MAX_BYTES) { "ফাইল ১৯ MB-র বেশি" }
            }
        }
        return Triple(out.toByteArray(), name, mime)
    }

    @Composable
    private fun Login(done: () -> Unit) {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            try {
                val account = GoogleSignIn.getSignedInAccountFromIntent(res.data)
                    .getResult(Exception::class.java)
                auth.signInWithCredential(GoogleAuthProvider.getCredential(account.idToken, null))
                    .addOnSuccessListener { done() }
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
}
