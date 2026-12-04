package com.ompremote.android

import com.jcraft.jsch.Session
import org.json.JSONArray

internal object AgentStatus {
    private const val command = "PATH=/opt/homebrew/bin:/usr/bin:/bin exec /usr/bin/python3 " +
        "\"${OrchestratorControl.ROOT}/panel/server.py\" --mobile-status"

    data class Sample(val state: AgentState, val tool: String?)

    suspend fun read(ssh: Session, managedSessions: List<String> = emptyList(), knownSessions: Set<String> = emptySet()): Map<String, Sample> {
        val statusCommand = if (managedSessions.isEmpty()) command else
            "OMP_REMOTE_AGENTS=${TmuxControl.quote(managedSessions.joinToString(","))} $command"
        val rows = JSONArray(TmuxControl.exec(ssh, statusCommand))
        val requested = managedSessions.toSet()
        val statuses = mutableMapOf<String, Sample>()
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val name = row.getString("name")
            if (name !in requested && name !in knownSessions) continue
            val state = when (row.getString("state")) {
                "offline" -> AgentState.OFFLINE
                "working" -> AgentState.WORKING
                "idle" -> AgentState.IDLE
                "approval" -> AgentState.APPROVAL
                "question" -> AgentState.QUESTION
                else -> AgentState.UNKNOWN
            }
            statuses[name] = Sample(state, if (state == AgentState.APPROVAL) row.optString("tool") else null)
        }
        return statuses
    }
}
