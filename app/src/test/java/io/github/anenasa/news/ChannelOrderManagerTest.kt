package io.github.anenasa.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelOrderManagerTest {

    private fun makeChannel(
        name: String,
        isFromConfig: Boolean = true,
        logo: String = "",
        category: String = "",
        uid: String = ""
    ): Channel {
        return Channel(
            defaultUrl = if (isFromConfig) "https://example.com/$name" else "",
            defaultName = if (isFromConfig) name else "",
            defaultFormat = "bv*+ba/b",
            defaultVolume = 1.0f,
            defaultHeader = "",
            ydlOptions = emptyMap(),
            isWebView = false,
            defaultLogo = if (isFromConfig) logo else "",
            defaultCategory = if (isFromConfig) category else "",
            isFromConfig = isFromConfig,
            uid = uid
        ).apply {
            if (!isFromConfig) {
                this.name = name
                this.url = "https://example.com/$name"
                this.logo = logo
                this.category = category
            }
        }
    }

    @Test
    fun `reorderByIndices updates channel order and tracks current playing index`() {
        val list = mutableListOf(
            makeChannel("CH0"),
            makeChannel("CH1"),
            makeChannel("CH2"),
            makeChannel("CH3")
        )
        // Currently watching CH2 (index 2); drag CH2 to front (position 0)
        val newCurrent = ChannelOrderManager.reorderByIndices(list, listOf(2, 0, 1, 3), 2)
        assertEquals(0, newCurrent)
        assertEquals(listOf("CH2", "CH0", "CH1", "CH3"), list.map { it.name })
    }

    @Test
    fun `reorderByIndices rejects duplicate or out-of-range indices`() {
        val list = mutableListOf(makeChannel("CH0"), makeChannel("CH1"))
        assertNull(ChannelOrderManager.reorderByIndices(list, listOf(0, 0), 0))
        assertNull(ChannelOrderManager.reorderByIndices(list, listOf(0, 2), 0))
        assertNull(ChannelOrderManager.reorderByIndices(list, listOf(0), 0))
        assertEquals(listOf("CH0", "CH1"), list.map { it.name })
    }

    @Test
    fun `applyOrder restores saved UID order and appends new channels`() {
        val c0 = makeChannel("公視", isFromConfig = true)
        val c1 = makeChannel("華視", isFromConfig = true)
        val c2 = makeChannel("自訂音樂", isFromConfig = false, uid = "new:music-1")
        val c3 = makeChannel("新加入台", isFromConfig = true)

        val ordered = ChannelOrderManager.applyOrder(
            listOf(c0, c1, c2, c3),
            listOf("new:music-1", "cfg:華視", "cfg:公視")
        )
        assertEquals(listOf("自訂音樂", "華視", "公視", "新加入台"), ordered.map { it.name })
    }

    @Test
    fun `parseCategoryTags and matchesCategory support multi-tags and All`() {
        val tags = ChannelOrderManager.parseCategoryTags("新聞台、財經台, 自訂喜愛")
        assertEquals(listOf("新聞台", "財經台", "自訂喜愛"), tags)

        assertTrue(ChannelOrderManager.matchesCategory("新聞台,自訂喜愛", ChannelOrderManager.CATEGORY_ALL))
        assertTrue(ChannelOrderManager.matchesCategory("新聞台,自訂喜愛", "新聞台"))
        assertTrue(ChannelOrderManager.matchesCategory("新聞台,自訂喜愛", "自訂喜愛"))
        assertFalse(ChannelOrderManager.matchesCategory("新聞台,自訂喜愛", "財經台"))
    }

    @Test
    fun `buildCategoryTabs includes presets plus discovered custom categories`() {
        val tabs = ChannelOrderManager.buildCategoryTabs(listOf("新聞台", "體育台,自訂喜愛"))
        assertEquals("全部", tabs.first())
        assertTrue(tabs.contains("新聞台"))
        assertTrue(tabs.contains("即時路況/景點 LiveCam"))
        assertTrue(tabs.contains("體育台"))
    }

    @Test
    fun `isSafeLogoSource allows http https local res and blocks javascript XSS`() {
        assertTrue(ChannelOrderManager.isSafeLogoSource(""))
        assertTrue(ChannelOrderManager.isSafeLogoSource("https://example.com/logo.png"))
        assertTrue(ChannelOrderManager.isSafeLogoSource("http://192.168.1.10/logo.png"))
        assertTrue(ChannelOrderManager.isSafeLogoSource("res:news"))
        assertTrue(ChannelOrderManager.isSafeLogoSource("local:finance"))
        assertTrue(ChannelOrderManager.isSafeLogoSource("file:///sdcard/logo.png"))

        assertFalse(ChannelOrderManager.isSafeLogoSource("javascript:alert(1)"))
        assertFalse(ChannelOrderManager.isSafeLogoSource("data:text/html,<script>alert(1)</script>"))
    }

    @Test
    fun `toggleFavoriteTag adds and removes 自訂喜愛 without losing other tags`() {
        val ch = makeChannel("公視", category = "新聞台")
        assertFalse(ch.hasFavoriteTag())
        assertTrue(ch.toggleFavoriteTag())
        assertTrue(ch.hasFavoriteTag())
        assertEquals(listOf("新聞台", "自訂喜愛"), ch.getCategoryTags())

        assertFalse(ch.toggleFavoriteTag())
        assertFalse(ch.hasFavoriteTag())
        assertEquals(listOf("新聞台"), ch.getCategoryTags())
    }

    @Test
    fun `inferCategory classifies news finance livecam and general channels`() {
        assertEquals("新聞台", ChannelOrderManager.inferCategory("公視新聞台"))
        assertEquals("財經台", ChannelOrderManager.inferCategory("非凡財經台"))
        assertEquals("即時路況/景點 LiveCam", ChannelOrderManager.inferCategory("桃園機場即時影像"))
        assertEquals("綜合台", ChannelOrderManager.inferCategory("流行音樂頻道"))
    }

    @Test
    fun `moveChannelToRank shifts surrounding channels and tracks current playing index`() {
        val list = mutableListOf(
            makeChannel("CH0"),
            makeChannel("CH1"),
            makeChannel("CH2"),
            makeChannel("CH3")
        )
        val newCurrent = ChannelOrderManager.moveChannelToRank(list, fromIndex = 3, toIndex = 1, currentChannelIndex = 2)
        assertEquals(3, newCurrent)
        assertEquals(listOf("CH0", "CH3", "CH1", "CH2"), list.map { it.name })
    }

    @Test
    fun `renameCategoryInTags and removeCategoryFromTags preserve remaining tags`() {
        assertEquals(
            "運動台,自訂喜愛",
            ChannelOrderManager.renameCategoryInTags("體育台,自訂喜愛", "體育台", "運動台")
        )
        assertEquals(
            "新聞台",
            ChannelOrderManager.removeCategoryFromTags("新聞台,體育台", "體育台")
        )
    }

    @Test
    fun `buildCategoryTabs preserves empty custom categories`() {
        val tabs = ChannelOrderManager.buildCategoryTabs(emptyList(), listOf("音樂台", "體育台"))
        assertTrue(tabs.contains("音樂台"))
        assertTrue(tabs.contains("體育台"))
    }
}
