package h.Hchat.hooks.items.homesidebar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SidebarStoreTest {
    @Before
    fun clearLayout() {
        val context = RuntimeEnvironment.getApplication()
        SidebarPrefs.init(context)
        SidebarPrefs.preferences(context).edit().clear().apply()
    }

    @Test
    fun defaultLayoutContainsExpectedCards() {
        val cards = SidebarStore.load()
        assertEquals(7, cards.size)
        assertEquals(SidebarStore.TYPE_TEXT, cards.first().type)
        assertTrue(cards.any { it.type == SidebarStore.TYPE_DATETIME })
        assertTrue(cards.any { it.type == SidebarStore.TYPE_WEATHER })
        assertTrue(cards.any { it.type == SidebarStore.TYPE_ACTIONS })
    }

    @Test
    fun saveAndLoadRoundTripsCardSettings() {
        val cards = SidebarStore.defaultLayout()
        val weather = cards.first { it.type == SidebarStore.TYPE_WEATHER }
        weather.city = "上海"
        weather.cityNum = "101020100"
        weather.cityAuto = false

        SidebarStore.save(cards)
        val loaded = SidebarStore.load()
        val restored = loaded.first { it.type == SidebarStore.TYPE_WEATHER }
        assertEquals("上海", restored.city)
        assertEquals("101020100", restored.cityNum)
        assertEquals(false, restored.cityAuto)
    }
}
