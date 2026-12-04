package com.ompremote.android

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

internal class WardrobeStore(context: Context) : SQLiteOpenHelper(context, "wardrobe.db", null, 5) {
    data class Profile(val displayName: String, val description: String, val workspace: String?, val model: String?)

    private companion object {
        const val LOCAL_PREFIX = "local-"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE appearance (agent TEXT PRIMARY KEY NOT NULL, outfit TEXT NOT NULL)")
        db.execSQL("CREATE TABLE quick_actions (agent TEXT NOT NULL, position INTEGER NOT NULL, action TEXT NOT NULL, PRIMARY KEY (agent, position))")
        createProfiles(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createProfiles(db)
        else {
            if (oldVersion < 3) db.execSQL("ALTER TABLE agent_profile ADD COLUMN workspace TEXT")
            if (oldVersion < 4) db.execSQL("ALTER TABLE agent_profile ADD COLUMN model TEXT")
        }
        if (oldVersion < 5) db.execSQL(
            "CREATE TABLE quick_actions (agent TEXT NOT NULL, position INTEGER NOT NULL, action TEXT NOT NULL, PRIMARY KEY (agent, position))")
    }

    private fun createProfiles(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE agent_profile (agent TEXT PRIMARY KEY NOT NULL, display_name TEXT NOT NULL, description TEXT NOT NULL, workspace TEXT, model TEXT)")
    }

    fun loadProfile(agent: String): Profile? = readableDatabase.query(
        "agent_profile", arrayOf("display_name", "description", "workspace", "model"), "agent = ?", arrayOf(agent), null, null, null,
    ).use { if (it.moveToFirst()) Profile(it.getString(0), it.getString(1), it.getString(2), it.getString(3)) else null }

    fun createManagedAgent(displayName: String, description: String, workspace: String, model: String): String {
        val id = LOCAL_PREFIX + UUID.randomUUID()
        writableDatabase.insertOrThrow("agent_profile", null, profileValues(id, displayName, description, workspace, model))
        return id
    }

    fun managedAgents(): List<ManagedAgent> = readableDatabase.query(
        "agent_profile", arrayOf("agent", "display_name", "description", "workspace", "model"), "agent GLOB ?",
        arrayOf("$LOCAL_PREFIX*"), null, null, "rowid",
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(ManagedAgent(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getString(4)))
            }
        }
    }

    fun managedAgent(id: String): ManagedAgent? = if (id.startsWith(LOCAL_PREFIX)) loadProfile(id)?.let {
        ManagedAgent(id, it.displayName, it.description, it.workspace, it.model)
    } else null

    fun hasLocalAgent(id: String): Boolean = id.startsWith(LOCAL_PREFIX) && readableDatabase.rawQuery(
        "SELECT 1 FROM agent_profile WHERE agent = ?", arrayOf(id),
    ).use { it.moveToFirst() }

    fun deleteManagedAgent(id: String): Boolean {
        if (!id.startsWith(LOCAL_PREFIX)) return false
        val db = writableDatabase
        val args = arrayOf(id)
        db.beginTransaction()
        try {
            if (db.delete("agent_profile", "agent = ?", args) == 0) return false
            db.delete("appearance", "agent = ?", args)
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    fun saveProfile(agent: String, displayName: String, description: String, workspace: String?, model: String?) {
        val local = agent.startsWith(LOCAL_PREFIX)
        val values = profileValues(agent, displayName, description, workspace.takeIf { local }, model.takeIf { local })
        if (local) {
            writableDatabase.update("agent_profile", values, "agent = ?", arrayOf(agent))
        } else {
            writableDatabase.replaceOrThrow("agent_profile", null, values)
        }
    }

    private fun profileValues(agent: String, displayName: String, description: String, workspace: String?, model: String?) = ContentValues(5).apply {
        put("agent", agent)
        put("display_name", displayName)
        put("description", description)
        put("workspace", workspace)
        put("model", model)
    }

    fun load(agent: String): String? = readableDatabase.query(
        "appearance", arrayOf("outfit"), "agent = ?", arrayOf(agent), null, null, null,
    ).use { if (it.moveToFirst()) it.getString(0) else null }

    fun save(agent: String, outfit: String?) {
        if (outfit == null) {
            writableDatabase.delete("appearance", "agent = ?", arrayOf(agent))
        } else {
            writableDatabase.replaceOrThrow("appearance", null, ContentValues(2).apply {
                put("agent", agent)
                put("outfit", outfit)
            })
        }
    }

    fun quickActions(agent: String): List<String> = readableDatabase.query(
        "quick_actions", arrayOf("action"), "agent = ?", arrayOf(agent),
        null, null, "position",
    ).use { buildList { while (it.moveToNext()) add(it.getString(0)) } }

    fun saveQuickActions(agent: String, actions: List<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("quick_actions", "agent = ?", arrayOf(agent))
            actions.filter { it.isNotBlank() }.take(5).forEachIndexed { position, action ->
                db.insertOrThrow("quick_actions", null, ContentValues(3).apply {
                    put("agent", agent)
                    put("position", position)
                    put("action", action.take(240))
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
