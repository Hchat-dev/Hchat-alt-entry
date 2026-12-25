package h.Hchat.hooks.items.legacychatinput

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyChatInputPolicyTest {
    @Test
    fun restoreSwitchDefaultsOff() {
        assertFalse(LegacyChatInputSettings.DEFAULT_ENABLE)
        for (versionCode in listOf(3220, 3240)) {
            assertFalse(
                LegacyChatInputPolicy.shouldForceLegacy(
                    enabled = LegacyChatInputSettings.DEFAULT_ENABLE,
                    versionCode = versionCode,
                    configClassName = LegacyChatInputPolicy.INPUT_BAR_CONFIG_CLASS_NAME
                )
            )
        }
    }

    @Test
    fun onlyEnabledTargetVersionAndInputBarConfigAreOverridden() {
        for (versionCode in listOf(3220, 3240)) {
            assertTrue(
                LegacyChatInputPolicy.shouldForceLegacy(
                    enabled = true,
                    versionCode = versionCode,
                    configClassName = LegacyChatInputPolicy.INPUT_BAR_CONFIG_CLASS_NAME
                )
            )
        }
        assertFalse(
            LegacyChatInputPolicy.shouldForceLegacy(
                enabled = false,
                versionCode = 3220,
                configClassName = LegacyChatInputPolicy.INPUT_BAR_CONFIG_CLASS_NAME
            )
        )
        assertFalse(
            LegacyChatInputPolicy.shouldForceLegacy(
                enabled = true,
                versionCode = 3200,
                configClassName = LegacyChatInputPolicy.INPUT_BAR_CONFIG_CLASS_NAME
            )
        )
        assertFalse(
            LegacyChatInputPolicy.shouldForceLegacy(
                enabled = true,
                versionCode = 3260,
                configClassName = LegacyChatInputPolicy.INPUT_BAR_CONFIG_CLASS_NAME
            )
        )
        assertFalse(
            LegacyChatInputPolicy.shouldForceLegacy(
                enabled = true,
                versionCode = 3240,
                configClassName = "com.tencent.mm.repairer.config.chatting.RepairerConfigUseNewVoice2TxtComponent"
            )
        )
    }

    @Test
    fun hostProfilesMatchKnownObfuscation() {
        assertEquals("tc2.e", LegacyChatInputPolicy.host(3220)?.configManagerClass)
        assertEquals("ee5.e", LegacyChatInputPolicy.host(3220)?.configBaseClass)
        assertEquals("pf2.e", LegacyChatInputPolicy.host(3240)?.configManagerClass)
        assertEquals("aj5.e", LegacyChatInputPolicy.host(3240)?.configBaseClass)
    }
}
