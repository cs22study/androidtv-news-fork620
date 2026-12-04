package io.github.anenasa.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineFeedManagerTest {

    private val sampleGistId = "a1b2c3d4e5f678901234567890abcdef"

    private fun makeChannel(
        name: String,
        url: String,
        logo: String = "",
        category: String = "",
        isFromConfig: Boolean = true
    ): Channel {
        return Channel(
            defaultUrl = if (isFromConfig) url else "",
            defaultName = if (isFromConfig) name else "",
            defaultFormat = "bv*+ba/b",
            defaultVolume = 1.0f,
            defaultHeader = "",
            ydlOptions = emptyMap(),
            isWebView = false,
            defaultLogo = if (isFromConfig) logo else "",
            defaultCategory = if (isFromConfig) category else "",
            isFromConfig = isFromConfig
        ).apply {
            if (!isFromConfig) {
                this.name = name
                this.url = url
                this.logo = logo
                this.category = category
            }
        }
    }

    @Test
    fun `isSafeFeedUrl accepts http https gist id and rejects dangerous schemes`() {
        assertTrue(OnlineFeedManager.isSafeFeedUrl("https://gist.github.com/user/$sampleGistId"))
        assertTrue(OnlineFeedManager.isSafeFeedUrl("http://example.com/feed.json"))
        assertTrue(OnlineFeedManager.isSafeFeedUrl("gist:$sampleGistId"))

        assertFalse(OnlineFeedManager.isSafeFeedUrl(""))
        assertFalse(OnlineFeedManager.isSafeFeedUrl("javascript:alert(1)"))
        assertFalse(OnlineFeedManager.isSafeFeedUrl("file:///etc/passwd"))
        assertFalse(OnlineFeedManager.isSafeFeedUrl("gist:too-short"))
    }

    @Test
    fun `extractGistIdFromUrl extracts id from web gist raw gist prefix and raw id`() {
        assertEquals(
            sampleGistId,
            OnlineFeedManager.extractGistIdFromUrl("https://gist.github.com/cs22study/$sampleGistId")
        )
        assertEquals(
            sampleGistId,
            OnlineFeedManager.extractGistIdFromUrl("https://gist.githubusercontent.com/cs22study/$sampleGistId/raw/youtube_favorites.json")
        )
        assertEquals(sampleGistId, OnlineFeedManager.extractGistIdFromUrl("gist:$sampleGistId"))
        assertEquals(sampleGistId, OnlineFeedManager.extractGistIdFromUrl(sampleGistId))
        assertNull(OnlineFeedManager.extractGistIdFromUrl("https://github.com/cs22study/androidtv-news-fork620"))
    }

    @Test
    fun `extractCanonicalMediaKey normalizes youtube url variants to identical key`() {
        val watch = OnlineFeedManager.extractCanonicalMediaKey("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s")
        val shortUrl = OnlineFeedManager.extractCanonicalMediaKey("https://youtu.be/dQw4w9WgXcQ?si=xyz")
        val shorts = OnlineFeedManager.extractCanonicalMediaKey("https://www.youtube.com/shorts/dQw4w9WgXcQ")
        val live = OnlineFeedManager.extractCanonicalMediaKey("https://www.youtube.com/live/dQw4w9WgXcQ?feature=share")

        assertEquals("yt:dQw4w9WgXcQ", watch)
        assertEquals(watch, shortUrl)
        assertEquals(watch, shorts)
        assertEquals(watch, live)
    }

    @Test
    fun `parseFeedContent parses JSON channelList filters deleted and rejects unsafe urls`() {
        val json = """
            {
              "feedName": "Test Gist",
              "channelList": [
                {
                  "name": "AI Agent 教學",
                  "url": "https://www.youtube.com/watch?v=abc12345",
                  "category": "AI應用,學習",
                  "logo": "https://i.ytimg.com/vi/abc12345/hqdefault.jpg",
                  "isDeleted": false
                },
                {
                  "name": "已軟刪除影片",
                  "url": "https://www.youtube.com/watch?v=del99999",
                  "isDeleted": true
                },
                {
                  "name": "XSS 惡意項目",
                  "url": "javascript:alert(1)",
                  "logo": "javascript:alert(2)"
                },
                {
                  "name": "安全頻道但壞 Logo",
                  "url": "https://www.youtube.com/watch?v=safe7777",
                  "logo": "javascript:alert(3)",
                  "category": "生活"
                }
              ]
            }
        """.trimIndent()

        val parsed = OnlineFeedManager.parseFeedContent(json)
        assertEquals(2, parsed.size)
        assertEquals("AI Agent 教學", parsed[0].name)
        assertEquals("AI應用,學習", parsed[0].category)
        assertEquals("https://i.ytimg.com/vi/abc12345/hqdefault.jpg", parsed[0].logo)

        assertEquals("安全頻道但壞 Logo", parsed[1].name)
        assertEquals("", parsed[1].logo)
    }

    @Test
    fun `parseFeedContent parses CSV with header and quoted commas`() {
        val csv = """
            # comment line
            name,url,category,logo
            "短劇精選, 第一集",https://www.youtube.com/watch?v=drama001,"短劇,自訂喜愛",https://example.com/drama.png
            早安新聞,https://www.youtube.com/watch?v=news0002,新聞台,
        """.trimIndent()

        val parsed = OnlineFeedManager.parseFeedContent(csv)
        assertEquals(2, parsed.size)
        assertEquals("短劇精選, 第一集", parsed[0].name)
        assertEquals("短劇,自訂喜愛", parsed[0].category)
        assertEquals("https://example.com/drama.png", parsed[0].logo)
        assertEquals("早安新聞", parsed[1].name)
    }

    @Test
    fun `mergeOnlineChannels appends new channels preserves top order deduplicates variants and registers categories`() {
        val existing = mutableListOf(
            makeChannel("第0台置頂", "https://www.youtube.com/watch?v=top00001", category = "新聞台"),
            makeChannel("第1台置頂", "https://www.youtube.com/watch?v=exist111", logo = "", category = "")
        )
        val customCategories = mutableListOf<String>()
        val incoming = listOf(
            // Duplicate via youtu.be variant: should fill missing logo & category, NOT duplicate
            ChannelData(
                name = "第1台置頂 (Gist版)",
                url = "https://youtu.be/exist111?t=12",
                logo = "https://i.ytimg.com/vi/exist111/hqdefault.jpg",
                category = "學習"
            ),
            // Completely new channel with brand-new category
            ChannelData(
                name = "LLM 實戰課程",
                url = "https://www.youtube.com/watch?v=newai222",
                logo = "https://i.ytimg.com/vi/newai222/hqdefault.jpg",
                category = "AI應用,Python實作,自訂喜愛"
            )
        )

        val result = OnlineFeedManager.mergeOnlineChannels(
            existing = existing,
            incoming = incoming,
            customCategories = customCategories,
            defaultFormat = "bv*+ba/b",
            defaultVolume = 1.0f
        )

        assertEquals(1, result.addedCount)
        assertEquals(1, result.updatedMetaCount)
        assertEquals(0, result.skippedCount)
        assertEquals(3, existing.size)

        // Top 0-1 positions must remain untouched!
        assertEquals("第0台置頂", existing[0].name)
        assertEquals("第1台置頂", existing[1].name)
        assertEquals("https://i.ytimg.com/vi/exist111/hqdefault.jpg", existing[1].logo)
        assertEquals("學習", existing[1].category)

        // New channel appended at tail with UID and online source assigned
        assertEquals("LLM 實戰課程", existing[2].name)
        assertFalse(existing[2].isFromConfig)
        assertEquals("online", existing[2].source)
        assertTrue(existing[2].uid.isNotBlank())

        // Brand-new non-preset categories registered cleanly, while preset category is not duplicated
        assertTrue(customCategories.contains("學習"))
        assertTrue(customCategories.contains("AI應用"))
        assertTrue(customCategories.contains("Python實作"))
        assertFalse(customCategories.contains("自訂喜愛"))
    }

    @Test
    fun `findDuplicateMap and applyCleanup hide duplicate youtube variants and watched channels safely`() {
        val ch0 = makeChannel("主影片", "https://www.youtube.com/watch?v=dupVid01")
        val ch1 = makeChannel("重複短網址", "https://youtu.be/dupVid01?t=25")
        val ch2 = makeChannel("已看完短劇", "https://www.youtube.com/watch?v=vodDone2").apply { isWatched = true }
        val ch3 = makeChannel("尚未看過", "https://www.youtube.com/watch?v=unseen03")
        val list = mutableListOf(ch0, ch1, ch2, ch3)

        val dupMap = OnlineFeedManager.findDuplicateMap(list)
        assertEquals(1, dupMap.size)
        assertEquals(0, dupMap[1])

        val dupCleanup = OnlineFeedManager.applyCleanup(list, "hide_duplicates")
        assertEquals(1, dupCleanup.affectedCount)
        assertFalse(ch0.isHidden)
        assertTrue(ch1.isHidden)
        assertEquals(0, dupCleanup.duplicateCount)

        val watchedCleanup = OnlineFeedManager.applyCleanup(list, "hide_watched")
        assertEquals(1, watchedCleanup.affectedCount)
        assertTrue(ch2.isHidden)
        assertFalse(ch3.isHidden)
        assertEquals(2, watchedCleanup.hiddenCount)

        val restore = OnlineFeedManager.applyCleanup(list, "show_indices", listOf(2))
        assertEquals(1, restore.affectedCount)
        assertFalse(ch2.isHidden)
    }
}
