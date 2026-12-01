package h.Hchat.hooks.items.autoreply

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AutoReplyHermesModelClientTest {
    @Test
    fun requiresHttpsForGatewayCredentials() {
        try {
            AutoReplyHermesModelClient.normalizedGatewayBase("http://gateway.example/v1")
            fail("HTTP must not carry Gateway credentials")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("HTTPS"))
        }
    }

    @Test
    fun normalizesSecureGatewayPaths() {
        assertEquals(
            "https://gateway.example/base",
            AutoReplyHermesModelClient.normalizedGatewayBase("https://gateway.example/base/chat/completions")
        )
    }

    @Test
    fun hermesPreferencesAreIncludedInConfigBackups() {
        val backupClass = Class.forName("h.Hchat.ui.miuix.HchatConfigBackup")
        val instance = backupClass.getField("INSTANCE").get(null)
        val prefsNames = backupClass.getDeclaredField("prefsNames").apply { isAccessible = true }
            .get(instance) as List<*>
        assertTrue(prefsNames.contains(AutoReplyHermesSettings.PREFS_NAME))
        assertTrue(prefsNames.contains(AutoReplySettings.PREFS_NAME))
    }
}
