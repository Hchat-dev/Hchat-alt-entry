package h.Hchat.hooks.items.secretfriend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SecretFriendPolicyTest {
    @Test
    fun injectsConditionBeforeOrderClause() {
        val sql = "SELECT username FROM rconversation WHERE status=0 ORDER BY conversationTime DESC"
        assertEquals(
            "SELECT username FROM rconversation WHERE status=0 AND rconversation.username NOT IN ('wxid_a') ORDER BY conversationTime DESC",
            SecretFriendSqlPolicy.injectCondition(sql, "rconversation.username NOT IN ('wxid_a')")
        )
    }

    @Test
    fun refusesToAppendToBareOrTail() {
        assertNull(
            SecretFriendSqlPolicy.injectCondition(
                "SELECT username FROM rcontact WHERE type=1 OR username = 'weixin'",
                "rcontact.username NOT IN ('wxid_a')"
            )
        )
    }

    @Test
    fun secretFriendSurfacesKeepExpectedDefaults() {
        assertEquals(11, SecretFriendState.Surface.all.size)
        assertTrue(SecretFriendState.Surface.defaultOf(SecretFriendState.Surface.CALL))
        assertTrue(SecretFriendState.Surface.defaultOf(SecretFriendState.Surface.CONVERSATIONS))
        assertFalse(SecretFriendState.Surface.defaultOf(SecretFriendState.Surface.BLOCK_CHAT))
        assertFalse(SecretFriendState.Surface.defaultOf(SecretFriendState.Surface.BLOCK_PROFILE))
    }
}
