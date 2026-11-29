package io.github.anenasa.news

import java.util.UUID

/**
 * Pure Kotlin helper for channel ordering, UID tracking, category tags, and logo URL safety.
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

    fun matchesCategory(channelCategory: String, targetCategory: String): Boolean {
        if (targetCategory.isBlank() || targetCategory == CATEGORY_ALL) return true
        return parseCategoryTags(channelCategory).any { it.equals(targetCategory, ignoreCase = true) }
    }

    fun buildCategoryTabs(categories: Iterable<String>): List<String> {
        val result = ArrayList<String>()
        result.add(CATEGORY_ALL)
        val seen = HashSet<String>()
        seen.add(CATEGORY_ALL.lowercase())

        for (preset in PRESET_CATEGORIES) {
            if (seen.add(preset.lowercase())) {
                result.add(preset)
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
}
