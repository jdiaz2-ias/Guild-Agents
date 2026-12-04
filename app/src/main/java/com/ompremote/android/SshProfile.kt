package com.ompremote.android

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Base64
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

internal class SshProfile(private val context: Context) {
    data class Endpoint(val host: String, val port: Int, val user: String, val pin: String)

    private companion object {
        val identityLock = Any()
    }

    private val prefs = context.getSharedPreferences("ssh", Context.MODE_PRIVATE)

    fun endpoint(): Endpoint? = Endpoint(
        prefs.getString("host", "").orEmpty(),
        prefs.getInt("port", 22),
        prefs.getString("user", "").orEmpty(),
        prefs.getString("pin", "").orEmpty(),
    ).takeIf { it.host.isNotEmpty() }

    fun configure(activity: ComponentActivity, onSaved: () -> Unit) {
        val current = endpoint()
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 0, 32, 0)
        }
        fun field(label: String, value: String?) = EditText(activity).apply {
            hint = label
            setSingleLine()
            setText(value.orEmpty())
            form.addView(this)
        }
        val host = field("Mac IP address or hostname", current?.host)
        val port = field("SSH port", (current?.port ?: 22).toString())
        val user = field("Mac username", current?.user)
        val pin = field("Mac SHA256 fingerprint", current?.pin)
        val dialog = AlertDialog.Builder(activity).setTitle("SSH Settings")
            .setView(form)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Copy public key", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val address = host.text.toString().trim()
            val number = port.text.toString().trim().toIntOrNull()
            val username = user.text.toString().trim()
            val fingerprint = pin.text.toString().trim()
            when {
                address.isEmpty() || address.any(Char::isWhitespace) -> host.error = "Enter the SSH host"
                number == null || number !in 1..65535 -> port.error = "Enter a valid port"
                username.isEmpty() -> user.error = "Enter the SSH username"
                !fingerprint.matches(Regex("SHA256:[A-Za-z0-9+/]{43}")) -> pin.error = "Enter the Ed25519 fingerprint"
                else -> {
                    prefs.edit().putString("host", address).putInt("port", number)
                        .putString("user", username).putString("pin", fingerprint).apply()
                    dialog.dismiss()
                    onSaved()
                }
            }
        }
        val copy = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        copy.setOnClickListener {
            copy.isEnabled = false
            activity.lifecycleScope.launch {
                try {
                    val publicKey = withContext(Dispatchers.IO) {
                        val jsch = JSch()
                        val key = KeyPair.load(jsch, identity(jsch).path)
                        try {
                            "ssh-rsa ${Base64.encodeToString(key.publicKeyBlob, Base64.NO_WRAP)} omp-remote-android"
                        } finally {
                            key.dispose()
                        }
                    }
                    activity.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Guild Agents public key", publicKey))
                    Toast.makeText(activity, "Public key copied", Toast.LENGTH_SHORT).show()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Toast.makeText(activity, "Could not prepare the key: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    copy.isEnabled = true
                }
            }
        }
    }

    private fun identity(jsch: JSch): File = synchronized(identityLock) {
        val file = File(context.noBackupFilesDir, "ssh_device_rsa")
        if (!file.exists()) {
            val temporary = File.createTempFile("identity", ".tmp", context.noBackupFilesDir)
            try {
                val key = KeyPair.genKeyPair(jsch, KeyPair.RSA, 3072)
                try {
                    key.writePrivateKey(temporary.path)
                    check(temporary.renameTo(file)) { "Could not save the SSH identity" }
                } finally {
                    key.dispose()
                }
            } finally {
                temporary.delete()
            }
        }
        file
    }

    fun session(endpoint: Endpoint): com.jcraft.jsch.Session {
        JSch.setConfig("ssh-ed25519", "com.jcraft.jsch.bc.SignatureEd25519")
        val jsch = JSch()
        jsch.addIdentity(identity(jsch).path)
        jsch.hostKeyRepository = object : HostKeyRepository by jsch.hostKeyRepository {
            override fun check(host: String, key: ByteArray): Int {
                val hash = MessageDigest.getInstance("SHA-256").digest(key)
                val actual = "SHA256:${Base64.encodeToString(hash, Base64.NO_WRAP or Base64.NO_PADDING)}"
                return if (actual == endpoint.pin) HostKeyRepository.OK else HostKeyRepository.CHANGED
            }
        }
        return jsch.getSession(endpoint.user, endpoint.host, endpoint.port).apply {
            setConfig("StrictHostKeyChecking", "yes")
            setConfig("server_host_key", "ssh-ed25519")
            setConfig("PreferredAuthentications", "publickey")
            setServerAliveInterval(15_000)
        }
    }
}
