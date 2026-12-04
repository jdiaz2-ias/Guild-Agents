package com.ompremote.android

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.lifecycleScope
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

private const val UPDATE_DIRECTORY = "Documents/guild-agents-updates"
private const val MANIFEST_LIMIT = 4096L
private const val APK_LIMIT = 256L * 1024 * 1024

internal data class LocalRelease(val code: Long, val name: String, val apk: String, val size: Long, val sha256: String) {
    companion object {
        fun parse(json: String): LocalRelease {
            val manifest = JSONObject(json)
            val code = manifest.getLong("versionCode")
            val name = manifest.getString("versionName")
            val apk = manifest.getString("apk")
            val size = manifest.getLong("size")
            val hash = manifest.getString("sha256")
            require(code > 0 && name.length in 1..64 && name.none(Char::isISOControl) &&
                apk == "OMPRemote-$code-debug.apk" && size in 1..APK_LIMIT &&
                hash.matches(Regex("[a-f0-9]{64}"))) { "Invalid update manifest." }
            return LocalRelease(code, name, apk, size, hash)
        }
    }

    fun verifyAndCopy(input: InputStream, output: OutputStream) {
        val digest = MessageDigest.getInstance("SHA-256")
        val count = copyBounded(input, output, size, digest)
        val expected = ByteArray(32) { sha256.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        require(count == size && MessageDigest.isEqual(digest.digest(), expected)) {
            "APK integrity check failed. Check the published file and manifest on your Mac."
        }
    }
}

private fun copyBounded(input: InputStream, output: OutputStream, limit: Long, digest: MessageDigest? = null): Long {
    val buffer = ByteArray(8192)
    var total = 0L
    while (true) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val count = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - total + 1).toInt())
        if (count == -1) return total
        total += count
        require(total <= limit) { "Update file exceeds its expected size." }
        digest?.update(buffer, 0, count)
        output.write(buffer, 0, count)
    }
}

internal class LocalUpdates(private val activity: ComponentActivity, private val profile: SshProfile) {
    private var operation: Job? = null
    private var pendingInstall: (() -> Unit)? = null
    private val network = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) check() else message("Allow local network access to check for updates on your Mac.")
    }
    private val installPermission = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val resume = pendingInstall
        pendingInstall = null
        if (activity.packageManager.canRequestPackageInstalls()) resume?.invoke()
    }

    @Suppress("DEPRECATION")
    fun check() {
        if (operation?.isActive == true) return
        val endpoint = profile.endpoint() ?: return message("Configure SSH Settings before checking for updates.")
        if (Build.VERSION.SDK_INT >= 37 && activity.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") !=
            PackageManager.PERMISSION_GRANTED
        ) {
            network.launch("android.permission.ACCESS_LOCAL_NETWORK")
            return
        }
        val installed = PackageInfoCompat.getLongVersionCode(activity.packageManager.getPackageInfo(activity.packageName, 0))
        runOperation("Checking your Mac…") {
            val release = onMac(endpoint) { sftp ->
                val input = try {
                    sftp.get("$UPDATE_DIRECTORY/omp-remote-update.json")
                } catch (e: SftpException) {
                    if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) return@onMac null
                    throw e
                }
                input.use {
                    val content = ByteArrayOutputStream()
                    copyBounded(it, content, MANIFEST_LIMIT)
                    LocalRelease.parse(content.toString("UTF-8"))
                }
            }
            when {
                release == null -> ({ message("No update has been published in $UPDATE_DIRECTORY on your Mac.") })
                release.code <= installed -> ({ message("You're up to date.") })
                else -> ({ offer(endpoint, release) })
            }
        }
    }

    private fun offer(endpoint: SshProfile.Endpoint, release: LocalRelease) {
        AlertDialog.Builder(activity).setTitle("Guild Agents ${release.name} is available")
            .setMessage("Download from your Mac and open the Android installer?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download and install") { _, _ ->
                if (activity.packageManager.canRequestPackageInstalls()) download(endpoint, release)
                else AlertDialog.Builder(activity).setTitle("Allow app updates")
                    .setMessage("Allow Guild Agents to install apps in Android Settings, then return to continue.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Open settings") { _, _ ->
                        pendingInstall = { download(endpoint, release) }
                        installPermission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.fromParts("package", activity.packageName, null)))
                    }.show()
            }.show()
    }

    @Suppress("DEPRECATION")
    private fun download(endpoint: SshProfile.Endpoint, release: LocalRelease) {
        runOperation("Downloading Guild Agents ${release.name}…") {
            val file = File(activity.cacheDir, "local-update/update.apk")
            onMac(endpoint) { sftp ->
                file.parentFile!!.mkdirs()
                try {
                    sftp.get("$UPDATE_DIRECTORY/${release.apk}").use { input ->
                        file.outputStream().use { release.verifyAndCopy(input, it) }
                    }
                    val apk = activity.packageManager.getPackageArchiveInfo(file.path, 0)
                    require(apk != null && apk.packageName == activity.packageName &&
                        PackageInfoCompat.getLongVersionCode(apk) == release.code) {
                        "The downloaded APK does not match the published version of Guild Agents."
                    }
                } catch (e: Exception) {
                    file.delete()
                    throw e
                }
            }
            return@runOperation {
                val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", file)
                activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
        }
    }

    private suspend fun <T> onMac(endpoint: SshProfile.Endpoint, block: (ChannelSftp) -> T): T =
        runInterruptible(Dispatchers.IO) {
            val ssh = profile.session(endpoint)
            try {
                ssh.connect(8_000)
                val sftp = ssh.openChannel("sftp") as ChannelSftp
                try {
                    sftp.connect(8_000)
                    block(sftp)
                } finally {
                    sftp.disconnect()
                }
            } finally {
                ssh.disconnect()
            }
        }

    private fun runOperation(title: String, work: suspend () -> (() -> Unit)) {
        if (operation?.isActive == true) return
        val dialog = AlertDialog.Builder(activity).setMessage(title)
            .setNegativeButton("Cancel") { _, _ -> operation?.cancel() }
            .setOnCancelListener { operation?.cancel() }.show()
        operation = activity.lifecycleScope.launch {
            try {
                val next = withTimeout(180_000) { work() }
                dialog.dismiss()
                next()
            } catch (e: TimeoutCancellationException) {
                dialog.dismiss()
                message("Timed out contacting your Mac.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dialog.dismiss()
                message("Could not update: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                dialog.dismiss()
            }
        }
    }

    private fun message(text: String) {
        AlertDialog.Builder(activity).setTitle("Local updates").setMessage(text).setPositiveButton("OK", null).show()
    }
}
