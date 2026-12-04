package io.github.anenasa.news

import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI

/**
 * 線上收藏清單同步管理器：支援 GitHub Secret Gist (免 CDN 快取延遲)、JSON (ChannelConfig) 與 CSV 清單，
 * 並以安全增量合併策略匯入新頻道與新分類，絕不破壞本機既有的前 5 台排序。
 */
object OnlineFeedManager {
    data class MergeResult(
        val addedCount: Int,
        val updatedMetaCount: Int,
        val skippedCount: Int,
        val newCategoriesAdded: List<String>
    )

    data class CleanupResult(
        val affectedCount: Int,
        val duplicateCount: Int,
        val watchedCount: Int,
        val hiddenCount: Int
    )

    private val GIST_ID_REGEX = Regex("^[a-fA-F0-9]{20,40}$")
    private val YT_ID_REGEX = Regex("^[A-Za-z0-9_-]{6,20}$")

    fun isSafeFeedUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.startsWith("gist:", ignoreCase = true)) {
            return extractGistIdFromUrl(trimmed) != null
        }
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun isSafeMediaUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            scheme == "https" || scheme == "http" || scheme == "rtmp" || scheme == "rtsp"
        } catch (_: Exception) {
            false
        }
    }

    fun extractGistIdFromUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        if (GIST_ID_REGEX.matches(trimmed)) return trimmed
        if (trimmed.startsWith("gist:", ignoreCase = true)) {
            val id = trimmed.substringAfter(":").trim()
            return if (GIST_ID_REGEX.matches(id)) id else null
        }
        return try {
            val uri = URI(trimmed)
            val host = uri.host?.lowercase() ?: return null
            if (host != "gist.github.com" && host != "gist.githubusercontent.com") return null
            val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
            segments.firstOrNull { GIST_ID_REGEX.matches(it) }
        } catch (_: Exception) {
            null
        }
    }

    fun extractCanonicalMediaKey(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return try {
            val uri = URI(trimmed)
            val host = uri.host?.lowercase() ?: return trimmed
            val path = uri.path.orEmpty()
            var videoId: String? = null
            if (host == "youtu.be") {
                videoId = path.trimStart('/').substringBefore('/')
            } else if (host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtube-nocookie.com") {
                if (path == "/watch") {
                    val queryPairs = uri.rawQuery.orEmpty().split('&')
                    for (pair in queryPairs) {
                        val eq = pair.indexOf('=')
                        if (eq > 0 && pair.substring(0, eq) == "v") {
                            videoId = pair.substring(eq + 1)
                            break
                        }
                    }
                } else if (path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/")) {
                    videoId = path.trimStart('/').split('/').getOrNull(1)
                }
            }
            if (!videoId.isNullOrBlank() && YT_ID_REGEX.matches(videoId)) {
                "yt:$videoId"
            } else {
                trimmed
            }
        } catch (_: Exception) {
            trimmed
        }
    }

    fun fetchFeed(okHttpClient: OkHttpClient, rawFeedUrl: String): List<ChannelData> {
        val trimmed = rawFeedUrl.trim()
        if (!isSafeFeedUrl(trimmed)) {
            throw IOException("不支援的線上清單網址格式")
        }

        val gistId = extractGistIdFromUrl(trimmed)
        if (gistId != null) {
            try {
                return fetchFromGistApi(okHttpClient, gistId)
            } catch (e: Exception) {
                if (trimmed.startsWith("gist:", ignoreCase = true) || GIST_ID_REGEX.matches(trimmed)) {
                    throw e
                }
                // Fallback to direct raw URL if Gist API is rate-limited
            }
        }

        val request = Request.Builder()
            .url(trimmed)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("User-Agent", "NewsFork620-AndroidTV")
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("下載線上清單失敗 (HTTP ${response.code})")
            }
            val body = response.body.string()
            return parseFeedContent(body)
        }
    }

    private fun fetchFromGistApi(okHttpClient: OkHttpClient, gistId: String): List<ChannelData> {
        val apiReq = Request.Builder()
            .url("https://api.github.com/gists/$gistId")
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "NewsFork620-AndroidTV")
            .build()
        okHttpClient.newCall(apiReq).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("讀取 Gist 失敗 (HTTP ${response.code})")
            }
            val root = JSONObject(response.body.string())
            val files = root.optJSONObject("files") ?: throw IOException("Gist 內無檔案")
            val chosenFile = selectFeedFileFromGist(files) ?: throw IOException("Gist 內未找到 JSON 或 CSV 頻道檔")

            val content = if (chosenFile.optBoolean("truncated", false) && chosenFile.has("raw_url")) {
                val rawUrl = chosenFile.getString("raw_url")
                val rawReq = Request.Builder()
                    .url(rawUrl)
                    .cacheControl(CacheControl.FORCE_NETWORK)
                    .build()
                okHttpClient.newCall(rawReq).execute().use { rawResp ->
                    if (!rawResp.isSuccessful) throw IOException("讀取 Gist raw 失敗 (HTTP ${rawResp.code})")
                    rawResp.body.string()
                }
            } else {
                chosenFile.optString("content", "")
            }
            return parseFeedContent(content)
        }
    }

    private fun selectFeedFileFromGist(files: JSONObject): JSONObject? {
        if (files.has("youtube_favorites.json")) {
            return files.optJSONObject("youtube_favorites.json")
        }
        val keys = files.keys()
        var fallback: JSONObject? = null
        while (keys.hasNext()) {
            val k = keys.next()
            val obj = files.optJSONObject(k) ?: continue
            if (k.endsWith(".json", ignoreCase = true) || k.endsWith(".csv", ignoreCase = true)) {
                return obj
            }
            if (fallback == null) fallback = obj
        }
        return fallback
    }

    fun parseFeedContent(rawContent: String): List<ChannelData> {
        val trimmed = rawContent.trim()
        if (trimmed.isEmpty()) return emptyList()
        return if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            parseJsonFeed(trimmed)
        } else {
            parseCsvFeed(trimmed)
        }
    }

    private fun parseJsonFeed(jsonStr: String): List<ChannelData> {
        val result = ArrayList<ChannelData>()
        val array = if (jsonStr.startsWith("[")) {
            JSONArray(jsonStr)
        } else {
            val obj = JSONObject(jsonStr)
            when {
                obj.has("channelList") -> obj.getJSONArray("channelList")
                obj.has("channels") -> obj.getJSONArray("channels")
                else -> return emptyList()
            }
        }
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            if (item.optBoolean("isDeleted", false)) continue
            val url = item.optString("url", item.optString("customUrl", "")).trim()
            val name = item.optString("name", item.optString("customName", "")).trim()
            if (name.isEmpty() || !isSafeMediaUrl(url)) continue
            val rawLogo = item.optString("logo", item.optString("customLogo", "")).trim()
            val safeLogo = if (ChannelOrderManager.isSafeLogoSource(rawLogo)) rawLogo else ""
            val category = item.optString("category", item.optString("customCategory", item.optString("group", ""))).trim()
            val format = item.optString("ytdl-format", item.optString("format", "")).trim().ifEmpty { null }
            val volume = if (item.has("volume") && !item.isNull("volume")) item.optDouble("volume", 1.0).toFloat() else null
            val header = item.optString("header", "").trim()
            val isWebView = item.optBoolean("isWebView", false)
            result.add(
                ChannelData(
                    url = url,
                    name = name,
                    format = format,
                    volume = volume,
                    header = header,
                    isWebView = isWebView,
                    logo = safeLogo,
                    category = category
                )
            )
        }
        return result
    }

    private fun parseCsvFeed(csvStr: String): List<ChannelData> {
        val lines = csvStr.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        if (lines.isEmpty()) return emptyList()

        val firstCols = parseCsvLine(lines[0]).map { it.lowercase() }
        val hasHeader = firstCols.any { it == "url" || it == "name" || it == "頻道名稱" || it == "網址" }
        val startIdx = if (hasHeader) 1 else 0

        val nameIdx = if (hasHeader) firstCols.indexOfFirst { it == "name" || it == "title" || it == "頻道名稱" }.takeIf { it >= 0 } ?: 0 else 0
        val urlIdx = if (hasHeader) firstCols.indexOfFirst { it == "url" || it == "link" || it == "網址" }.takeIf { it >= 0 } ?: 1 else 1
        val catIdx = if (hasHeader) firstCols.indexOfFirst { it == "category" || it == "group" || it == "分類" }.takeIf { it >= 0 } ?: 2 else 2
        val logoIdx = if (hasHeader) firstCols.indexOfFirst { it == "logo" || it == "icon" || it == "台標" }.takeIf { it >= 0 } ?: 3 else 3

        val out = ArrayList<ChannelData>()
        for (i in startIdx until lines.size) {
            val cols = parseCsvLine(lines[i])
            val name = cols.getOrNull(nameIdx)?.trim().orEmpty()
            val url = cols.getOrNull(urlIdx)?.trim().orEmpty()
            if (name.isEmpty() || !isSafeMediaUrl(url)) continue
            val category = cols.getOrNull(catIdx)?.trim().orEmpty()
            val rawLogo = cols.getOrNull(logoIdx)?.trim().orEmpty()
            val safeLogo = if (ChannelOrderManager.isSafeLogoSource(rawLogo)) rawLogo else ""
            out.add(ChannelData(url = url, name = name, logo = safeLogo, category = category))
        }
        return out
    }

    fun parseCsvLine(line: String): List<String> {
        val cols = ArrayList<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    cur.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        cols.add(cur.toString())
                        cur.setLength(0)
                    }
                    else -> cur.append(c)
                }
            }
            i++
        }
        cols.add(cur.toString())
        return cols
    }

    /**
     * 安全增量合併：僅新增不重複的頻道到清單後方，絕不打亂既有的前 5 台排序；
     * 並將線上新出現的分類標籤自動註冊到 customCategories。
     */
    fun mergeOnlineChannels(
        existing: MutableList<Channel>,
        incoming: List<ChannelData>,
        customCategories: MutableList<String>,
        defaultFormat: String,
        defaultVolume: Float
    ): MergeResult {
        val byKey = HashMap<String, Channel>(existing.size)
        for (ch in existing) {
            val key = extractCanonicalMediaKey(ch.url)
            if (key.isNotEmpty() && !byKey.containsKey(key)) {
                byKey[key] = ch
            }
        }

        var added = 0
        var updatedMeta = 0
        var skipped = 0
        val newCats = ArrayList<String>()

        fun registerCategories(rawCat: String) {
            for (tag in ChannelOrderManager.parseCategoryTags(rawCat)) {
                val isPreset = ChannelOrderManager.PRESET_CATEGORIES.any { it.equals(tag, ignoreCase = true) }
                val alreadyCustom = customCategories.any { it.equals(tag, ignoreCase = true) }
                if (!isPreset && !alreadyCustom) {
                    customCategories.add(tag)
                    newCats.add(tag)
                }
            }
        }

        for (item in incoming) {
            val key = extractCanonicalMediaKey(item.url)
            if (key.isEmpty()) continue
            registerCategories(item.category)

            val match = byKey[key]
            if (match != null) {
                var changed = false
                if (match.logo.isBlank() && item.logo.isNotBlank()) {
                    match.logo = item.logo
                    changed = true
                }
                if (match.category.isBlank() && item.category.isNotBlank()) {
                    match.category = item.category
                    changed = true
                }
                if (changed) updatedMeta++ else skipped++
            } else {
                val fmt = item.format?.takeIf { it.isNotBlank() } ?: defaultFormat
                val vol = item.volume ?: defaultVolume
                val ch = Channel(
                    defaultUrl = "",
                    defaultName = "",
                    defaultFormat = fmt,
                    defaultVolume = vol,
                    defaultHeader = item.header,
                    ydlOptions = item.ytdlOptions,
                    isWebView = item.isWebView,
                    scriptOnFinish = item.scriptOnFinish,
                    isFromConfig = false
                ).apply {
                    name = item.name
                    url = item.url
                    format = fmt
                    setVolume(vol.toString())
                    header = item.header
                    logo = item.logo
                    category = item.category
                    source = "online"
                }
                existing.add(ch)
                byKey[key] = ch
                added++
            }
        }

        ChannelOrderManager.assignUids(existing)
        return MergeResult(
            addedCount = added,
            updatedMetaCount = updatedMeta,
            skippedCount = skipped,
            newCategoriesAdded = newCats
        )
    }

    /**
     * 比對所有頻道的規範化媒體識別鍵（含 YouTube 各種短網址/參數變體），
     * 回傳「重複頻道索引 -> 優先保留之原頻道索引」的對照表。
     */
    fun findDuplicateMap(channels: List<Channel>): Map<Int, Int> {
        val firstVisibleByKey = HashMap<String, Int>()
        val firstAnyByKey = HashMap<String, Int>()
        for (i in channels.indices) {
            val key = extractCanonicalMediaKey(channels[i].url)
            if (key.isEmpty()) continue
            if (!firstAnyByKey.containsKey(key)) {
                firstAnyByKey[key] = i
            }
            if (!channels[i].isHidden && !firstVisibleByKey.containsKey(key)) {
                firstVisibleByKey[key] = i
            }
        }
        val dupMap = LinkedHashMap<Int, Int>()
        for (i in channels.indices) {
            val key = extractCanonicalMediaKey(channels[i].url)
            if (key.isEmpty()) continue
            val primaryIdx = firstVisibleByKey[key] ?: firstAnyByKey[key] ?: continue
            if (primaryIdx != i) {
                dupMap[i] = primaryIdx
            }
        }
        return dupMap
    }

    /**
     * 執行安全的批次整理 / 軟隱藏（符合原則 3：不物理刪除設定，只切換 isHidden）。
     */
    fun applyCleanup(
        channels: MutableList<Channel>,
        mode: String,
        indices: List<Int> = emptyList()
    ): CleanupResult {
        val dupMap = findDuplicateMap(channels)
        var affected = 0
        when (mode) {
            "hide_duplicates" -> {
                for (dupIdx in dupMap.keys) {
                    if (!channels[dupIdx].isHidden) {
                        channels[dupIdx].isHidden = true
                        affected++
                    }
                }
            }
            "hide_watched" -> {
                for (ch in channels) {
                    if (ch.isWatched && !ch.isHidden) {
                        ch.isHidden = true
                        affected++
                    }
                }
            }
            "hide_indices" -> {
                for (idx in indices) {
                    if (idx in channels.indices && !channels[idx].isHidden) {
                        channels[idx].isHidden = true
                        affected++
                    }
                }
            }
            "show_indices" -> {
                for (idx in indices) {
                    if (idx in channels.indices && channels[idx].isHidden) {
                        channels[idx].isHidden = false
                        affected++
                    }
                }
            }
            "unhide_all" -> {
                for (ch in channels) {
                    if (ch.isHidden) {
                        ch.isHidden = false
                        affected++
                    }
                }
            }
        }
        val remainingDups = findDuplicateMap(channels).keys.count { !channels[it].isHidden }
        val watchedCount = channels.count { it.isWatched }
        val hiddenCount = channels.count { it.isHidden }
        return CleanupResult(
            affectedCount = affected,
            duplicateCount = remainingDups,
            watchedCount = watchedCount,
            hiddenCount = hiddenCount
        )
    }
}
