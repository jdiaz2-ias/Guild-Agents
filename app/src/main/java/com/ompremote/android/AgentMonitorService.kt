package com.ompremote.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.jcraft.jsch.Session
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class AgentState { OFFLINE, UNKNOWN, WORKING, IDLE, APPROVAL, QUESTION }

internal enum class MonitorEvent(val text: String) {
    FINISHED("Finished a turn"), APPROVAL("Tool approval needed"), QUESTION("Question needs your answer"),
    PROMPT_RESOLVED(""),
}

/** Tracks only reliable adjacent samples for finishes, and retains pending prompts through unknown samples. */
internal class MonitorTransitions {
    private var wasWorking = false
    private var prompt: AgentState? = null
    private var pendingTool: String? = null

    fun observe(sample: AgentState?, tool: String? = null): MonitorEvent? {
        val state = sample ?: AgentState.UNKNOWN
        val finished = wasWorking && state == AgentState.IDLE
        wasWorking = state == AgentState.WORKING
        return when (state) {
            AgentState.UNKNOWN -> null
            AgentState.APPROVAL, AgentState.QUESTION -> {
                if (prompt == state && pendingTool == tool) return null
                prompt = state
                pendingTool = tool
                when (state) {
                    AgentState.APPROVAL -> MonitorEvent.APPROVAL
                    else -> MonitorEvent.QUESTION
                }
            }
            else -> {
                val resolved = prompt != null
                prompt = null
                pendingTool = null
                when {
                    finished -> MonitorEvent.FINISHED
                    resolved -> MonitorEvent.PROMPT_RESOLVED
                    else -> null
                }
            }
        }
    }
}

internal class AgentMonitorService : Service() {
    private lateinit var notifications: NotificationManager
    private var monitor: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            setOptIn(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (monitor != null) return START_NOT_STICKY

        notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(MONITOR_CHANNEL, "Agent monitor", NotificationManager.IMPORTANCE_LOW))
        if (notifications.getNotificationChannel(EVENT_CHANNEL) == null) {
            val previous = notifications.getNotificationChannel(LEGACY_EVENT_CHANNEL)
            val importance = previous?.importance ?: NotificationManager.IMPORTANCE_DEFAULT
            val sound = if (previous == null) RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) else previous.sound
            val audio = previous?.audioAttributes ?: AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .build()
            notifications.createNotificationChannel(
                NotificationChannel(EVENT_CHANNEL, "Agent alerts", importance).apply {
                    setSound(sound, audio)
                    if (previous?.shouldVibrate() == true && previous.vibrationPattern != null) {
                        vibrationPattern = previous.vibrationPattern
                    }
                    enableVibration(previous?.shouldVibrate() == true ||
                        (importance >= NotificationManager.IMPORTANCE_DEFAULT && sound != null))
                },
            )
        }
        clearEvents()
        try {
            startForeground(MONITOR_ID, foregroundNotification("Connecting to your Mac…"))
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Could not start foreground agent monitor", e)
            stopSelf()
            return START_NOT_STICKY
        } catch (e: SecurityException) {
            Log.w(TAG, "Foreground agent monitor not permitted", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!notifications.areNotificationsEnabled()) {
            stopSelf()
            return START_NOT_STICKY
        }
        active.value = true
        monitor = CoroutineScope(Dispatchers.Main).launch { poll() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        monitor?.cancel()
        active.value = false
        if (::notifications.isInitialized) clearEvents()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun clearEvents() {
        notifications.cancel(ORCHESTRATED_EVENT_ID)
        notifications.cancel(MANAGED_EVENT_ID)
        for (notification in notifications.activeNotifications) {
            if (notification.id == MANAGED_EVENT_ID && notification.tag?.startsWith(MANAGED_EVENT_TAG_PREFIX) == true) {
                notifications.cancel(notification.tag, notification.id)
            }
        }
    }

    private suspend fun poll() {
        val profile = SshProfile(this)
        val wardrobe = WardrobeStore(this)
        var endpoint: SshProfile.Endpoint? = null
        var ssh: Session? = null
        var available: Boolean? = null
        val orchestratedTransitions = mutableMapOf<String, MonitorTransitions>()
        val managedTransitions = mutableMapOf<String, MonitorTransitions>()
        var orchestratedIds: List<String> = emptyList()
        try {
            while (isActiveForNotifications()) {
                val current = profile.endpoint()
                if (current == null) break
                if (endpoint != current) {
                    withContext(Dispatchers.IO) { ssh?.disconnect(); ssh = null }
                    if (endpoint != null) {
                        clearEvents()
                        orchestratedTransitions.clear()
                        managedTransitions.clear()
                    }
                }
                val managed = withContext(Dispatchers.IO) { wardrobe.managedAgents().associateBy { it.id } }
                val tracked = managedTransitions.keys.iterator()
                while (tracked.hasNext()) {
                    val id = tracked.next()
                    if (id !in managed) {
                        notifications.cancel(managedEventTag(id), MANAGED_EVENT_ID)
                        tracked.remove()
                    }
                }
                val snapshot = withContext(Dispatchers.IO) {
                    try {
                        val session = ssh?.takeIf { it.isConnected } ?: profile.session(current).also {
                            ssh?.disconnect()
                            ssh = it
                            it.connect(8_000)
                        }
                        orchestratedIds = try {
                            OrchestratorControl.list(session).map { it.id }
                        } catch (e: Exception) {
                            if (e is CancellationException && e !is TimeoutCancellationException) throw e
                            orchestratedIds
                        }
                        AgentStatus.read(session, managed.values.map { it.sessionName }, orchestratedIds.toSet())
                    } catch (e: Exception) {
                        if (e is CancellationException && e !is TimeoutCancellationException) throw e
                        ssh?.disconnect()
                        ssh = null
                        null
                    }
                }
                if (!isActiveForNotifications()) break
                val reachable = snapshot?.values?.any { it.state != AgentState.UNKNOWN } == true
                if (reachable != available) {
                    available = reachable
                    notifications.notify(MONITOR_ID, foregroundNotification(
                        if (reachable) "Watching for agent events" else "Agent status unavailable · Retrying…",
                    ))
                }
                for (agent in orchestratedIds) {
                    if (agent !in orchestratedTransitions) notifications.cancel(managedEventTag(agent), ORCHESTRATED_EVENT_ID)
                }
                orchestratedTransitions.keys.retainAll(orchestratedIds)
                for (id in orchestratedIds) {
                    observe(OrchestratorControl.OrchestratedAgent(id, id, ""),
                        orchestratedTransitions.getOrPut(id, ::MonitorTransitions), snapshot?.get(id.lowercase()))
                }
                for ((id, agent) in managed) {
                    val transition = managedTransitions.getOrPut(id, ::MonitorTransitions)
                    observe(agent, transition, snapshot?.get(agent.sessionName))
                }
                delay(POLL_INTERVAL_MS)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Agent notification permission changed", e)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                ssh?.disconnect()
                wardrobe.close()
            }
            if (kotlin.coroutines.coroutineContext.isActive) stopSelf()
        }
    }

    private suspend fun isActiveForNotifications() =
        kotlin.coroutines.coroutineContext.isActive && notifications.areNotificationsEnabled()

    private fun foregroundNotification(status: String): Notification {
        val stop = PendingIntent.getService(this, 0, Intent(this, AgentMonitorService::class.java)
            .setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, MONITOR_CHANNEL)
            .setSmallIcon(R.drawable.ic_agent_notification)
            .setContentTitle("OMP agent monitor")
            .setContentText(status)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setShowWhen(false)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun observe(agent: AgentTarget, transition: MonitorTransitions, sample: AgentStatus.Sample?) {
        when (val event = transition.observe(sample?.state, sample?.tool)) {
            null -> Unit
            MonitorEvent.PROMPT_RESOLVED -> notifications.cancel(eventTag(agent), eventId(agent))
            else -> notify(agent, event)
        }
    }

    private fun notify(agent: AgentTarget, event: MonitorEvent) {
        val tag = eventTag(agent)
        val open = Intent().setClassName(packageName, packageName + NOTIFICATION_ALIAS)
            .putExtra(EXTRA_AGENT, agent.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (tag != null) {
            // PendingIntent identity ignores extras; use the full stable profile ID.
            open.data = Uri.Builder().scheme("ompremote").authority("agent").appendPath(agent.id).build()
        }
        val id = eventId(agent)
        val pending = PendingIntent.getActivity(this, id, open, PendingIntent.FLAG_IMMUTABLE)
        notifications.notify(tag, id, Notification.Builder(this, EVENT_CHANNEL)
            .setSmallIcon(R.drawable.ic_agent_notification)
            .setContentTitle(agent.displayName)
            .setContentText(event.text)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build())
    }

    companion object {
        const val EXTRA_AGENT = "com.ompremote.android.extra.AGENT"
        const val NOTIFICATION_ALIAS = ".OpenAgentNotification"
        private const val TAG = "AgentMonitorService"
        private const val ACTION_STOP = "com.ompremote.android.action.STOP_MONITOR"
        private const val MONITOR_CHANNEL = "agent_monitor"
        private const val LEGACY_EVENT_CHANNEL = "agent_events"
        private const val EVENT_CHANNEL = "agent_alerts"
        private const val OPT_IN = "monitor_opt_in"
        private const val MONITOR_ID = 100
        private const val MANAGED_EVENT_ID = 200
        private const val MANAGED_EVENT_TAG_PREFIX = "managed_agent:"
        private const val POLL_INTERVAL_MS = 5_000L
        private val active = MutableStateFlow(false)
        val running: StateFlow<Boolean> = active.asStateFlow()

        private fun preferences(context: Context) = context.getSharedPreferences("agent_notifications", MODE_PRIVATE)

        fun optIn(context: Context): Boolean? = preferences(context).let {
            if (it.contains(OPT_IN)) it.getBoolean(OPT_IN, false) else null
        }

        fun setOptIn(context: Context, enabled: Boolean?) {
            preferences(context).edit().apply {
                if (enabled == null) remove(OPT_IN) else putBoolean(OPT_IN, enabled)
            }.apply()
        }

        fun disable(context: Context) {
            setOptIn(context, false)
            stop(context)
        }

        fun start(context: Context): Boolean {
            if (!context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) return false
            return try {
                ContextCompat.startForegroundService(context, Intent(context, AgentMonitorService::class.java))
                true
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Could not request agent monitor start", e)
                false
            } catch (e: SecurityException) {
                Log.w(TAG, "Agent monitor start not permitted", e)
                false
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AgentMonitorService::class.java))
        }

        private const val ORCHESTRATED_EVENT_ID = MANAGED_EVENT_ID + 1

        private fun eventId(agent: AgentTarget) =
            if (agent is ManagedAgent) MANAGED_EVENT_ID else ORCHESTRATED_EVENT_ID

        private fun eventTag(agent: AgentTarget) =
            managedEventTag(agent.id)

        private fun managedEventTag(id: String) = "$MANAGED_EVENT_TAG_PREFIX$id"
    }
}
