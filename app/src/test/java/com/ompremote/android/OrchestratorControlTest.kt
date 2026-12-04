package com.ompremote.android

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchestratorControlTest {
    @Test
    fun existingTeamIsDiscoveredWithoutOverwritingErick() = withHome { home, root ->
        val ids = listOf("debbie", "erick", "ezequielo", "leo", "senai", "suna")
        ids.forEach { root.resolve("agents/$it").mkdirs() }
        root.resolve("agents/config.yml").writeText("not an agent")
        val launcher = root.resolve("bin/erick")
        root.resolve("bin").mkdirs()
        launcher.writeText("existing launcher")

        runCommand(home, OrchestratorControl.seedCommand)

        assertEquals(ids, runCommand(home, OrchestratorControl.listCommand).lines())
        assertEquals("existing launcher", launcher.readText())
    }

    @Test
    fun freshHomeSeedsOnlyErickAndAnEmptyTeamStaysEmpty() = withHome { home, root ->
        runCommand(home, OrchestratorControl.seedCommand)

        assertEquals("erick", runCommand(home, OrchestratorControl.listCommand))
        assertTrue(root.resolve("agents/erick/config.yml").isFile)
        assertTrue(root.resolve("agents/erick/instructions.md").isFile)
        assertTrue(root.resolve("bin/erick").canExecute())
        assertTrue(root.resolve("runs/erick/sessions").isDirectory)
        assertFalse(root.resolve("panel").exists())
        runCommand(home, "/bin/bash -n ${TmuxControl.quote(root.resolve("bin/erick").path)}")

        assertTrue(root.resolve("agents/erick").renameTo(root.resolve("archived-erick")))
        runCommand(home, OrchestratorControl.seedCommand)
        assertEquals("", runCommand(home, OrchestratorControl.listCommand))
    }

    @Test
    fun validIdAcceptsAndRejects() {
        assertTrue(OrchestratorControl.validId("Erick"))
        assertTrue(OrchestratorControl.validId("agent.two-x"))
        assertFalse(OrchestratorControl.validId(""))
        assertFalse(OrchestratorControl.validId("../escape"))
        assertFalse(OrchestratorControl.validId("has space"))
    }

    private fun withHome(block: (File, File) -> Unit) {
        val home = kotlin.io.path.createTempDirectory("omp test home ").toFile()
        try {
            block(home, home.resolve("Documents/omp-orchestration"))
        } finally {
            home.deleteRecursively()
        }
    }

    private fun runCommand(home: File, command: String): String {
        val process = ProcessBuilder("/bin/sh", "-c", command)
            .redirectErrorStream(true)
            .apply { environment()["HOME"] = home.path }
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        assertEquals(output, 0, process.waitFor())
        return output.trim()
    }
}
