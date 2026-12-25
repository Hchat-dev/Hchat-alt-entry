package h.Hchat.hooks.items.emojilimit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class EmojiCollectionLimitPolicyTest {
    @Test
    fun emojiCollectionLimitTargets() {
        assertFalse(EmojiCollectionLimitFeature.DEFAULT_ENABLED)
        assertEquals(
            "tr.a0",
            EmojiCollectionLimitPolicy.target("com.tencent.mm", "8.0.80", 3220L)?.getterClass
        )
        assertEquals(
            "cs.b0",
            EmojiCollectionLimitPolicy.target("com.tencent.mm", "8.0.81", 3240L)?.getterClass
        )
    }

    @Test
    fun rejectsUnknownOrMismatchedHosts() {
        assertNull(EmojiCollectionLimitPolicy.target("com.tencent.mm", "8.0.81", 3220L))
        assertNull(EmojiCollectionLimitPolicy.target("com.tencent.mm", "8.0.80", 3240L))
        assertNull(EmojiCollectionLimitPolicy.target("com.tencent.mm", "8.0.82", 3260L))
        assertNull(EmojiCollectionLimitPolicy.target("com.other", "8.0.81", 3240L))
    }
}
