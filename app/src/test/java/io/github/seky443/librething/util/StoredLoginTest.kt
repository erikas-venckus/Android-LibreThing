package io.github.seky443.librething.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoredLoginTest {
    private val state = """{"device_id":"abc","credentials":{"username":"u","data":"eHl6"},"last_volume":123,"event_manager":{}}"""

    @Test
    fun `clearing keeps everything but the login`() {
        val cleaned = Json.parseToJsonElement(StoredLogin.withoutCredentials(state)!!) as JsonObject

        assertFalse("credentials" in cleaned)
        assertEquals(setOf("device_id", "last_volume", "event_manager"), cleaned.keys)
        assertFalse(StoredLogin.hasCredentials(cleaned.toString()))
    }

    @Test
    fun `a stored login is recognised`() {
        assertTrue(StoredLogin.hasCredentials(state))
        assertFalse(StoredLogin.hasCredentials("""{"device_id":"abc","credentials":{}}"""))
    }

    @Test
    fun `unreadable state is left to be deleted`() {
        assertNull(StoredLogin.withoutCredentials("not json"))
        assertNull(StoredLogin.withoutCredentials("[1,2]"))
        assertFalse(StoredLogin.hasCredentials("not json"))
    }
}
