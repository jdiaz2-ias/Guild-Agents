package com.ompremote.android

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal class TaskBoardStore(
    context: Context,
    databaseName: String = "task-board.db",
    private val isManagedAgent: (String) -> Boolean = { false },
) :
    SQLiteOpenHelper(context, databaseName, null, 1) {

    private data class Task(
        val title: String,
        val description: String,
        val criteria: String,
        val agent: String,
        val status: String,
        val blockedReason: String,
        val result: String,
    ) {
        fun details() = "Title: $title\nDescription: $description\nAcceptance criteria: $criteria"

        fun values() = ContentValues(9).apply {
            put("title", title)
            put("description", description)
            put("criteria", criteria)
            put("agent", agent)
            put("status", status)
            put("blocked_reason", blockedReason)
            put("result", result)
        }

        fun json(id: String, projectId: String) = JSONObject()
            .put("id", id)
            .put("projectId", projectId)
            .put("title", title)
            .put("description", description)
            .put("criteria", criteria)
            .put("agent", agent)
            .put("status", status)
            .put("blockedReason", blockedReason)
            .put("result", result)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE project (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL)")
        db.execSQL(
            """CREATE TABLE task (
                id TEXT PRIMARY KEY NOT NULL,
                project_id TEXT NOT NULL REFERENCES project(id),
                title TEXT NOT NULL,
                description TEXT NOT NULL,
                criteria TEXT NOT NULL,
                agent TEXT NOT NULL,
                status TEXT NOT NULL,
                blocked_reason TEXT NOT NULL,
                result TEXT NOT NULL
            )""",
        )
        db.execSQL("CREATE INDEX task_project ON task(project_id)")
        db.execSQL(
            """CREATE TABLE history (
                task_id TEXT NOT NULL REFERENCES task(id),
                at INTEGER NOT NULL,
                kind TEXT NOT NULL,
                previous TEXT,
                next TEXT
            )""",
        )
        db.execSQL("CREATE INDEX history_task ON history(task_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Unsupported task board database upgrade: $oldVersion to $newVersion")
    }

    fun listProjects(): JSONArray = readableDatabase.rawQuery(
        "SELECT id, name FROM project ORDER BY rowid", null,
    ).use { rows ->
        JSONArray().apply {
            while (rows.moveToNext()) put(JSONObject().put("id", rows.getString(0)).put("name", rows.getString(1)))
        }
    }

    fun createProject(name: String): String? {
        if (name.length > 80 || name.isBlank()) return null
        val id = UUID.randomUUID().toString()
        writableDatabase.insertOrThrow("project", null, ContentValues(2).apply {
            put("id", id)
            put("name", name.trim())
        })
        return id
    }

    fun listTasks(projectId: String): JSONArray = readableDatabase.rawQuery(
        "SELECT $TASK_COLUMNS, id FROM task WHERE project_id = ? ORDER BY rowid", arrayOf(projectId),
    ).use { rows ->
        JSONArray().apply {
            while (rows.moveToNext()) put(rows.task().json(rows.getString(7), projectId))
        }
    }

    fun saveTask(
        projectId: String,
        id: String,
        title: String,
        description: String,
        criteria: String,
        agent: String,
        status: String,
        blockedReason: String,
        result: String,
    ): String? {
        if (title.length > 120 || title.isBlank() || description.length > 8000 || criteria.length > 4000 ||
            blockedReason.length > 500 || result.length > 4000 ||
            (agent.isNotEmpty() && !isManagedAgent(agent) && !agent.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,31}"))) ||
            status !in STATUSES || (id.isEmpty() && status != PENDING)
        ) return null

        val task = Task(title.trim(), description, criteria, agent, status, blockedReason, result)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val taskId = if (id.isEmpty()) {
                if (!db.rawQuery("SELECT 1 FROM project WHERE id = ?", arrayOf(projectId)).use { it.moveToFirst() }) {
                    return null
                }
                val newId = UUID.randomUUID().toString()
                db.insertOrThrow("task", null, task.values().apply {
                    put("id", newId)
                    put("project_id", projectId)
                })
                val at = System.currentTimeMillis()
                db.appendHistory(newId, at, "created", to = task.details())
                db.appendChange(newId, at, "agent", "", task.agent)
                db.appendChange(newId, at, "blocked", "", task.blockedReason)
                db.appendChange(newId, at, "result", "", task.result)
                newId
            } else {
                val scope = arrayOf(id, projectId)
                val old = db.rawQuery("SELECT $TASK_COLUMNS FROM task WHERE $TASK_SCOPE", scope).use {
                    if (it.moveToFirst()) it.task() else null
                } ?: return null
                if (old != task) {
                    db.update("task", task.values(), TASK_SCOPE, scope)
                    val at = System.currentTimeMillis()
                    db.appendChange(id, at, "agent", old.agent, task.agent)
                    db.appendChange(id, at, "status", old.status, task.status)
                    db.appendChange(id, at, "blocked", old.blockedReason, task.blockedReason)
                    db.appendChange(id, at, "result", old.result, task.result)
                    if (old.title != task.title || old.description != task.description || old.criteria != task.criteria) {
                        db.appendHistory(id, at, "details", old.details(), task.details())
                    }
                }
                id
            }
            db.setTransactionSuccessful()
            return taskId
        } finally {
            db.endTransaction()
        }
    }

    fun taskHistory(id: String): JSONArray = readableDatabase.rawQuery(
        "SELECT at, kind, previous, next FROM history WHERE task_id = ? ORDER BY rowid", arrayOf(id),
    ).use { rows ->
        JSONArray().apply {
            while (rows.moveToNext()) {
                put(JSONObject().put("at", rows.getLong(0)).put("kind", rows.getString(1)).apply {
                    if (!rows.isNull(2)) put("from", rows.getString(2))
                    if (!rows.isNull(3)) put("to", rows.getString(3))
                })
            }
        }
    }

    fun taskAgent(id: String): String? = readableDatabase.rawQuery(
        "SELECT agent FROM task WHERE id = ?", arrayOf(id),
    ).use { row ->
        if (row.moveToFirst()) row.getString(0).takeIf(String::isNotEmpty) else null
    }

    fun hasAssignedTasks(agent: String): Boolean = readableDatabase.rawQuery(
        "SELECT 1 FROM task WHERE agent = ? LIMIT 1", arrayOf(agent),
    ).use { it.moveToFirst() }

    fun taskPrompt(id: String): String? = readableDatabase.rawQuery(
        """SELECT project.name, task.title, task.description, task.criteria
            FROM task JOIN project ON project.id = task.project_id WHERE task.id = ?""", arrayOf(id),
    ).use { row ->
        if (!row.moveToFirst()) return@use null
        buildString {
            append("Task ID: ").append(id)
            append("\nProject: ").append(row.getString(0))
            append("\nTitle: ").append(row.getString(1))
            append("\nDescription:")
            row.getString(2).let { if (it.isNotEmpty()) append('\n').append(it) }
            append("\nAcceptance criteria:")
            row.getString(3).let { if (it.isNotEmpty()) append('\n').append(it) }
        }
    }

    private fun SQLiteDatabase.appendChange(id: String, at: Long, kind: String, from: String, to: String) {
        if (from != to) appendHistory(id, at, kind, from, to)
    }

    private fun SQLiteDatabase.appendHistory(id: String, at: Long, kind: String, from: String? = null, to: String? = null) {
        insertOrThrow("history", null, ContentValues(5).apply {
            put("task_id", id)
            put("at", at)
            put("kind", kind)
            put("previous", from)
            put("next", to)
        })
    }

    private fun Cursor.task() = Task(getString(0), getString(1), getString(2), getString(3), getString(4), getString(5), getString(6))

    private companion object {
        const val TASK_COLUMNS = "title, description, criteria, agent, status, blocked_reason, result"
        const val TASK_SCOPE = "id = ? AND project_id = ?"
        const val PENDING = "pending"
        val STATUSES = setOf(PENDING, "in_progress", "review", "done")
    }
}
