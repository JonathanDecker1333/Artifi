package com.artifi.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

internal data class ConversationEntry(
    val query: String,
    val answer: String,
    val workspace: String,
    val timestamp: Long
)

internal object ArtifiStore {
    private const val PREFS = "artifi_local_data"
    private const val HISTORY_KEY = "history"
    private const val WORKSPACES_KEY = "workspaces"
    private const val ACTIVE_WORKSPACE_KEY = "active_workspace"
    private const val DEFAULT_WORKSPACE = "General"
    private const val MAX_HISTORY = 250
    private const val MAX_WORKSPACES = 40

    @Synchronized
    fun addHistory(context: Context, query: String, answer: String, workspace: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val source = runCatching { JSONArray(prefs.getString(HISTORY_KEY, "[]")) }.getOrDefault(JSONArray())
        val updated = JSONArray()
        for (index in (source.length() - MAX_HISTORY + 1).coerceAtLeast(0) until source.length()) {
            updated.put(source.getJSONObject(index))
        }
        updated.put(JSONObject()
            .put("query", query.take(8000))
            .put("answer", answer.take(12000))
            .put("workspace", workspace)
            .put("timestamp", System.currentTimeMillis()))
        prefs.edit().putString(HISTORY_KEY, updated.toString()).apply()
    }

    fun history(context: Context): List<ConversationEntry> {
        val source = runCatching {
            JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(HISTORY_KEY, "[]"))
        }.getOrDefault(JSONArray())
        return (0 until source.length()).mapNotNull { index ->
            runCatching {
                val entry = source.getJSONObject(index)
                ConversationEntry(
                    entry.optString("query"),
                    entry.optString("answer"),
                    entry.optString("workspace", DEFAULT_WORKSPACE),
                    entry.optLong("timestamp"),
                )
            }.getOrNull()
        }.asReversed()
    }

    @Synchronized
    fun createWorkspace(context: Context, rawName: String): String? {
        val name = rawName.trim().replace(Regex("\\s+"), " ").take(48)
        if (name.length < 2) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = workspaces(context).toMutableList()
        if (names.any { it.equals(name, ignoreCase = true) }) return null
        if (names.size >= MAX_WORKSPACES) return null
        names.add(name)
        prefs.edit()
            .putString(WORKSPACES_KEY, JSONArray(names).toString())
            .putString(ACTIVE_WORKSPACE_KEY, name)
            .apply()
        return name
    }

    fun workspaces(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = runCatching {
            val json = JSONArray(prefs.getString(WORKSPACES_KEY, "[\"$DEFAULT_WORKSPACE\"]"))
            (0 until json.length()).mapNotNull { json.optString(it).takeIf(String::isNotBlank) }
        }.getOrDefault(listOf(DEFAULT_WORKSPACE))
        return if (names.any { it.equals(DEFAULT_WORKSPACE, ignoreCase = true) }) names
        else listOf(DEFAULT_WORKSPACE) + names
    }

    fun activeWorkspace(context: Context): String {
        val selected = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(ACTIVE_WORKSPACE_KEY, DEFAULT_WORKSPACE)
        return workspaces(context).firstOrNull { it.equals(selected, ignoreCase = true) } ?: DEFAULT_WORKSPACE
    }

    fun selectWorkspace(context: Context, name: String): Boolean {
        val matched = workspaces(context).firstOrNull { it.equals(name, ignoreCase = true) } ?: return false
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(ACTIVE_WORKSPACE_KEY, matched).apply()
        return true
    }

    fun formatTimestamp(timestamp: Long): String =
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(timestamp))
}
