package com.ompremote.android

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TaskBoardStoreTest {
    @Test
    fun rejectsInvalidAssignmentsAndCrossProjectUpdatesWithoutChangingHistory() = withDatabase { context, name ->
        TaskBoardStore(context, name).use { board ->
            val one = checkNotNull(board.createProject("Mobile"))
            val two = checkNotNull(board.createProject("Data"))
            assertNull(board.createProject("  "))
            assertNull(board.saveTask("missing", "", "Orphan", "", "", "", "pending", "", ""))
            assertNull(board.saveTask(one, "", "Visual", "", "", "local-test", "pending", "", ""))
            assertNull(board.saveTask(one, "", "Not started", "", "", "Suna", "in_progress", "", ""))
            val id = checkNotNull(board.saveTask(one, "", "Review APK", "", "", "", "pending", "", ""))
            assertNull(board.saveTask(two, id, "Wrong owner", "", "", "Suna", "done", "", ""))
            assertNull(board.saveTask(one, id, "Review APK", "", "", "Suna", "bogus", "", ""))
            assertEquals("Review APK", board.listTasks(one).getJSONObject(0).getString("title"))
            assertEquals(0, board.listTasks(two).length())
            assertEquals(listOf("created"), kinds(board.taskHistory(id)))
        }
    }

    @Test
    fun retainsProjectAndTaskHistoryAfterDatabaseReopenWithoutNoopEvents() = withDatabase { context, name ->
        val (project, id) = TaskBoardStore(context, name).use { board ->
            val project = checkNotNull(board.createProject("Android"))
            val id = checkNotNull(board.saveTask(project, "", "Build APK", "Compile\nSign", "APK verifies", "Erick", "pending", "", ""))
            repeat(2) {
                assertEquals(id, board.saveTask(project, id, "Build APK", "Compile\nSign", "APK verifies", "Suna", "review", "Signing key", "Built"))
            }
            project to id
        }
        TaskBoardStore(context, name).use { board ->
            val task = board.listTasks(project).getJSONObject(0)
            assertEquals("review", task.getString("status"))
            assertEquals("Signing key", task.getString("blockedReason"))
            assertEquals("Built", task.getString("result"))
            assertEquals(Agent.Suna.id, board.taskAgent(id))
            assertEquals("Task ID: $id\nProject: Android\nTitle: Build APK\nDescription:\nCompile\nSign\nAcceptance criteria:\nAPK verifies", board.taskPrompt(id))
            val history = board.taskHistory(id)
            assertEquals(listOf("created", "agent", "agent", "status", "blocked", "result"), kinds(history))
            assertEquals("Erick", history.getJSONObject(1).getString("to"))
            assertEquals("Erick", history.getJSONObject(2).getString("from"))
            assertEquals("Suna", history.getJSONObject(2).getString("to"))
        }
    }

    @Test
    fun retainsManagedAssignmentAcrossStatusChangesAndLetsItBeUnassigned() = withDatabase { context, name ->
        val agent = "local-${UUID.randomUUID()}"
        TaskBoardStore(context, name) { it == agent }.use { board ->
            val project = checkNotNull(board.createProject("Mobile"))
            val task = checkNotNull(board.saveTask(project, "", "Run lint", "", "", agent, "pending", "", ""))
            assertEquals(task, board.saveTask(project, task, "Run lint", "", "", agent, "review", "", ""))
            assertEquals(agent, board.taskAgent(task))
            assertEquals(true, board.hasAssignedTasks(agent))
            assertEquals(task, board.saveTask(project, task, "Run lint", "", "", "", "review", "", ""))
            assertNull(board.taskAgent(task))
            assertEquals(false, board.hasAssignedTasks(agent))
        }
    }

    private fun kinds(events: JSONArray) = List(events.length()) { events.getJSONObject(it).getString("kind") }

    private fun withDatabase(block: (Context, String) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "board-test-${UUID.randomUUID()}.db"
        try {
            block(context, name)
        } finally {
            context.deleteDatabase(name)
        }
    }
}
