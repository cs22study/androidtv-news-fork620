package io.github.anenasa.news

import java.util.UUID

/**
 * Pure Kotlin helper for channel ordering, UID tracking, category tags, smart categorization, and logo URL safety.
 */
object ChannelOrderManager {
    const val CATEGORY_ALL = "全部"
    const val CATEGORY_NEWS = "新聞台"
    const val CATEGORY_FINANCE = "財經台"
    const val CATEGORY_GENERAL = "綜合台"
    const val CATEGORY_LIVECAM = "即時路況/景點 LiveCam"
    const val CATEGORY_FAVORITE = "自訂喜愛"

    val PRESET_CATEGORIES = listOf(
        CATEGORY_NEWS,
        CATEGORY_FINANCE,
        CATEGORY_GENERAL,
        CATEGORY_LIVECAM,
        CATEGORY_FAVORITE
    )

    val PRESET_LOGO_KEYS = listOf(
        "res:default" to "📺 預設電視",
        "res:news" to "📰 新聞台標",
        "res:finance" to "💹 財經台標",
        "res:general" to "🎬 綜合台標",
        "res:livecam" to "📷 LiveCam",
        "res:favorite" to "⭐ 喜愛台標"
    )

    fun parseCategoryTags(category: String): List<String> {
        if (category.isBlank()) return emptyList()
        return category.split(',', '、', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    /**
     * Infers a sensible default category from channel name/url when no explicit category is set.
     */
    fun inferCategory(name: String, url: String = ""): String {
        val text = "$name $url".lowercase()
        return when {
            text.contains("財經") || text.contains("非凡") || text.contains("工商") ||
                text.contains("商業") || text.contains("finance") || text.contains("money") -> CATEGORY_FINANCE

            text.contains("livecam") || text.contains("live cam") || text.contains("路況") ||
                text.contains("即時影像") || text.contains("機場") || text.contains("車站") ||
                text.contains("風景") || text.contains("景點") || text.contains("合歡山") ||
                text.contains("阿里山") || text.contains("日月潭") || text.contains("多良") ||
                text.contains("武嶺") || text.contains("監視") -> CATEGORY_LIVECAM

            text.contains("新聞") || text.contains("news") || text.contains("公視") ||
                text.contains("華視") || text.contains("台視") || text.contains("中視") ||
                text.contains("民視") || text.contains("tvbs") || text.contains("三立") ||
                text.contains("東森") || text.contains("年代") || text.contains("壹電視") ||
                text.contains("中天") || text.contains("鏡新聞") || text.contains("寰宇") ||
                text.contains("ftv") || text.contains("pts") || text.contains("cts") -> CATEGORY_NEWS

            else -> CATEGORY_GENERAL
        }
    }

    fun matchesCategory(channelCategory: String, targetCategory: String): Boolean {
        if (targetCategory.isBlank() || targetCategory == CATEGORY_ALL) return true
        return parseCategoryTags(channelCategory).any { it.equals(targetCategory, ignoreCase = true) }
    }

    fun buildCategoryTabs(
        categories: Iterable<String>,
        customCategories: Iterable<String> = emptyList()
    ): List<String> {
        val result = ArrayList<String>()
        result.add(CATEGORY_ALL)
        val seen = HashSet<String>()
        seen.add(CATEGORY_ALL.lowercase())

        for (preset in PRESET_CATEGORIES) {
            if (seen.add(preset.lowercase())) {
                result.add(preset)
            }
        }
        for (custom in customCategories) {
            val trimmed = custom.trim()
            if (trimmed.isNotEmpty() && seen.add(trimmed.lowercase())) {
                result.add(trimmed)
            }
        }
        for (raw in categories) {
            for (tag in parseCategoryTags(raw)) {
                if (seen.add(tag.lowercase())) {
                    result.add(tag)
                }
            }
        }
        return result
    }

    fun renameCategoryInTags(rawCategory: String, oldName: String, newName: String): String {
        val tags = parseCategoryTags(rawCategory)
        if (tags.isEmpty()) return ""
        val updated = tags.map { tag ->
            if (tag.equals(oldName, ignoreCase = true)) newName.trim() else tag
        }.filter { it.isNotEmpty() }.distinct()
        return updated.joinToString(",")
    }

    fun removeCategoryFromTags(rawCategory: String, targetName: String): String {
        val tags = parseCategoryTags(rawCategory)
        if (tags.isEmpty()) return ""
        return tags.filterNot { it.equals(targetName, ignoreCase = true) }.joinToString(",")
    }

    fun isSafeLogoSource(logo: String): Boolean {
        val trimmed = logo.trim()
        if (trimmed.isEmpty()) return true
        val lower = trimmed.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("file://") ||
            lower.startsWith("/") ||
            lower.startsWith("res:") ||
            lower.startsWith("local:") ||
            lower.startsWith("@drawable/")
    }

    /**
     * Ensures every channel in the list has a stable, unique non-empty UID.
     */
    fun assignUids(channels: List<Channel>) {
        val used = HashSet<String>()
        for (ch in channels) {
            val base = if (ch.isFromConfig) {
                "cfg:${ch.defaultName}"
            } else {
                ch.uid.takeIf { it.isNotBlank() } ?: "new:${UUID.randomUUID()}"
            }
            var candidate = base
            var suffix = 2
            while (!used.add(candidate)) {
                candidate = "$base#$suffix"
                suffix++
            }
            ch.uid = candidate
        }
    }

    /**
     * Reorders [channels] according to [savedOrder] (list of UIDs).
     * Any channels not present in [savedOrder] are appended in their original order.
     */
    fun applyOrder(channels: List<Channel>, savedOrder: List<String>): ArrayList<Channel> {
        if (savedOrder.isEmpty()) return ArrayList(channels)
        assignUids(channels)
        val byUid = LinkedHashMap<String, Channel>(channels.size)
        for (ch in channels) {
            byUid[ch.uid] = ch
        }
        val ordered = ArrayList<Channel>(channels.size)
        for (uid in savedOrder) {
            val found = byUid.remove(uid)
            if (found != null) {
                ordered.add(found)
            }
        }
        ordered.addAll(byUid.values)
        return ordered
    }

    /**
     * Reorders [channels] in-place using [newOrderIndices] (a permutation of 0 until channels.size).
     * Returns the updated index for [currentChannelIndex], or null if [newOrderIndices] is invalid.
     */
    fun reorderByIndices(
        channels: MutableList<Channel>,
        newOrderIndices: List<Int>,
        currentChannelIndex: Int
    ): Int? {
        val size = channels.size
        if (size == 0) return if (newOrderIndices.isEmpty()) 0 else null
        if (newOrderIndices.size != size) return null

        val seen = BooleanArray(size)
        for (idx in newOrderIndices) {
            if (idx !in 0 until size || seen[idx]) return null
            seen[idx] = true
        }

        val snapshot = ArrayList(channels)
        val currentChannel = if (currentChannelIndex in 0 until size) snapshot[currentChannelIndex] else null
        channels.clear()
        for (idx in newOrderIndices) {
            channels.add(snapshot[idx])
        }
        return if (currentChannel != null) {
            channels.indexOf(currentChannel).coerceAtLeast(0)
        } else {
            0
        }
    }

    /**
     * Moves one channel from [fromIndex] to [toIndex], shifting intervening channels automatically.
     * Returns the updated index for [currentChannelIndex], or null if indices are out of bounds.
     */
    fun moveChannelToRank(
        channels: MutableList<Channel>,
        fromIndex: Int,
        toIndex: Int,
        currentChannelIndex: Int
    ): Int? {
        val size = channels.size
        if (fromIndex !in 0 until size || toIndex !in 0 until size) return null
        if (fromIndex == toIndex) return currentChannelIndex.coerceIn(0, (size - 1).coerceAtLeast(0))

        val currentChannel = if (currentChannelIndex in 0 until size) channels[currentChannelIndex] else null
        val moved = channels.removeAt(fromIndex)
        channels.add(toIndex, moved)
        return if (currentChannel != null) {
            channels.indexOf(currentChannel).coerceAtLeast(0)
        } else {
            0
        }
    }
}
