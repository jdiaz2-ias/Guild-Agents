package com.ompremote.android

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout

internal object TmuxControl {
    private const val bin = "/opt/homebrew/bin/tmux"
    const val OMP_PATH = "\"\$HOME/.local/bin:\$HOME/.bun/bin:/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin\""

    fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    fun attach(name: String) = "exec $bin attach-session -t ${quote("=$name")}"
    fun stop(name: String) = "$bin kill-session -t ${quote("=$name")}"
    fun history(name: String) = "$bin capture-pane -p -J -S -2000 -t ${quote("=$name:")}"
    fun status(names: List<String>): String = "test -x $bin || exit 1; " +
        "for name in ${names.joinToString(" ", transform = ::quote)}; do if $bin has-session -t \"=\$name\" 2>/dev/null; " +
        "then printf '%s\\n' \"\$name\"; fi; done"

    fun ensure(target: AgentTarget, start: Boolean): String {
        val name = target.sessionName
        val session = quote(name)
        val exists = "$bin has-session -t ${quote("=$name")} 2>/dev/null"
        if (!start) return "$exists || { printf '%s\\n' 'Agent session is not running.'; exit 1; }"
        if (target is ManagedAgent) return "$exists || (${managedStart(target, session, exists)})"
        val root = "\"${OrchestratorControl.ROOT}\""
        val directory = (target as OrchestratorControl.OrchestratedAgent).directory
        val launcher = "$root/bin/${quote(directory)}"
        return "$exists || $bin new-session -d -s $session -c $root " +
            "/usr/bin/env PATH=/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin $launcher || $exists"
    }

    private fun managedStart(target: ManagedAgent, session: String, exists: String): String {
        val launch = requireNotNull(target.launch)
        val workspace = if (launch.relativeWorkspace.isEmpty()) "\"\$documents\""
            else "\"\$documents\"/${quote(launch.relativeWorkspace)}"
        val model = quote(launch.model)
        val modelCheck = quote("import json,sys; sys.exit(not any(m['provider'] + '/' + m['id'] == sys.argv[1] for m in json.load(sys.stdin)['models']))")
        return """
            fail() { printf '%s\n' "${'$'}1"; exit 1; }
            unset OMP_PROFILE
            export PATH=$OMP_PATH
            cd -P "${'$'}HOME" || fail 'Could not open the SSH account home.'
            home=${'$'}PWD
            documents="${'$'}home/Documents"
            expected=$workspace
            cd -P "${'$'}expected" 2>/dev/null && [ "${'$'}PWD" = "${'$'}expected" ] ||
                fail 'Workspace is missing or resolves outside its selected Documents path. Edit the agent and choose it again.'
            omp_bin=${'$'}(command -v omp) || fail 'OMP is not installed or is not on the Mac SSH PATH.'
            "${'$'}omp_bin" models --json | /usr/bin/python3 -c $modelCheck $model ||
                fail 'The selected model is not available in OMP for this workspace.'
            history="${'$'}home/.omp/remote-agents/${target.sessionName}/sessions"
            /bin/mkdir -p "${'$'}history" || fail 'Could not create the OMP session directory.'
            $bin new-session -d -s $session -c "${'$'}PWD" \
                /usr/bin/env -u OMP_PROFILE "PATH=${'$'}PATH" "${'$'}omp_bin" launch \
                --cwd "${'$'}PWD" --model $model --session-dir "${'$'}history" ||
                $exists || fail 'Could not start the agent in tmux.'
            $exists || fail 'OMP exited before its tmux session could be opened.'
        """.trimIndent()
    }

    suspend fun exec(ssh: Session, command: String, timeoutMillis: Long = 8_000): String = withTimeout(timeoutMillis) {
        val channel = ssh.openChannel("exec") as ChannelExec
        channel.setCommand(command)
        val output = channel.inputStream
        try {
            channel.connect(5_000)
            val text = runInterruptible { output.readBytes().decodeToString() }
            while (!channel.isClosed) delay(10)
            check(channel.exitStatus == 0) {
                text.trim().take(240).ifEmpty { "Remote command failed (exit ${channel.exitStatus})." }
            }
            text
        } finally {
            channel.disconnect()
        }
    }
}
