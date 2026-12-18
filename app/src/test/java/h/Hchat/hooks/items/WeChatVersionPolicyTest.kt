package h.Hchat.hooks.items

import h.Hchat.hooks.items.articleads.ArticleAdsHostPolicy
import h.Hchat.hooks.items.emojilimit.EmojiCollectionLimitPolicy
import h.Hchat.hooks.items.subscribe.SubscribeAdsHostPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeChatVersionPolicyTest {
    @Test
    fun emojiCollectionLimitTargets() {
        assertEquals(
            "tr.a0",
            EmojiCollectionLimitPolicy.target("com.tencent.mm", "8.0.80", 3220L)?.getterClass
        )
        assertEquals(
            "cs.b0",
            EmojiCollectionLimitPolicy.target("com.tencent.mm", "8.0.81", 3240L)?.getterClass
        )
        assertNull(EmojiCollectionLimitPolicy.target("com.tencent.mm", "8.0.81", 3220L))
        assertNull(EmojiCollectionLimitPolicy.target("com.other", "8.0.81", 3240L))
    }

    @Test
    fun articleAdsControllerTargets() {
        assertEquals(
            "com.tencent.mm.plugin.webview.core.f3",
            ArticleAdsHostPolicy.target("com.tencent.mm", "8.0.80", 3220)?.controllerClass
        )
        assertEquals(
            "y85.f3",
            ArticleAdsHostPolicy.target("com.tencent.mm", "8.0.81", 3240)?.controllerClass
        )
        assertNull(ArticleAdsHostPolicy.target("com.tencent.mm", "8.0.81", 3220))
    }

    @Test
    fun subscribeAdsHostProfiles() {
        val profile80 = SubscribeAdsHostPolicy.profile("8.0.80", 3220L)
        val profile81 = SubscribeAdsHostPolicy.profile("8.0.81", 3240L)

        assertEquals("com.tencent.wechat.mm.biz.m1", profile80?.jniClass)
        assertEquals("px.b", profile80?.cardListClass)
        assertEquals("Fj", profile80?.cardListMethod)
        assertEquals("wx.p0", profile80?.adCardServiceClass)
        assertEquals("wx.i1", profile80?.adCardEventClass)
        assertEquals("H1", profile80?.eventMethodName)
        assertEquals("Qj", profile80?.serviceConfigMethod)
        assertEquals("Oj", profile80?.baseMasterSwitchMethod)
        assertEquals("Ej", profile80?.baseStaticFrameDispatchMethod)

        assertEquals("com.tencent.wechat.mm.biz.n1", profile81?.jniClass)
        assertEquals("dy.e", profile81?.cardListClass)
        assertEquals("Sj", profile81?.cardListMethod)
        assertEquals("ky.p0", profile81?.adCardServiceClass)
        assertEquals("ky.w1", profile81?.adCardBaseClass)
        assertEquals("ky.i1", profile81?.adCardEventClass)
        assertEquals("bw0.i", profile81?.eventGateFallbackClass)
        assertEquals("G1", profile81?.eventMethodName)
        assertEquals("la", profile81?.instanceSendMethod)
        assertEquals("jk", profile81?.serviceConfigMethod)
        assertEquals("kk", profile81?.serviceFrameMethod)
        assertEquals("qk", profile81?.serviceAdInfoMethod)
        assertEquals("sk", profile81?.serviceOftenReadMethod)
        assertEquals("hk", profile81?.baseMasterSwitchMethod)
        assertEquals("Rj", profile81?.baseStaticFrameDispatchMethod)

        assertNull(SubscribeAdsHostPolicy.profile("8.0.81", 3220L))
        assertNull(SubscribeAdsHostPolicy.profile("8.0.80", 3240L))
    }
}
