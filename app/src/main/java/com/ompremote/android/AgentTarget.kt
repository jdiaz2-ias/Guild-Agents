package com.ompremote.android

internal sealed interface AgentTarget {
    val id: String
    val displayName: String
    val sessionName: String
}

internal data class ManagedAgent(
    override val id: String,
    override val displayName: String,
    val description: String,
    val workspace: String?,
    val model: String?,
) : AgentTarget {
    override val sessionName = "omp-agent-${id.removePrefix("local-")}"
    val launch = if (workspace != null && model != null) ManagedLaunch.parse(workspace, model) else null
}

internal data class ManagedLaunch private constructor(val relativeWorkspace: String, val model: String) {
    companion object {
        private const val ROOT = "~/Documents"
        private val provider = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")

        fun parse(workspace: String, model: String): ManagedLaunch? {
            val relative = when {
                workspace == ROOT -> ""
                workspace.startsWith("$ROOT/") -> workspace.removePrefix("$ROOT/").takeIf { path ->
                    path.length <= 4096 && path.split('/').all { part ->
                        part.isNotBlank() && part != "." && part != ".." && part.none(Char::isISOControl)
                    }
                } ?: return null
                else -> return null
            }
            val split = model.indexOf('/')
            if (split <= 0 || split == model.lastIndex || model.length > 512 ||
                !provider.matches(model.substring(0, split)) || model.any { it.isWhitespace() || it.isISOControl() }
            ) return null
            return ManagedLaunch(relative, model)
        }
    }
}
