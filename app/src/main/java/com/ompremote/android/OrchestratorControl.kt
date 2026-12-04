package com.ompremote.android

import com.jcraft.jsch.Session

/**
 * Discovers and manages the agent structure that lives on the Mac under
 * ~/Documents/omp-orchestration: agents/<id> (config + instructions),
 * bin/<id> (launcher) and runs/<id>/sessions. The panel/ project is never touched.
 */
internal object OrchestratorControl {
    const val ROOT = "\$HOME/Documents/omp-orchestration"
    private const val SEED_ID = "erick"
    private const val SEED_MODEL = "openai-codex/gpt-6.2-sol"
    private const val SEED_WORKSPACE = "\$ROOT"
    private val idPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,31}")

    data class OrchestratedAgent(
        override val id: String,
        override val displayName: String,
        val description: String,
        val directory: String = id.lowercase(),
    ) : AgentTarget {
        override val sessionName = id.lowercase()
    }

    fun validId(id: String): Boolean = idPattern.matches(id)

    internal val listCommand = "/bin/sh -c " + TmuxControl.quote("""
        if [ ! -d "$ROOT/agents" ]; then exit 0; fi
        cd "$ROOT/agents" || exit 1
        for directory in *; do
            if [ -d "${'$'}directory" ]; then printf '%s\n' "${'$'}directory"; fi
        done
    """.trimIndent())

    suspend fun list(ssh: Session): List<OrchestratedAgent> =
        TmuxControl.exec(ssh, listCommand).lineSequence()
            .filter(::validId)
            .sorted()
            .map { directory ->
                // Keep the existing Erick profile, outfits, and quick actions under their original ID.
                val id = if (directory == SEED_ID) "Erick" else directory
                OrchestratedAgent(id, id.replaceFirstChar { it.uppercaseChar() }, "", directory)
            }
            .toList()

    /**
     * Creates the omp-orchestration skeleton plus the default Erick agent when the
     * Mac has none. Existing structures are never overwritten or deleted.
     */
    internal val seedCommand: String
        get() = "test -d \"$ROOT/agents\" && exit 0\n" + seedScript(SEED_ID, SEED_MODEL, SEED_WORKSPACE)

    suspend fun seed(ssh: Session) {
        TmuxControl.exec(ssh, seedCommand)
    }

    /** Creates one agent structure (id must already be validated). */
    suspend fun create(ssh: Session, id: String, model: String, workspace: String): Boolean {
        if (!validId(id)) return false
        // An agent tree or launcher that already exists must never be overwritten.
        if (TmuxControl.exec(ssh,
                "test -e '$ROOT/agents/$id' -o -e '$ROOT/bin/$id' -o -e '$ROOT/bin/${id.lowercase()}' && " +
                "printf 'exists'").trim() == "exists") return false
        val quotedModel = TmuxControl.quote(model)
        val relative = workspace.removePrefix("~/Documents").removePrefix("/").trimStart('/')
        val workspaceArg = if (relative.isEmpty()) "\$ROOT" else "\$ROOT/" + TmuxControl.quote(relative)
        TmuxControl.exec(ssh, seedScript(id, quotedModel, workspaceArg))
        return true
    }

    /** Removes an agent's launcher, config and session history. The shared tree stays. */
    suspend fun delete(ssh: Session, id: String) {
        if (!validId(id)) return
        val safe = TmuxControl.quote(id)
        TmuxControl.exec(ssh,
            "/bin/rm -rf '$ROOT/agents/$safe' '$ROOT/bin/$safe' '$ROOT/runs/$safe'")
    }

    suspend fun updateLaunch(ssh: Session, agent: OrchestratedAgent, workspace: String, model: String) {
        val launch = requireNotNull(ManagedLaunch.parse(workspace.ifEmpty { "~/Documents" }, model.ifEmpty { SEED_MODEL }))
        require(validId(agent.directory) && (workspace.isNotEmpty() || model.isNotEmpty()))
        TmuxControl.exec(ssh, "/usr/bin/python3 -c ${TmuxControl.quote(launchUpdateScript)} " +
            "\"$ROOT/bin\"/${TmuxControl.quote(agent.directory)} " +
            "${TmuxControl.quote(workspace.takeIf { it.isNotEmpty() }?.let { "Documents/" + launch.relativeWorkspace }.orEmpty())} " +
            TmuxControl.quote(model) + " 2>&1")
    }

    internal val launchUpdateScript = """
        import os, pathlib, re, shlex, stat, subprocess, sys, tempfile
        path = pathlib.Path(sys.argv[1])
        workspace, model = sys.argv[2:]
        if path.is_symlink() or not path.is_file():
            sys.exit('Launcher file not found.')
        original = path.read_text()
        updated = original
        changes = []
        if workspace:
            if not (pathlib.Path.home() / workspace).is_dir():
                sys.exit('Selected workspace no longer exists.')
            changes.append((r'^WORKSPACE=.*$', 'WORKSPACE=${'$'}{OMP_WORKSPACE:-"${'$'}HOME"/' + shlex.quote(workspace) + '}'))
        if model:
            changes.append((r'^([ \t]*)--model [^\n]+ \\$', None))
        for pattern, replacement in changes:
            updated, count = re.subn(pattern, lambda m: replacement if replacement is not None else
                m[1] + '--model ' + shlex.quote(model) + ' \\', updated, flags=re.M)
            if count != 1:
                sys.exit('Launcher format is not supported.')
        with tempfile.NamedTemporaryFile(mode='w', dir=path.parent, delete=False) as stream:
            temporary = pathlib.Path(stream.name)
            try:
                stream.write(updated)
                stream.flush()
                subprocess.run(['/bin/bash', '-n', str(temporary)], check=True)
                temporary.chmod(stat.S_IMODE(path.stat().st_mode))
                if path.read_text() != original:
                    sys.exit('Launcher changed while updating.')
                os.replace(temporary, path)
            finally:
                temporary.unlink(missing_ok=True)
    """.trimIndent()

    internal fun seedScript(id: String, model: String, workspace: String) = """
        set -e
        /bin/mkdir -p "__ROOT__/agents/__ID__" "__ROOT__/bin" "__ROOT__/runs/__ID__/sessions"
        printf '%s\n' 'autoResume: false' 'retry:' '  modelFallback: false' > "__ROOT__/agents/__ID__/config.yml"
        printf '%s\n' '__INSTRUCTIONS__' > "__ROOT__/agents/__ID__/instructions.md"
        /bin/cat > "__ROOT__/bin/__ID__" <<'OMP_REMOTE_LAUNCHER'
        #!/bin/bash
        set -euo pipefail
        ROOT="$(cd -- "$(dirname -- "${'$'}{BASH_SOURCE[0]}")/.." && pwd)"
        WORKSPACE="${'$'}{OMP_WORKSPACE:-__WORKSPACE__}"
        if [[ ! -d "${'$'}WORKSPACE" ]]; then
          printf 'Workspace does not exist: %s\n' "${'$'}WORKSPACE" >&2
          exit 1
        fi
        exec env -u OMP_PROFILE omp "${'$'}@" \
          --session-dir "${'$'}ROOT/runs/__ID__/sessions" \
          --cwd "${'$'}WORKSPACE" \
          --model __MODEL__ \
          --config "${'$'}ROOT/agents/__ID__/config.yml" \
          --append-system-prompt "${'$'}ROOT/agents/__ID__/instructions.md"
        OMP_REMOTE_LAUNCHER
        /bin/chmod +x "__ROOT__/bin/__ID__"
    """.trimIndent()
        .replace("__ROOT__", ROOT)
        .replace("__ID__", id)
        .replace("__MODEL__", model)
        .replace("__WORKSPACE__", workspace)
        .replace("__INSTRUCTIONS__", "You are $id, an OMP orchestration agent. Keep work scoped, verify changes, and report what you ran.")
}
