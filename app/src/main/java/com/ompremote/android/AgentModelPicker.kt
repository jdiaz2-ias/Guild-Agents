package com.ompremote.android

import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class AgentModelPicker(
    private val activity: ComponentActivity,
    private val profile: () -> SshProfile,
    private val select: (String) -> Unit,
) {
    private val permission = "android.permission.ACCESS_LOCAL_NETWORK"
    private var pending = ""
    private val requestNetwork = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) open(pending) else errorDialog("Allow local network access to load models from your Mac.", pending)
    }

    fun open(current: String) {
        val endpoint = profile().endpoint() ?: return errorDialog("Configure SSH Settings to load models from your Mac.", current)
        if (Build.VERSION.SDK_INT >= 37 && activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            pending = current
            requestNetwork.launch(permission)
            return
        }
        val progress = AlertDialog.Builder(activity).setMessage("Loading OMP models…").setNegativeButton("Cancel", null).create()
        val job = activity.lifecycleScope.launch {
            val models = try {
                withContext(Dispatchers.IO) {
                    val ssh = profile().session(endpoint)
                    try {
                        runInterruptible { ssh.connect(8000) }
                        val json = TmuxControl.exec(ssh, "cd \"\$HOME\" && /usr/bin/env -u OMP_PROFILE PATH=${TmuxControl.OMP_PATH} omp models --json")
                        val rows = JSONObject(json).getJSONArray("models")
                        List(rows.length()) { i ->
                            val row = rows.getJSONObject(i)
                            Model(row.getString("provider"), row.getString("id"), row.getString("name"))
                        }.distinctBy { it.key }.sortedWith(compareBy(Model::provider, Model::name, Model::id))
                    } finally {
                        ssh.disconnect()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("VisualModelPicker", "Could not load OMP models", e)
                errorDialog("Could not load OMP models from your Mac.", current)
                return@launch
            } finally {
                progress.dismiss()
            }
            show(models, current)
        }
        progress.setOnCancelListener { job.cancel() }
        progress.show()
        progress.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { job.cancel(); progress.dismiss() }
    }

    private data class Model(val provider: String, val id: String, val name: String) {
        val key: String get() = "$provider/$id"
    }

    private data class Row(val label: String, val modelKey: String? = null)

    private fun show(models: List<Model>, current: String) {
        val search = EditText(activity).apply { hint = "Search models or providers"; isSingleLine = true }
        val status = TextView(activity)
        val list = ListView(activity).apply { choiceMode = ListView.CHOICE_MODE_SINGLE }
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
            addView(search)
            addView(status)
            val listHeight = (resources.configuration.screenHeightDp * resources.displayMetrics.density * 0.4f).toInt()
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listHeight))
        }
        var chosen = current.takeIf { id -> models.any { it.key == id } }
        val dialog = AlertDialog.Builder(activity).setTitle("Choose AI model").setView(panel)
            .setNegativeButton("Cancel", null).setPositiveButton("Use model") { _, _ -> chosen?.let(select) }.create()
        fun render() {
            val query = search.text.toString().trim()
            val matches = models.filter { it.key.contains(query, true) || it.name.contains(query, true) }
            val rows = buildList {
                var provider: String? = null
                for (model in matches) {
                    if (provider != model.provider) {
                        provider = model.provider
                        add(Row(model.provider))
                    }
                    add(Row("${model.name}\n${model.id}", model.key))
                }
            }
            list.adapter = object : ArrayAdapter<Row>(activity, android.R.layout.simple_list_item_single_choice, rows) {
                override fun areAllItemsEnabled() = false
                override fun isEnabled(position: Int) = rows[position].modelKey != null
                override fun getViewTypeCount() = 2
                override fun getItemViewType(position: Int) = if (isEnabled(position)) 0 else 1
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val layout = if (isEnabled(position)) android.R.layout.simple_list_item_single_choice
                        else android.R.layout.simple_list_item_1
                    val row = (convertView ?: LayoutInflater.from(context).inflate(layout, parent, false)) as TextView
                    row.text = rows[position].label
                    if (!isEnabled(position)) {
                        row.setTypeface(row.typeface, android.graphics.Typeface.BOLD)
                        if (Build.VERSION.SDK_INT >= 28) row.isAccessibilityHeading = true
                    }
                    return row
                }
            }
            list.clearChoices()
            val index = if (chosen == null) -1 else rows.indexOfFirst { it.modelKey == chosen }
            if (index >= 0) list.setItemChecked(index, true)
            status.text = when {
                current.isNotEmpty() && models.none { it.key == current } -> "Saved model unavailable: $current"
                matches.isEmpty() -> if (models.isEmpty()) "No chat models available in OMP." else "No matching models."
                else -> ""
            }
            list.setOnItemClickListener { _, _, position, _ ->
                chosen = rows[position].modelKey ?: return@setOnItemClickListener
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
            }
        }
        search.doAfterTextChanged { render() }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = chosen != null
        render()
    }

    private fun errorDialog(message: String, current: String) {
        AlertDialog.Builder(activity).setTitle("AI model").setMessage(message)
            .setNegativeButton("Cancel", null).setPositiveButton("Retry") { _, _ -> open(current) }.show()
    }
}
