package h.Hchat.ui.miuix

import h.Hchat.hooks.core.FeatureRegistry
import h.Hchat.hooks.items.articleads.ArticleAdsHostPolicy
import h.Hchat.hooks.items.articleads.RemoveArticleAdsFeature
import h.Hchat.hooks.items.subscribe.RemoveSubscribeAdsFeature
import h.Hchat.ui.FeatureSettingsProvider
import h.Hchat.ui.SimpleFeatureSettingsProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AdFeatureSettingsTest {
    @Test
    fun adFeaturesAreRegisteredOptInAndTheirPreferencesAreBackedUp() {
        assertFalse(RemoveSubscribeAdsFeature.DEFAULT_ENABLE)
        assertFalse(RemoveArticleAdsFeature.DEFAULT_ENABLE)
        assertEquals(listOf("8.0.80", "8.0.81"), RemoveSubscribeAdsFeature.SUPPORTED_WECHAT_VERSIONS)
        assertEquals(listOf("8.0.80", "8.0.81"), ArticleAdsHostPolicy.SUPPORTED_VERSIONS)
        val ids = FeatureRegistry.createDefaultManager().features().map { it.featureId() }.toSet()
        assertTrue(ids.contains(RemoveSubscribeAdsFeature.ID))
        assertTrue(ids.contains(RemoveArticleAdsFeature.ID))
        val adProviders = listOf(
            object : SimpleFeatureSettingsProvider(RemoveSubscribeAdsFeature.ID, "", "", FeatureSettingsProvider.CATEGORY_PRACTICAL) {},
            object : SimpleFeatureSettingsProvider(RemoveArticleAdsFeature.ID, "", "", FeatureSettingsProvider.CATEGORY_PRACTICAL) {}
        )
        val chatGroup = practicalFeatureGroups(adProviders, emptyList()).single { it.title == "聊天" }
        assertTrue(chatGroup.providers.any { it.featureId() == RemoveSubscribeAdsFeature.ID })
        assertTrue(chatGroup.providers.any { it.featureId() == RemoveArticleAdsFeature.ID })
        val backup = HchatConfigBackup
        val names = backup.javaClass.getDeclaredField("prefsNames").apply { isAccessible = true }
            .get(backup) as List<*>
        assertTrue(names.contains("Hchat_feature_${RemoveSubscribeAdsFeature.ID}"))
        assertTrue(names.contains("Hchat_feature_${RemoveArticleAdsFeature.ID}"))
    }
}
