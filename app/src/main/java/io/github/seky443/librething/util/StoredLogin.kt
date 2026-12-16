package io.github.seky443.librething.util

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * The Spotify login the engine keeps after signing in, in `state.json` next to its config (and in
 * `credentials.json` on installs older than that layout). While it is there the engine uses it
 * instead of the chosen sign-in method, so removing it is how an expired login gets replaced.
 */
object StoredLogin {
    fun exists(context: Context): Boolean {
        val dir = GoLibrespotPaths.configDir(context)
        val state = File(dir, STATE_FILE).takeIf { it.isFile }?.readText()
        return (state != null && hasCredentials(state)) || File(dir, LEGACY_FILE).isFile
    }

    /** Removes the stored login, keeping the rest of the engine's state (device id, volume).
     * Call only while the engine isn't running: it would write its copy back. False if a file
     * couldn't be read or written. */
    fun clear(context: Context): Boolean {
        val dir = GoLibrespotPaths.configDir(context)
        val legacy = File(dir, LEGACY_FILE)
        if (legacy.exists() && !legacy.delete()) return false
        val state = File(dir, STATE_FILE)
        if (!state.isFile) return true
        val cleaned = withoutCredentials(state.readText()) ?: return state.delete()
        val tmp = File(dir, "$STATE_FILE.tmp")
        tmp.writeText(cleaned)
        return tmp.renameTo(state)
    }

    /** [stateJson] without its credentials; null when it isn't a JSON object. */
    internal fun withoutCredentials(stateJson: String): String? {
        val obj = parse(stateJson) ?: return null
        return JsonObject(obj - CREDENTIALS_KEY).toString()
    }

    internal fun hasCredentials(stateJson: String): Boolean =
        (parse(stateJson)?.get(CREDENTIALS_KEY) as? JsonObject)?.isNotEmpty() == true

    private fun parse(text: String): JsonObject? =
        runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

    private const val STATE_FILE = "state.json"
    private const val LEGACY_FILE = "credentials.json"
    private const val CREDENTIALS_KEY = "credentials"
}
