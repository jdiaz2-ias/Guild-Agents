package com.ompremote.android

import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Build
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.jcraft.jsch.ChannelSftp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

internal class WorkspacePicker(
    private val activity: ComponentActivity,
    private val profile: () -> SshProfile,
    private val selected: (String) -> Unit,
) {
    private val permission = "android.permission.ACCESS_LOCAL_NETWORK"
    private val requestNetwork = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) open() else message("Allow local network access to browse folders on your Mac.")
    }

    fun open() {
        val endpoint = profile().endpoint() ?: return message("Configure SSH Settings to browse Documents on your Mac.")
        if (Build.VERSION.SDK_INT >= 37 && activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            requestNetwork.launch(permission)
            return
        }
        browse(endpoint, "")
    }

    private fun browse(endpoint: SshProfile.Endpoint, relative: String, create: String? = null) {
        val progress = AlertDialog.Builder(activity).setMessage("Opening Documents on your Mac…")
            .setNegativeButton("Cancel", null).create()
        val job = activity.lifecycleScope.launch {
            val folder = try {
                withTimeoutOrNull(15000) {
                    runInterruptible(Dispatchers.IO) { load(endpoint, relative, create) }
                } ?: error("The Mac did not respond in time.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("Could not open the folder: ${e.message ?: e.javaClass.simpleName}")
                return@launch
            } finally {
                progress.dismiss()
            }
            val path = if (folder.relative.isEmpty()) "~/Documents" else "~/Documents/${folder.relative}"
            val hasParent = folder.relative.isNotEmpty()
            val rows = if (hasParent) listOf("↑ Up one folder") + folder.children else folder.children
            AlertDialog.Builder(activity).setTitle(path)
                .setItems(rows.toTypedArray()) { _, index ->
                    val next = if (hasParent && index == 0) folder.relative.substringBeforeLast('/', "")
                    else join(folder.relative, rows[index])
                    browse(endpoint, next)
                }
                .setNegativeButton("Cancel", null)
                .setNeutralButton("New folder") { _, _ -> newFolder(endpoint, folder.relative) }
                .setPositiveButton("Use this folder") { _, _ -> selected(path) }
                .show()
        }
        progress.setOnDismissListener { if (!job.isCompleted) job.cancel() }
        progress.show()
    }

    private fun newFolder(endpoint: SshProfile.Endpoint, relative: String) {
        val input = EditText(activity).apply { hint = "Folder name"; isSingleLine = true }
        val dialog = AlertDialog.Builder(activity).setTitle("New folder").setView(input)
            .setNegativeButton("Back") { _, _ -> browse(endpoint, relative) }
            .setPositiveButton("Create", null).create()
        dialog.setOnCancelListener { browse(endpoint, relative) }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text.toString().trim()
            if (!validName(name)) {
                input.error = "Enter one folder name without slashes."
                return@setOnClickListener
            }
            dialog.dismiss()
            browse(endpoint, relative, name)
        }
    }

    private data class Folder(val relative: String, val children: List<String>)

    private fun load(endpoint: SshProfile.Endpoint, relative: String, create: String?): Folder {
        val ssh = profile().session(endpoint)
        try {
            ssh.connect(8000)
            val sftp = ssh.openChannel("sftp") as ChannelSftp
            try {
                sftp.connect(5000)
                val expectedRoot = join(sftp.realpath("."), "Documents")
                val root = sftp.realpath(expectedRoot)
                require(root == expectedRoot) { "Documents must not be a symbolic link." }
                val requested = if (relative.isEmpty()) root else join(root, relative)
                var directory = sftp.realpath(requested)
                require(directory == requested) { "Symbolic links cannot be used as workspaces." }
                if (create != null) {
                    require(validName(create))
                    val child = join(directory, create)
                    sftp.mkdir(child)
                    directory = sftp.realpath(child)
                    require(directory == child) { "The new folder path changed." }
                }
                val children = sftp.ls(directory).asSequence()
                    .filter { it.attrs.isDir && !it.attrs.isLink && validName(it.filename) }
                    .map { it.filename }.sortedWith(String.CASE_INSENSITIVE_ORDER).toList()
                return Folder(directory.removePrefix(root).removePrefix("/"), children)
            } finally {
                sftp.disconnect()
            }
        } finally {
            ssh.disconnect()
        }
    }

    private fun join(parent: String, child: String) = if (parent.isEmpty()) child else "${parent.trimEnd('/')}/$child"

    private fun validName(name: String) = name.isNotBlank() && name != "." && name != ".." &&
        name.none { it == '/' || it.isISOControl() }

    private fun message(text: String) {
        AlertDialog.Builder(activity).setTitle("Workspace").setMessage(text).setPositiveButton("OK", null).show()
    }
}
