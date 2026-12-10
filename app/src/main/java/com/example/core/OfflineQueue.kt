package com.example.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Persistent state tracker for command lifecycle transitions (pending -> dispatched -> applied/failed)
 * and offline queue for retrying status reports when connectivity returns.
 */
object CommandAndOfflineStore {

    private const val PREFS_NAME = "mdmeu_sync_queue"
    private const val KEY_CMD_STATES = "command_states_json"
    private const val KEY_OFFLINE_QUEUE = "offline_queue_json"
    private const val MAX_COMMAND_HISTORY = 120
    private const val MAX_OFFLINE_ITEMS = 80

    private val lock = Any()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Checks if `dispatched` was already sent or the command already reached a terminal state.
     * Ensures `dispatched` is never sent twice for the same command_id.
     */
    fun canDispatchCommand(context: Context, commandId: String): Boolean {
        if (commandId.isBlank()) return false
        synchronized(lock) {
            val map = readCommandStates(prefs(context))
            val current = map.optString(commandId, "pending")
            return current == "pending"
        }
    }

    fun getCommandState(context: Context, commandId: String): String {
        if (commandId.isBlank()) return "pending"
        synchronized(lock) {
            return readCommandStates(prefs(context)).optString(commandId, "pending")
        }
    }

    fun markCommandState(context: Context, commandId: String, status: String) {
        if (commandId.isBlank()) return
        synchronized(lock) {
            val p = prefs(context)
            val obj = readCommandStates(p)
            obj.put(commandId, status)
            // Bound map size
            if (obj.length() > MAX_COMMAND_HISTORY) {
                val keys = obj.keys().asSequence().toList()
                val removeCount = obj.length() - MAX_COMMAND_HISTORY
                keys.take(removeCount).forEach { obj.remove(it) }
            }
            p.edit().putString(KEY_CMD_STATES, obj.toString()).apply()
        }
    }

    fun enqueueOfflineRequest(context: Context, endpointPath: String, body: JSONObject) {
        synchronized(lock) {
            val p = prefs(context)
            val arr = readOfflineQueue(p)
            val item = JSONObject().apply {
                put("id", UUID.randomUUID().toString())
                put("path", endpointPath)
                put("body", body.toString())
                put("attempts", 0)
                put("createdAtMs", System.currentTimeMillis())
            }
            arr.put(item)
            val bounded = JSONArray()
            val start = (arr.length() - MAX_OFFLINE_ITEMS).coerceAtLeast(0)
            for (i in start until arr.length()) {
                bounded.put(arr.getJSONObject(i))
            }
            p.edit().putString(KEY_OFFLINE_QUEUE, bounded.toString()).apply()
        }
    }

    fun peekOfflineQueue(context: Context): List<JSONObject> {
        synchronized(lock) {
            val arr = readOfflineQueue(prefs(context))
            return buildList {
                for (i in 0 until arr.length()) {
                    add(arr.getJSONObject(i))
                }
            }
        }
    }

    fun replaceOfflineQueue(context: Context, remaining: List<JSONObject>) {
        synchronized(lock) {
            val arr = JSONArray()
            remaining.take(MAX_OFFLINE_ITEMS).forEach { arr.put(it) }
            prefs(context).edit().putString(KEY_OFFLINE_QUEUE, arr.toString()).apply()
        }
    }

    fun pendingOfflineCount(context: Context): Int = synchronized(lock) {
        readOfflineQueue(prefs(context)).length()
    }

    private fun readCommandStates(p: SharedPreferences): JSONObject {
        val raw = p.getString(KEY_CMD_STATES, null) ?: return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun readOfflineQueue(p: SharedPreferences): JSONArray {
        val raw = p.getString(KEY_OFFLINE_QUEUE, null) ?: return JSONArray()
        return runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
    }
}
