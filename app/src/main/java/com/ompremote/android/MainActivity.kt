package com.ompremote.android

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.os.Build
import android.graphics.Color
import android.os.Bundle
import android.os.PersistableBundle
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.ConsoleMessage
import android.webkit.WebViewClient
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.TimeoutCancellationException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private val sessionBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            val session = connection
            web.evaluateJavascript("closeTerminalHistory()") { closed ->
                if (closed != "true" && connection === session) session?.cancel()
            }
        }
    }
    private val editorBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            web.evaluateJavascript("closeAgentEditor()", null)
        }
    }
    private val boardBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            web.evaluateJavascript("closeTaskBoard()", null)
        }
    }
    private var offline = emptySet<String>()
    private var statusJob: Job? = null
    private var stopJob: Job? = null
    private var deleteJob: Job? = null
    private var historyJob: Job? = null
    private var attached = false
    private val profile by lazy { SshProfile(this) }
    private val workspacePicker = WorkspacePicker(this, { profile }) { path ->
        web.evaluateJavascript("setAgentWorkspace(${JSONObject.quote(path)})", null)
    }
    private val agentModelPicker = AgentModelPicker(this, { profile }) { model ->
        web.evaluateJavascript("setAgentModel(${JSONObject.quote(model)})", null)
    }
    private val wardrobe by lazy { WardrobeStore(applicationContext) }
    private val taskBoard by lazy { TaskBoardStore(applicationContext, isManagedAgent = wardrobe::hasLocalAgent) }
    private lateinit var updates: LocalUpdates
    private var webReady = false
    private var notificationTarget: AgentTarget? = null
    private var monitorConsent: AlertDialog? = null
    private var monitorAutoResumeAttempted = false
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) startAgentMonitor() else declineMonitorPermission("Allow Android notifications to monitor agents.")
    }
    private val monitorNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) startAgentMonitor() else declineMonitorPermission("Allow local network access to monitor agents.")
    }
    private var pendingConnection: Pair<AgentTarget, Boolean>? = null
    private val localNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val pending = pendingConnection
        pendingConnection = null
        if (granted) {
            if (pending == null) refreshAgents() else connectTo(pending.first, pending.second)
            offerOrResumeMonitor()
        } else if (pending != null) {
            showRoster("Allow local network access to connect to your Mac.", error = true)
        }
    }
    private var connection: Job? = null
    private var agent: AgentTarget = OrchestratorControl.OrchestratedAgent("Erick", "Erick", "")
    @Volatile
    private var orchestrated: List<AgentTarget> = listOf(agent)

    private val input = Channel<Input>(64)
    private var active = false
    private var cols = 80
    private var rows = 24

    private sealed interface Input {
        data class Text(val value: String) : Input
        data class Resize(val cols: Int, val rows: Int) : Input
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updates = LocalUpdates(this, profile)
        handleAgentNotification(intent)
        onBackPressedDispatcher.addCallback(this, sessionBack)
        onBackPressedDispatcher.addCallback(this, editorBack)
        onBackPressedDispatcher.addCallback(this, boardBack)
        web = WebView(this).apply {
            setBackgroundColor(Color.rgb(21, 19, 28))
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.blockNetworkLoads = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                    true

                override fun onPageFinished(view: WebView, url: String) {
                    webReady = true
                    updateMonitorButton(AgentMonitorService.running.value)
                    openNotifiedAgent()
                    offerOrResumeMonitor()
                    refreshAgents()
                }
            }
            addJavascriptInterface(TerminalBridge(), "Ssh")
            addJavascriptInterface(BoardBridge(), "Board")
        }
        web.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                android.util.Log.w("OMPRemoteJS", "${message.messageLevel()}: ${message.message()} @${message.lineNumber()}")
                return true
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.rgb(21, 19, 28))
            addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        web.loadUrl("file:///android_asset/terminal.html")
        lifecycleScope.launch {
            AgentMonitorService.running.collect { running ->
                if (webReady) updateMonitorButton(running)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Lifecycle enters RESUMED after the framework's onResume callback.
        window.decorView.post { offerOrResumeMonitor() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAgentNotification(intent)
    }

    private fun handleAgentNotification(intent: Intent) {
        if (intent.component?.className != "$packageName${AgentMonitorService.NOTIFICATION_ALIAS}") return
        notificationTarget = intent.getStringExtra(AgentMonitorService.EXTRA_AGENT)?.let(::resolveAgent)
        if (webReady) openNotifiedAgent()
    }

    private fun openNotifiedAgent() {
        val target = notificationTarget ?: return
        notificationTarget = null
        if (!active) {
            connectTo(target, start = false)
        } else if (target.id != agent.id) {
            AlertDialog.Builder(this)
                .setTitle("Open ${target.displayName}’s console?")
                .setMessage("Disconnect from ${agent.displayName} first. The agent will keep running on your Mac.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Switch console") { _, _ ->
                    lifecycleScope.launch {
                        connection?.cancelAndJoin()
                        if (!active) connectTo(target, start = false)
                    }
                }.show()
        }
    }

    private fun updateMonitorButton(running: Boolean) {
        web.evaluateJavascript("updateMonitorButton($running)", null)
    }

    private fun toggleAgentMonitor() {
        if (AgentMonitorService.running.value) {
            AgentMonitorService.disable(this)
        } else if (profile.endpoint() == null) {
            showRoster("Configure SSH Settings before enabling agent notifications.", error = true)
        } else {
            showMonitorConsent()
        }
    }

    private fun offerOrResumeMonitor() {
        if (!webReady || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            active || profile.endpoint() == null || !hasNetworkPermission() ||
            AgentMonitorService.running.value || monitorConsent?.isShowing == true
        ) return
        when (AgentMonitorService.optIn(this)) {
            null -> showMonitorConsent()
            true -> if (!monitorAutoResumeAttempted && hasNotificationPermission()) {
                monitorAutoResumeAttempted = true
                if (!AgentMonitorService.start(this)) {
                    showRoster("Could not start monitoring. Check Android notification settings.", error = true)
                }
            }
            false -> Unit
        }
    }

    private fun showMonitorConsent() {
        if (monitorConsent?.isShowing == true) return
        fun decline() {
            AgentMonitorService.setOptIn(this, false)
        }
        monitorConsent = AlertDialog.Builder(this)
            .setTitle("Enable agent alerts?")
            .setMessage("Get sound and vibration when an agent finishes or needs your input. The monitor keeps a quiet notification while it runs. You can stop it any time.")
            .setNegativeButton("Not now") { _, _ -> decline() }
            .setPositiveButton("Enable alerts") { _, _ -> startAgentMonitor() }
            .setOnCancelListener { decline() }
            .show()
    }

    private fun hasNotificationPermission() = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun declineMonitorPermission(message: String) {
        AgentMonitorService.setOptIn(this, false)
        showRoster(message, error = true)
    }

    private fun startAgentMonitor() {
        if (!hasNetworkPermission()) {
            monitorNetworkPermission.launch("android.permission.ACCESS_LOCAL_NETWORK")
        } else if (!hasNotificationPermission()) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else if (!AgentMonitorService.start(this)) {
            showRoster("Could not start monitoring. Check Android notification settings.", error = true)
        } else {
            monitorAutoResumeAttempted = true
            AgentMonitorService.setOptIn(this, true)
        }
    }

    private fun showRoster(message: String = "", error: Boolean = false) {
        web.evaluateJavascript("showRoster(${JSONObject.quote(message)}, $error)", null)
    }

    private fun showSession(target: AgentTarget, state: String, message: String) {
        web.evaluateJavascript(
            "showSession(${JSONObject.quote(target.id)}, '$state', ${JSONObject.quote(message)})",
            null,
        )
    }

    private fun showTaskBoardNotice(message: String, error: Boolean = true) {
        web.evaluateJavascript("showTaskBoardNotice(${JSONObject.quote(message)}, $error)", null)
    }

    private fun copySensitiveText(label: String, text: String) {
        val clip = ClipData.newPlainText(label, text)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    private fun resolveAgent(id: String): AgentTarget? =
        orchestrated.firstOrNull { it.id == id } ?: wardrobe.managedAgent(id)

    private fun setAgentStatuses(
        roster: List<AgentTarget>,
        snapshot: Map<String, AgentStatus.Sample>?,
        running: Set<String>? = null,
    ) {
        val statuses = JSONObject()
        offline = buildSet {
            for (agent in roster) {
                val state = snapshot?.get(agent.sessionName)?.state
                val status = when {
                    agent is ManagedAgent && agent.launch == null -> "setup"
                    state != null && state != AgentState.UNKNOWN -> state.name.lowercase()
                    running?.contains(agent.sessionName) == true -> "running"
                    running != null -> "offline"
                    else -> "unknown"
                }
                statuses.put(agent.id, status)
                if (status == "offline") add(agent.id)
            }
        }
        web.evaluateJavascript("updateAgentStatuses($statuses)", null)
    }

    private fun hasNetworkPermission() = Build.VERSION.SDK_INT < 37 ||
        checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") == PackageManager.PERMISSION_GRANTED

    private fun configure() {
        val previous = profile.endpoint()
        profile.configure(this) {
            if (profile.endpoint() != previous) {
                AgentMonitorService.stop(this)
                if (AgentMonitorService.optIn(this) == true) AgentMonitorService.setOptIn(this, null)
            }
            statusJob?.cancel()
            statusJob = null
            setAgentStatuses(orchestrated + wardrobe.managedAgents(), null)
            refreshAgents(requestPermission = true)
            offerOrResumeMonitor()
        }
    }

    private fun refreshAgents(requestPermission: Boolean = false) {
        if (!webReady || (active && !attached) || stopJob?.isActive == true || statusJob?.isActive == true ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) return
        val endpoint = profile.endpoint() ?: return
        if (!hasNetworkPermission()) {
            if (requestPermission) localNetwork.launch("android.permission.ACCESS_LOCAL_NETWORK")
            return
        }
        statusJob = lifecycleScope.launch {
            var roster = orchestrated + wardrobe.managedAgents()
            try {
                withSsh(endpoint) { ssh ->
                    try {
                        OrchestratorControl.seed(ssh)
                        val discovered = OrchestratorControl.list(ssh)
                        withContext(Dispatchers.Main) {
                            if (discovered != orchestrated) {
                                orchestrated = discovered
                                roster = discovered + wardrobe.managedAgents()
                                val ids = JSONArray(discovered.map { it.id })
                                web.evaluateJavascript("syncOrchestratedAgents($ids)", null)
                            }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.w("OMPRemote", "Could not discover agents on the Mac", e)
                    }
                    val snapshot = try {
                        AgentStatus.read(ssh, roster.filterIsInstance<ManagedAgent>().map { it.sessionName },
                            roster.map { it.sessionName }.toSet())
                    } catch (_: IllegalStateException) {
                        null
                    } catch (_: JSONException) {
                        null
                    } catch (_: TimeoutCancellationException) {
                        null
                    }
                    val running = if (roster.any {
                            val state = snapshot?.get(it.sessionName)?.state
                            state == null || state == AgentState.UNKNOWN
                        }) {
                        TmuxControl.exec(ssh, TmuxControl.status(roster.map { it.sessionName })).lineSequence().toSet()
                    } else null
                    snapshot to running
                }.let { (snapshot, running) -> setAgentStatuses(roster, snapshot, running) }
            } catch (_: TimeoutCancellationException) {
                setAgentStatuses(roster, null)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                setAgentStatuses(roster, null)
            }
        }
    }

    private fun selectAgent(target: AgentTarget) {
        if (active || stopJob?.isActive == true || deleteJob?.isActive == true) return
        if (target is ManagedAgent && target.launch == null) {
            web.evaluateJavascript("editManagedAgent(${JSONObject.quote(target.id)}, " +
                "'Choose a workspace and an AI model before starting this agent.')", null)
            return
        }
        if (target !is ManagedAgent && target.id !in offline) {
            connectTo(target, start = false)
            return
        }
        if (target is ManagedAgent) {
            connectTo(target, start = true)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Start ${target.displayName}?")
            .setMessage("Start the agent on your Mac and open its tmux session.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Start and connect") { _, _ -> connectTo(target, start = true) }
            .show()
    }

    private fun confirmStop() {
        if (!attached || stopJob?.isActive == true) return
        val endpoint = profile.endpoint() ?: return
        val target = agent
        AlertDialog.Builder(this)
            .setTitle("Stop ${target.displayName}?")
            .setMessage("This closes the tmux session and interrupts any work in progress. Use Disconnect to leave it running.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Stop agent") { _, _ ->
                stopJob = lifecycleScope.launch {
                    try {
                        control(endpoint, TmuxControl.stop(target.sessionName))
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        if (attached) showSession(target, "connected", "Timed out stopping agent")
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (attached) showSession(target, "connected", "Could not stop agent: ${e.message}")
                    } finally {
                        stopJob = null
                        refreshAgents()
                    }
                }
            }
            .show()
    }

    private suspend fun control(endpoint: SshProfile.Endpoint, command: String): String =
        withSsh(endpoint) { TmuxControl.exec(it, command) }

    private suspend fun <T> withSsh(endpoint: SshProfile.Endpoint, block: suspend (Session) -> T): T =
        withContext(Dispatchers.IO) {
            val ssh = profile.session(endpoint)
            try {
                ssh.connect(8_000)
                block(ssh)
            } finally {
                ssh.disconnect()
            }
        }

    private fun showTerminalHistory(request: Int, text: String = "", error: String = "") {
        web.evaluateJavascript(
            "showTerminalHistory($request, ${JSONObject.quote(text)}, ${JSONObject.quote(error)})",
            null,
        )
    }

    private fun loadTerminalHistory(request: Int) {
        if (!attached) return
        val endpoint = profile.endpoint() ?: return
        val target = agent
        historyJob?.cancel()
        historyJob = lifecycleScope.launch {
            try {
                val text = control(endpoint, TmuxControl.history(target.sessionName)).trimEnd('\n')
                showTerminalHistory(request, text.takeLast(100_000))
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                showTerminalHistory(request, error = "Timed out loading terminal history.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showTerminalHistory(request, error = "Could not load terminal history: ${e.message}")
            }
        }
    }

    private fun deleteManagedAgent(target: ManagedAgent) {
        if (active || deleteJob?.isActive == true) return
        deleteJob = lifecycleScope.launch {
            try {
                if (taskBoard.hasAssignedTasks(target.id)) {
                    showRoster("Reassign this agent’s tasks before deleting it.", error = true)
                    return@launch
                }
                if (target.launch != null) {
                    val endpoint = profile.endpoint()
                    if (endpoint == null || !hasNetworkPermission()) {
                        showRoster("Connect to the Mac to verify the agent is stopped before deleting it.", error = true)
                        return@launch
                    }
                    if (control(endpoint, TmuxControl.status(listOf(target.sessionName))).isNotBlank()) {
                        showRoster("Stop ${target.displayName} before deleting it.", error = true)
                        return@launch
                    }
                }
                if (wardrobe.deleteManagedAgent(target.id)) {
                    web.evaluateJavascript("removeManagedAgent(${JSONObject.quote(target.id)})", null)
                }
            } catch (_: TimeoutCancellationException) {
                showRoster("Timed out checking whether the agent is stopped.", error = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("OMPRemote", "Could not delete agent", e)
                showRoster("Could not verify the agent is stopped or delete its profile.", error = true)
            }
        }
    }

    private inner class BoardBridge {
        private fun <T> access(block: TaskBoardStore.() -> T): T? = try {
            taskBoard.block()
        } catch (e: SQLiteException) {
            android.util.Log.e("TaskBoard", "Could not access task board", e)
            null
        }

        @JavascriptInterface
        fun listProjects(): String? = access { listProjects().toString() }

        @JavascriptInterface
        fun createProject(name: String): String? = access { createProject(name) }

        @JavascriptInterface
        fun listTasks(projectId: String): String? = access { listTasks(projectId).toString() }

        @JavascriptInterface
        fun saveTask(
            projectId: String, id: String, title: String, description: String, criteria: String,
            agent: String, status: String, blockedReason: String, result: String,
        ): String? = access { saveTask(projectId, id, title, description, criteria, agent, status, blockedReason, result) }

        @JavascriptInterface
        fun taskHistory(id: String): String? = access { taskHistory(id).toString() }

        @JavascriptInterface
        fun boardOpen(open: Boolean) = runOnUiThread { boardBack.isEnabled = open }

        @JavascriptInterface
        fun copyTask(id: String) {
            val text = access { taskPrompt(id) }
            runOnUiThread {
                if (text == null) {
                    showTaskBoardNotice("Could not copy the saved task.")
                } else {
                    copySensitiveText("OMP task", text)
                    showTaskBoardNotice("Task copied. Paste it into the agent’s console when ready.", error = false)
                }
            }
        }

        @JavascriptInterface
        fun openConsole(id: String) {
            val target = access { taskAgent(id) }?.let(::resolveAgent)
            runOnUiThread {
                when {
                    active || stopJob?.isActive == true -> return@runOnUiThread
                    target == null -> showTaskBoardNotice("Assign and save an OMP agent before opening its console.")
                    target is ManagedAgent && target.launch == null ->
                        showTaskBoardNotice("Choose a workspace and model for ${target.displayName} in Edit agents.")
                    target.id in offline -> showTaskBoardNotice("${target.displayName} is offline. Start it from the agent roster.")
                    else -> connectTo(target, start = false)
                }
            }
        }
    }

    private inner class TerminalBridge {
        @Suppress("DEPRECATION")
        @JavascriptInterface
        fun versionName(): String? = packageManager.getPackageInfo(packageName, 0).versionName

        @JavascriptInterface
        fun select(id: String) = runOnUiThread {
            resolveAgent(id)?.let(::selectAgent)
        }

        @JavascriptInterface
        fun configure() = runOnUiThread {
            if (active && attached) return@runOnUiThread
            connection?.cancel()
            this@MainActivity.configure()
        }

        @JavascriptInterface
        fun checkForUpdate() = runOnUiThread {
            if (!active) updates.check()
        }

        @JavascriptInterface
        fun agentEditorOpen(open: Boolean) = runOnUiThread { editorBack.isEnabled = open }

        @JavascriptInterface
        fun chooseAgentWorkspace() = runOnUiThread {
            if (!active && editorBack.isEnabled) workspacePicker.open()
        }

        @JavascriptInterface
        fun chooseAgentModel(current: String) = runOnUiThread {
            if (!active && editorBack.isEnabled) agentModelPicker.open(current)
        }

        @JavascriptInterface
        fun updateAgentLaunch(id: String, workspace: String, model: String) = runOnUiThread {
            lifecycleScope.launch {
                val target = resolveAgent(id) as? OrchestratorControl.OrchestratedAgent
                val endpoint = profile.endpoint()
                val failure = if (endpoint == null || !hasNetworkPermission()) {
                    "Connect to your Mac before updating the launcher."
                } else if (target == null || active) {
                    "Return to the team and select an available agent."
                } else {
                    try {
                        withSsh(endpoint) { OrchestratorControl.updateLaunch(it, target, workspace, model) }
                        ""
                    } catch (_: TimeoutCancellationException) {
                        "Timed out updating the launcher. Check your Mac before retrying."
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.w("OMPRemote", "Could not update launcher", e)
                        "Could not update the launcher on your Mac. ${e.message.orEmpty().take(240)}"
                    }
                }
                web.evaluateJavascript("agentLaunchUpdated(${JSONObject.quote(id)}, ${JSONObject.quote(failure)})", null)
            }
        }

        private fun canCustomize(agent: String) = orchestrated.any { it.id == agent } || wardrobe.hasLocalAgent(agent)

        private fun validProfile(displayName: String, description: String) =
            displayName.isNotBlank() && displayName.length <= 32 && description.length <= 160

        @JavascriptInterface
        fun listManagedAgents(): String = JSONArray().apply {
            for (saved in wardrobe.managedAgents()) {
                put(JSONObject().put("id", saved.id).put("displayName", saved.displayName)
                    .put("description", saved.description).put("workspace", saved.workspace).put("model", saved.model))
            }
        }.toString()

        @JavascriptInterface
        fun createManagedAgent(displayName: String, description: String, workspace: String, model: String): String? {
            if (!validProfile(displayName, description) || ManagedLaunch.parse(workspace, model) == null) return null
            return try {
                wardrobe.createManagedAgent(displayName, description, workspace, model)
            } catch (e: SQLiteException) {
                android.util.Log.e("Wardrobe", "Could not create agent", e)
                null
            }
        }

        @JavascriptInterface
        fun createOrchestratedAgent(displayName: String, model: String, workspace: String): Boolean {
            if (!OrchestratorControl.validId(displayName) || ManagedLaunch.parse(workspace, model) == null) return false
            var created = false
            val latch = java.util.concurrent.CountDownLatch(1)
            lifecycleScope.launch {
                try {
                    val endpoint = profile.endpoint()
                    if (endpoint != null) {
                        withSsh(endpoint) { ssh -> OrchestratorControl.create(ssh, displayName, model, workspace) }
                        created = true
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("OMPRemote", "Could not create orchestrated agent", e)
                } finally {
                    latch.countDown()
                }
            }
            latch.await(20, java.util.concurrent.TimeUnit.SECONDS)
            return created
        }

        private fun hiddenAgentIds(): MutableSet<String> =
            getSharedPreferences("roster", MODE_PRIVATE).getStringSet("hiddenAgents", emptySet())!!.toMutableSet()

        @JavascriptInterface
        fun confirmDeleteAgent(id: String) = runOnUiThread {
            if (active || deleteJob?.isActive == true) return@runOnUiThread
            val target = wardrobe.managedAgent(id)
            if (target != null) {
                confirmDeleteManagedAgent(id)
                return@runOnUiThread
            }
            val orchestratedTarget = orchestrated.firstOrNull { it.id == id } as? OrchestratorControl.OrchestratedAgent
                ?: return@runOnUiThread
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Delete ${orchestratedTarget.displayName}?")
                .setMessage("This stops the agent's tmux session and deletes its launcher, config and session history from your Mac. The panel and other agents are kept.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    deleteJob = lifecycleScope.launch {
                        try {
                            val endpoint = profile.endpoint()
                            if (endpoint == null || !hasNetworkPermission()) {
                                showRoster("Connect to the Mac to delete ${orchestratedTarget.displayName}.", error = true)
                                return@launch
                            }
                            withSsh(endpoint) { ssh ->
                                if (TmuxControl.exec(ssh, TmuxControl.status(listOf(orchestratedTarget.sessionName))).isNotBlank()) {
                                    TmuxControl.exec(ssh, TmuxControl.stop(orchestratedTarget.sessionName))
                                }
                                OrchestratorControl.delete(ssh, orchestratedTarget.id)
                            }
                            orchestrated = orchestrated.filterNot { it.id == orchestratedTarget.id }
                            web.evaluateJavascript("removeAgentFromRoster(${JSONObject.quote(id)})", null)
                        } catch (_: TimeoutCancellationException) {
                            showRoster("Timed out deleting ${orchestratedTarget.displayName}.", error = true)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.w("OMPRemote", "Could not delete agent", e)
                            showRoster("Could not delete ${orchestratedTarget.displayName}.", error = true)
                        } finally {
                            deleteJob = null
                        }
                    }
                }
                .show()
        }

        @JavascriptInterface
        fun hiddenAgentsList(): String = JSONArray().apply { hiddenAgentIds().forEach { put(it) } }.toString()

        @JavascriptInterface
        fun restoreHiddenAgents() = runOnUiThread {
            getSharedPreferences("roster", MODE_PRIVATE).edit().remove("hiddenAgents").apply()
            web.evaluateJavascript("restoreHiddenAgents()", null)
        }

        @JavascriptInterface
        fun startManagedAgent(id: String) = runOnUiThread {
            val target = wardrobe.managedAgent(id) ?: return@runOnUiThread
            if (target.launch != null) connectTo(target, start = true)
        }

        @JavascriptInterface
        fun confirmDeleteManagedAgent(id: String) = runOnUiThread {
            if (active || deleteJob?.isActive == true) return@runOnUiThread
            val target = wardrobe.managedAgent(id) ?: return@runOnUiThread
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Delete ${target.displayName}?")
                .setMessage("This removes the agent profile and appearance from this device. Its workspace and OMP history on the Mac are kept.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ -> deleteManagedAgent(target) }
                .show()
        }

        @JavascriptInterface
        fun loadAgentProfile(agent: String): String? =
            if (orchestrated.none { it.id == agent }) null
            else wardrobe.loadProfile(agent)?.let { saved ->
                JSONObject().put("displayName", saved.displayName).put("description", saved.description).toString()
            }

        @JavascriptInterface
        fun saveAgentProfile(agent: String, displayName: String, description: String, workspace: String, model: String): Boolean {
            if (!validProfile(displayName, description) || !canCustomize(agent)) return false
            if (wardrobe.hasLocalAgent(agent) && ManagedLaunch.parse(workspace, model) == null) return false
            return try {
                wardrobe.saveProfile(agent, displayName, description, workspace.ifEmpty { null }, model.ifEmpty { null })
                true
            } catch (e: android.database.sqlite.SQLiteException) {
                android.util.Log.e("Wardrobe", "Could not save agent profile", e)
                false
            }
        }

        @JavascriptInterface
        fun loadOutfit(name: String): String? =
            if (canCustomize(name)) wardrobe.load(name) else null

        @JavascriptInterface
        fun saveOutfit(name: String, outfit: String): Boolean {
            if (outfit.length > 1024 || !canCustomize(name)) return false
            return try {
                wardrobe.save(name, outfit.ifEmpty { null })
                true
            } catch (e: android.database.sqlite.SQLiteException) {
                android.util.Log.e("Wardrobe", "Could not save outfit", e)
                false
            }
        }

        @JavascriptInterface
        fun loadQuickActions(agent: String): String =
            if (!canCustomize(agent)) "[]" else JSONArray(wardrobe.quickActions(agent)).toString()

        @JavascriptInterface
        fun saveQuickActions(agent: String, actions: String): Boolean {
            if (!canCustomize(agent)) return false
            return try {
                val parsed = JSONArray(actions)
                wardrobe.saveQuickActions(agent, List(parsed.length()) { parsed.optString(it, "") })
                true
            } catch (e: org.json.JSONException) {
                false
            } catch (e: android.database.sqlite.SQLiteException) {
                android.util.Log.e("Wardrobe", "Could not save quick actions", e)
                false
            }
        }

        @JavascriptInterface
        fun toggleNotifications() = runOnUiThread {
            if (!active) toggleAgentMonitor()
        }

        @JavascriptInterface
        fun disconnect() = runOnUiThread {
            connection?.cancel()
        }

        @JavascriptInterface
        fun refresh(requestPermission: Boolean) = runOnUiThread { refreshAgents(requestPermission) }

        @JavascriptInterface
        fun stopAgent() = runOnUiThread { confirmStop() }

        @JavascriptInterface
        fun resize(width: Int, height: Int) = runOnUiThread { updateSize(width, height) }

        @JavascriptInterface
        fun loadHistory(request: Int) = runOnUiThread { loadTerminalHistory(request) }

        @JavascriptInterface
        fun copyOutput(text: String) = runOnUiThread {
            if (attached && text.isNotEmpty()) {
                copySensitiveText("Terminal output", text)
            }
        }

        @JavascriptInterface
        fun input(text: String) = runOnUiThread {
            if (active && input.trySend(Input.Text(text)).isFailure) {
                showSession(agent, "input", "Input buffer full")
            }
        }
    }

    private fun updateSize(width: Int, height: Int) {
        cols = width.coerceIn(2, 500)
        rows = height.coerceIn(2, 250)
        if (active) input.trySend(Input.Resize(cols, rows))
    }

    private fun connectTo(target: AgentTarget, start: Boolean) {
        if (active || stopJob?.isActive == true || deleteJob?.isActive == true || pendingConnection != null) return
        val endpoint = profile.endpoint()
        if (endpoint == null) {
            showRoster("Configure SSH Settings before connecting to your Mac.", error = true)
            return
        }
        if (!hasNetworkPermission()) {
            pendingConnection = target to start
            localNetwork.launch("android.permission.ACCESS_LOCAL_NETWORK")
            return
        }
        statusJob?.cancel()
        while (input.tryReceive().isSuccess) Unit
        agent = target
        active = true
        sessionBack.isEnabled = true
        showSession(target, "connecting", "Connecting over SSH…")
        val width = cols
        val height = rows
        connection = lifecycleScope.launch {
            var failure: String? = null
            var agentFailure: String? = null
            try {
                withContext(Dispatchers.IO) { attach(endpoint, target, start, width, height) }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                android.util.Log.w("OMPRemote", "Agent session timed out", e)
                failure = "Timed out connecting to ${target.displayName}."
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                android.util.Log.w("OMPRemote", "Agent session ended unexpectedly", e)
                failure = "Could not open ${target.displayName}: ${e.message ?: e.javaClass.simpleName}"
                agentFailure = failure
            } finally {
                if (agentFailure == null) {
                    showRoster(failure.orEmpty(), error = failure != null)
                } else {
                    showRoster()
                    web.evaluateJavascript(
                        "showAgentError(${JSONObject.quote(target.id)}, ${JSONObject.quote(agentFailure)})", null)
                }
                active = false
                attached = false
                historyJob?.cancel()
                historyJob = null
                sessionBack.isEnabled = false
                connection = null
                refreshAgents()
            }
        }
    }

    private suspend fun attach(endpoint: SshProfile.Endpoint, target: AgentTarget, start: Boolean, width: Int, height: Int) {
        val ssh = profile.session(endpoint)
        try {
            ssh.connect(8_000)
            TmuxControl.exec(ssh, TmuxControl.ensure(target, start),
                timeoutMillis = if (start && target is ManagedAgent) 20_000 else 8_000)
            val terminal = ssh.openChannel("exec") as ChannelExec
            terminal.setCommand(TmuxControl.attach(target.sessionName))
            terminal.setPtyType("xterm-256color", width, height, 0, 0)
            terminal.setPty(true)
            val output = terminal.inputStream
            val keyboard = terminal.outputStream
            try {
                terminal.connect(8_000)
                withContext(Dispatchers.Main) {
                    attached = true
                    showSession(target, "connected", "Connected over SSH")
                }
                coroutineScope {
                    val writer = launch {
                        for (event in input) when (event) {
                            is Input.Text -> {
                                keyboard.write(event.value.toByteArray(Charsets.UTF_8))
                                keyboard.flush()
                            }
                            is Input.Resize -> terminal.setPtySize(event.cols, event.rows, 0, 0)
                        }
                    }
                    try {
                        val bytes = ByteArray(8192)
                        while (true) {
                            val count = runInterruptible { output.read(bytes) }
                            if (count == -1) break
                            val encoded = Base64.encodeToString(bytes, 0, count, Base64.NO_WRAP)
                            withContext(Dispatchers.Main) {
                                web.evaluateJavascript("receive('$encoded')", null)
                            }
                        }
                    } finally {
                        writer.cancel()
                    }
                }
                if (terminal.exitStatus > 0) error("The tmux connection closed with exit ${terminal.exitStatus}.")
            } finally {
                terminal.disconnect()
            }
        } finally {
            ssh.disconnect()
        }
    }
}