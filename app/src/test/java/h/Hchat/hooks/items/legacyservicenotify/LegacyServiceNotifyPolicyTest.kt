package h.Hchat.hooks.items.legacyservicenotify

import android.content.ComponentName
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LegacyServiceNotifyPolicyTest {
    @Test
    fun rewritesServiceTimelineEntryToLegacyTemplateChat() {
        val intent = Intent().apply {
            component = ComponentName(
                LegacyServiceNotifyPolicy.WECHAT_PACKAGE,
                LegacyServiceNotifyPolicy.NEW_PAGE
            )
            putExtra("existing", "kept")
        }

        assertTrue(LegacyServiceNotifyPolicy.rewrite(intent))
        assertEquals(LegacyServiceNotifyPolicy.WECHAT_PACKAGE, intent.component?.packageName)
        assertEquals(LegacyServiceNotifyPolicy.CHATTING_UI, intent.component?.className)
        assertEquals(LegacyServiceNotifyPolicy.FAKE_USER, intent.getStringExtra("Chat_User"))
        assertTrue(intent.getBooleanExtra("finish_direct", false))
        assertTrue(intent.getBooleanExtra("key_is_jump_from_brs_box", false))
        assertEquals("kept", intent.getStringExtra("existing"))
    }

    @Test
    fun leavesOtherComponentsUnchanged() {
        val intent = Intent().apply {
            component = ComponentName(
                LegacyServiceNotifyPolicy.WECHAT_PACKAGE,
                "com.tencent.mm.ui.brandservice.BrandServiceNotifyUI"
            )
        }

        assertFalse(LegacyServiceNotifyPolicy.rewrite(intent))
        assertEquals(
            "com.tencent.mm.ui.brandservice.BrandServiceNotifyUI",
            intent.component?.className
        )
    }

    @Test
    fun ignoresImplicitIntentAndDefaultsEnabled() {
        assertFalse(LegacyServiceNotifyPolicy.rewrite(Intent("android.intent.action.VIEW")))
        assertTrue(LegacyServiceNotifySettings.DEFAULT_ENABLE)
    }
}
