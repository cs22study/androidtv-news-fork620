package io.github.anenasa.news

import android.content.Context
import android.util.Log
import android.view.KeyEvent
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.net.*
import java.nio.charset.StandardCharsets
import java.util.Collections

/**
 * 區網 TVBox 遠端管理後台 HTTP 伺服器 (Local Web Server)
 * 允許使用者在同一個 Wi-Fi 網域的手機或電腦瀏覽器：
 * 1. 上傳、編輯、管理頻道清單 (config.txt)
 * 2. 匯入、儲存 Cookies (cookies.txt)
 * 3. 快速新增頻道與即時跳台
 * 4. 虛擬手機遙控器操作
 */
object LocalWebServer {
    private const val TAG = "LocalWebServer"

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    var activePort: Int = 8080
        private set

    @Volatile
    var localIp: String = "127.0.0.1"
        private set

    val serverUrl: String
        get() = "http://$localIp:$activePort"

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private var webListener: WebListener? = null
    private var appContext: Context? = null

    data class BatchChannelEdit(
        val index: Int,
        val rank: Int,
        val name: String,
        val logo: String,
        val category: String,
        val isHidden: Boolean
    )

    interface WebListener {
        fun onConfigUpdated()
        fun onCookiesUpdated()
        fun onPlayChannel(index: Int)
        fun onRemoteKey(keyCode: Int)
        fun onToggleAspectRatio() {}
        fun onCyclePlaybackSpeed() {}
        fun onVodSeek(deltaMs: Long) {}
        fun onTogglePlayPause() {}
        fun onChannelAdd(
            name: String,
            url: String,
            format: String,
            volume: String,
            header: String,
            isWebView: Boolean,
            logo: String = "",
            category: String = ""
        )
        fun onChannelUpdate(
            index: Int,
            name: String,
            url: String,
            format: String,
            volume: String,
            header: String,
            isWebView: Boolean,
            logo: String,
            category: String,
            newIndex: Int? = null
        ): Boolean = false
        fun onBatchUpdateChannels(updates: List<BatchChannelEdit>): Boolean = false
        fun onAutoCategorizeChannels(): Int = 0
        fun onManageCategory(action: String, name: String, newName: String = ""): Boolean = false
        fun getCustomCategories(): List<String> = emptyList()
        fun onToggleFavorite(index: Int): Boolean? = null
        fun onReorderChannels(orderIndices: List<Int>): Boolean = false
        fun onToggleHidden(index: Int)
        fun onChannelsImported(channels: List<Channel>): Int
        fun getChannelList(): List<Channel>
        fun getCurrentChannelIndex(): Int
        fun getOnlineFeedConfig(): Pair<String, Boolean> = "" to false
        fun onSaveOnlineFeedConfig(url: String, autoSync: Boolean): Boolean = false
        fun onSyncOnlineFeed(urlOverride: String? = null): OnlineFeedManager.MergeResult? = null
        fun onToggleWatched(index: Int): Boolean? = null
        fun onCleanupChannels(mode: String, indices: List<Int> = emptyList()): OnlineFeedManager.CleanupResult? = null
    }

    /**
     * 啟動 HTTP 伺服器
     */
    @Synchronized
    fun start(context: Context, defaultPort: Int = 8080, listener: WebListener): Boolean {
        if (isRunning) return true
        appContext = context.applicationContext
        webListener = listener
        localIp = getLocalIpAddress()

        val candidatePorts = listOf(defaultPort, 8888, 9978, 5000, 0)
        for (port in candidatePorts) {
            try {
                serverSocket = ServerSocket(port)
                activePort = serverSocket!!.localPort
                break
            } catch (e: Exception) {
                Log.w(TAG, "Port $port occupied, trying next...")
            }
        }

        if (serverSocket == null) {
            Log.e(TAG, "Failed to bind to any port")
            return false
        }

        isRunning = true
        Log.i(TAG, "LocalWebServer started at $serverUrl")

        serverJob = CoroutineScope(Dispatchers.IO).launch {
            while (isRunning && serverSocket != null && !serverSocket!!.isClosed) {
                try {
                    val clientSocket = serverSocket!!.accept()
                    launch { handleClient(clientSocket) }
                } catch (e: Exception) {
                    if (!isRunning) break
                    Log.e(TAG, "ServerSocket accept exception", e)
                }
            }
        }
        return true
    }

    /**
     * 停止 HTTP 伺服器
     */
    @Synchronized
    fun stop() {
        isRunning = false
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Error closing serverSocket", e)
        }
        serverSocket = null
        serverJob?.cancel()
        serverJob = null
        Log.i(TAG, "LocalWebServer stopped")
    }

    /**
     * 取得本機 Wi-Fi / 乙太網路 IPv4 位址
     */
    fun getLocalIpAddress(): String {
        try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            // 優先選擇 192.168 / 10. / 172. 網段之私人 IP
            for (intf in interfaces) {
                if (intf.isLoopback || !intf.isUp) continue
                val addrs = Collections.list(intf.inetAddresses)
                for (addr in addrs) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val host = addr.hostAddress
                        if (host != null && (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172."))) {
                            return host
                        }
                    }
                }
            }
            // 次要選擇任何非 loopback IPv4
            for (intf in interfaces) {
                val addrs = Collections.list(intf.inetAddresses)
                for (addr in addrs) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        return addr.hostAddress ?: "127.0.0.1"
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to retrieve local IP address", e)
        }
        return "127.0.0.1"
    }

    /**
     * 檢查是否為私有網域或本機連線 (資安防護：防禦 WAN 外部連線)
     */
    private fun isPrivateOrLoopbackIp(ip: String): Boolean {
        if (ip == "127.0.0.1" || ip == "localhost" || ip == "::1") return true
        if (ip.startsWith("192.168.") || ip.startsWith("10.")) return true
        if (ip.startsWith("172.")) {
            val second = ip.split('.').getOrNull(1)?.toIntOrNull() ?: 0
            if (second in 16..31) return true
        }
        return false
    }

    /**
     * 處理單一 HTTP Client 連線
     */
    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10000 // 10 秒超時保護
            val remoteAddr = (s.remoteSocketAddress as? InetSocketAddress)?.address?.hostAddress ?: ""
            if (!isPrivateOrLoopbackIp(remoteAddr)) {
                sendResponse(s, 403, "text/plain", "Forbidden: Local LAN access only".toByteArray())
                return
            }

            val input = BufferedInputStream(s.getInputStream())
            val output = s.getOutputStream()

            val requestLine = readLine(input)
            if (requestLine.isNullOrEmpty()) return

            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val rawPath = parts[1]

            val path = rawPath.substringBefore("?")
            val queryString = if (rawPath.contains("?")) rawPath.substringAfter("?") else ""
            val queryParams = parseQueryParams(queryString)

            // 讀取 HTTP Headers
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val split = line.indexOf(':')
                if (split != -1) {
                    headers[line.substring(0, split).trim().lowercase()] = line.substring(split + 1).trim()
                }
            }

            // 讀取 Body (限制最大 5MB 避免記憶體溢位)
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyBytes = if (contentLength in 1..5242880) {
                val buf = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val count = input.read(buf, read, contentLength - read)
                    if (count == -1) break
                    read += count
                }
                buf
            } else ByteArray(0)
            val bodyString = String(bodyBytes, StandardCharsets.UTF_8)

            dispatchRoute(s, method, path, queryParams, bodyString)
        }
    }

    /**
     * 路由分派
     */
    private fun dispatchRoute(
        socket: Socket,
        method: String,
        path: String,
        params: Map<String, String>,
        body: String
    ) {
        try {
            when {
                // 首頁 Dashboard HTML
                method == "GET" && (path == "/" || path == "/index.html") -> {
                    sendResponse(socket, 200, "text/html; charset=utf-8", getDashboardHtml().toByteArray(StandardCharsets.UTF_8))
                }

                // 系統狀態 API
                method == "GET" && path == "/api/status" -> {
                    val channelCount = webListener?.getChannelList()?.size ?: 0
                    val currentIdx = webListener?.getCurrentChannelIndex() ?: 0
                    val json = JSONObject().apply {
                        put("status", "ok")
                        put("ip", localIp)
                        put("port", activePort)
                        put("version", BuildConfig.VERSION_NAME)
                        put("channelCount", channelCount)
                        put("currentChannelIndex", currentIdx)
                    }
                    sendResponse(socket, 200, "application/json; charset=utf-8", json.toString().toByteArray())
                }

                // 頻道清單列表 API
                method == "GET" && path == "/api/channels" -> {
                    val channels = webListener?.getChannelList() ?: emptyList()
                    val dupMap = OnlineFeedManager.findDuplicateMap(channels)
                    val array = JSONArray()
                    channels.forEachIndexed { index, ch ->
                        val obj = JSONObject().apply {
                            put("index", index)
                            put("uid", ch.uid)
                            put("name", ch.name)
                            put("url", ch.url)
                            put("canonicalKey", OnlineFeedManager.extractCanonicalMediaKey(ch.url))
                            put("duplicateOf", dupMap[index] ?: -1)
                            put("format", ch.format)
                            put("volume", ch.volume)
                            put("header", ch.header)
                            put("logo", ch.logo)
                            put("category", ch.effectiveCategory())
                            put("rawCategory", ch.category)
                            put("isHidden", ch.isHidden)
                            put("isWatched", ch.isWatched)
                            put("lastWatchedAt", ch.lastWatchedAt)
                            put("source", ch.source)
                            put("isWebView", ch.isWebView)
                        }
                        array.put(obj)
                    }
                    sendResponse(socket, 200, "application/json; charset=utf-8", array.toString().toByteArray())
                }

                // 匯出全部頻道備份 API (下載 JSON 檔)
                method == "GET" && path == "/api/channels/export" -> {
                    val channels = webListener?.getChannelList() ?: emptyList()
                    val array = JSONArray()
                    channels.forEachIndexed { index, ch ->
                        val obj = JSONObject().apply {
                            put("index", index)
                            put("uid", ch.uid)
                            put("name", ch.name)
                            put("url", ch.url)
                            put("format", ch.format)
                            put("volume", ch.volume)
                            put("header", ch.header)
                            put("logo", ch.logo)
                            put("category", ch.effectiveCategory())
                            put("rawCategory", ch.category)
                            put("isHidden", ch.isHidden)
                            put("isWebView", ch.isWebView)
                        }
                        array.put(obj)
                    }
                    val root = JSONObject().apply {
                        put("appName", "新聞直播 Fork620")
                        put("version", "6.2.6")
                        put("exportTimestamp", System.currentTimeMillis())
                        put("channelCount", channels.size)
                        put("channelList", array)
                    }
                    val jsonBytes = root.toString(2).toByteArray(StandardCharsets.UTF_8)
                    val extraHeaders = mapOf(
                        "Content-Disposition" to "attachment; filename=\"news_channels_backup.json\""
                    )
                    sendResponse(socket, 200, "application/json; charset=utf-8", jsonBytes, extraHeaders)
                }

                // 匯入頻道備份 API
                method == "POST" && path == "/api/channels/import" -> {
                    if (body.isBlank()) {
                        sendError(socket, 400, "匯入內容不可為空")
                        return
                    }
                    try {
                        val importedChannels = ArrayList<Channel>()
                        val jsonElement = if (body.trim().startsWith("[")) {
                            JSONArray(body)
                        } else {
                            val obj = JSONObject(body)
                            when {
                                obj.has("channelList") -> obj.getJSONArray("channelList")
                                obj.has("newChannelArray") -> obj.getJSONArray("newChannelArray")
                                else -> throw IllegalArgumentException("未找到可匯入的頻道清單 (缺少 channelList 或 newChannelArray 欄位)")
                            }
                        }

                        for (i in 0 until jsonElement.length()) {
                            val item = jsonElement.getJSONObject(i)
                            val name = item.optString("name", item.optString("customName", item.optString("channel", ""))).trim()
                            val url = item.optString("url", item.optString("customUrl", "")).trim()
                            val format = item.optString("format", item.optString("customFormat", item.optString("ytdl-format", "bv*+ba/b")))
                            val volume = item.optDouble("volume", item.optDouble("customVolume", 1.0)).toFloat()
                            val header = item.optString("header", item.optString("customHeader", ""))
                            val rawLogo = item.optString("logo", item.optString("customLogo", "")).trim()
                            val logo = if (ChannelOrderManager.isSafeLogoSource(rawLogo)) rawLogo else ""
                            val category = item.optString("category", item.optString("customCategory", item.optString("group", ""))).trim()
                            val isHidden = item.optBoolean("isHidden", false)
                            val isWebView = item.optBoolean("isWebView", false)
                            val uid = item.optString("uid", "")

                            if (name.isNotEmpty() && url.isNotEmpty()) {
                                val ch = Channel(
                                    defaultUrl = "",
                                    defaultName = "",
                                    defaultFormat = format,
                                    defaultVolume = volume,
                                    defaultHeader = header,
                                    ydlOptions = HashMap(),
                                    isWebView = isWebView,
                                    isFromConfig = false,
                                    uid = uid
                                ).apply {
                                    this.name = name
                                    this.url = url
                                    this.format = format
                                    this.setVolume(volume.toString())
                                    this.header = header
                                    this.logo = logo
                                    this.category = category
                                    this.isHidden = isHidden
                                }
                                importedChannels.add(ch)
                            }
                        }

                        if (importedChannels.isEmpty()) {
                            sendError(socket, 400, "解析失敗：未發現有效的頻道資料 (頻道名稱與網址不可為空)")
                            return
                        }

                        val count = webListener?.onChannelsImported(importedChannels) ?: importedChannels.size
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("count", count)
                            put("message", "成功匯入 $count 個頻道並即時同步至電視！")
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    } catch (e: Exception) {
                        Log.e(TAG, "Import channels error", e)
                        sendError(socket, 400, "頻道匯入解析失敗：${e.message}")
                    }
                }

                // 拖曳重排頻道順序 API
                method == "POST" && path == "/api/channels/reorder" -> {
                    val obj = JSONObject(body)
                    val orderArray = obj.optJSONArray("order")
                    if (orderArray == null) {
                        sendError(socket, 400, "缺少 order 陣列")
                        return
                    }
                    val orderList = ArrayList<Int>(orderArray.length())
                    for (i in 0 until orderArray.length()) {
                        orderList.add(orderArray.getInt(i))
                    }
                    val ok = webListener?.onReorderChannels(orderList) ?: false
                    if (ok) {
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("message", "頻道順序已更新並同步至電視！")
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    } else {
                        sendError(socket, 400, "無效的頻道排序索引")
                    }
                }

                // YouTube 關鍵字搜尋 API
                method == "GET" && path == "/api/youtube/search" -> {
                    val query = params["q"] ?: ""
                    if (query.isBlank()) {
                        sendError(socket, 400, "搜尋關鍵字不可為空")
                        return
                    }
                    appContext?.let { YouTubeSearchHistory.addKeyword(it, query) }
                    val searchResults = YouTubeSearcher.search(query, 8)
                    val array = JSONArray()
                    searchResults.forEach { res ->
                        val obj = JSONObject().apply {
                            put("title", res.title)
                            put("url", res.url)
                            put("uploader", res.uploader)
                            put("isLive", res.isLive)
                        }
                        array.put(obj)
                    }
                    sendResponse(socket, 200, "application/json; charset=utf-8", array.toString().toByteArray())
                }

                // 自動判讀 YouTube 網址之影片/頻道名稱 API
                method == "GET" && path == "/api/youtube/resolve" -> {
                    val targetUrl = (params["url"] ?: "").trim()
                    if (!YouTubeSearcher.isYouTubeUrl(targetUrl)) {
                        sendError(socket, 400, "請提供有效的 YouTube 網址")
                        return
                    }
                    val meta = YouTubeSearcher.resolveUrlMetadata(targetUrl)
                    if (meta != null && meta.suggestedName.isNotBlank()) {
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("title", meta.title)
                            put("author", meta.author)
                            put("suggestedName", meta.suggestedName)
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    } else {
                        sendError(socket, 404, "無法自動取得 YouTube 頻道名稱，請手動輸入")
                    }
                }

                // 取得 YouTube 搜尋歷史 API
                method == "GET" && path == "/api/youtube/history" -> {
                    val history = appContext?.let { YouTubeSearchHistory.getHistory(it) } ?: YouTubeSearchHistory.DEFAULT_PRESETS
                    val array = JSONArray()
                    history.forEach { array.put(it) }
                    sendResponse(socket, 200, "application/json; charset=utf-8", array.toString().toByteArray())
                }

                // 取得 config.txt 原始內容
                method == "GET" && path == "/api/config" -> {
                    val configFile = File(appContext?.getExternalFilesDir(null), "config.txt")
                    val content = if (configFile.exists()) configFile.readText() else """{"channelList":[]}"""
                    sendResponse(socket, 200, "application/json; charset=utf-8", content.toByteArray())
                }

                // 上傳 / 更新 config.txt
                method == "POST" && path == "/api/config" -> {
                    if (body.isBlank()) {
                        sendError(socket, 400, "設定內容不可為空")
                        return
                    }
                    try {
                        // 驗證是否符合 JSON 格式
                        val parsed = JSONObject(body)
                        if (!parsed.has("channelList")) {
                            sendError(socket, 400, "無效的頻道清單：缺少 channelList 欄位")
                            return
                        }
                    } catch (e: Exception) {
                        sendError(socket, 400, "JSON 語法錯誤：${e.message}")
                        return
                    }

                    val dir = appContext?.getExternalFilesDir(null)
                    val configFile = File(dir, "config.txt")
                    val backupFile = File(dir, "config.txt.bak")

                    // 備份機制 (符合原則 3：隨時可復原)
                    if (configFile.exists()) {
                        configFile.copyTo(backupFile, overwrite = true)
                    }
                    configFile.writeText(body)

                    webListener?.onConfigUpdated()
                    val resp = JSONObject().apply {
                        put("status", "ok")
                        put("message", "頻道清單儲存成功！電視已同步載入。")
                    }
                    sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                }

                // 快速新增單一頻道 (若為 YouTube 網址且名稱留空，自動判讀頻道/影片名稱)
                method == "POST" && path == "/api/channel/add" -> {
                    val obj = JSONObject(body)
                    var name = obj.optString("name", "").trim()
                    val url = obj.optString("url", "").trim()
                    val format = obj.optString("format", "")
                    val volume = obj.optString("volume", "")
                    val header = obj.optString("header", "")
                    val isWebView = obj.optBoolean("isWebView", false)
                    val logo = obj.optString("logo", "").trim()
                    val category = obj.optString("category", "").trim()

                    if (url.isEmpty()) {
                        sendError(socket, 400, "串流網址不可為空")
                        return
                    }
                    if (name.isEmpty()) {
                        if (YouTubeSearcher.isYouTubeUrl(url)) {
                            val meta = YouTubeSearcher.resolveUrlMetadata(url)
                            name = meta?.suggestedName?.takeIf { it.isNotBlank() } ?: ""
                            if (name.isEmpty()) {
                                sendError(socket, 400, "無法自動判讀 YouTube 名稱，請手動填寫頻道名稱")
                                return
                            }
                        } else {
                            sendError(socket, 400, "非 YouTube 網址請填寫頻道名稱")
                            return
                        }
                    }
                    if (!ChannelOrderManager.isSafeLogoSource(logo)) {
                        sendError(socket, 400, "不支援的 Logo 網址格式")
                        return
                    }

                    webListener?.onChannelAdd(name, url, format, volume, header, isWebView, logo, category)
                    val resp = JSONObject().apply {
                        put("status", "ok")
                        put("resolvedName", name)
                        put("message", "頻道「$name」新增成功！")
                    }
                    sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                }

                // 取得目前所有分類種類 (預設 + 自訂 + 頻道使用中之標籤)
                method == "GET" && path == "/api/categories" -> {
                    val channels = webListener?.getChannelList() ?: emptyList()
                    val customCats = webListener?.getCustomCategories() ?: emptyList()
                    val allCats = ChannelOrderManager.buildCategoryTabs(
                        channels.map { it.effectiveCategory() },
                        customCats
                    ).filter { it != ChannelOrderManager.CATEGORY_ALL }
                    val resp = JSONObject().apply {
                        put("status", "ok")
                        put("presetCategories", JSONArray(ChannelOrderManager.PRESET_CATEGORIES))
                        put("customCategories", JSONArray(customCats))
                        put("categories", JSONArray(allCats))
                    }
                    sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                }

                // 新增 / 重新命名 / 刪除分類種類
                method == "POST" && path == "/api/categories" -> {
                    val obj = JSONObject(body)
                    val action = obj.optString("action", "").trim()
                    val name = obj.optString("name", "").trim()
                    val newName = obj.optString("newName", "").trim()
                    val ok = webListener?.onManageCategory(action, name, newName) ?: false
                    if (ok) {
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("message", "分類設定已更新並同步至電視！")
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    } else {
                        sendError(socket, 400, "分類操作失敗（名稱空白、重複或無效動作）")
                    }
                }

                // 智慧自動分類未設定分類的頻道
                method == "POST" && path == "/api/channels/auto_categorize" -> {
                    val count = webListener?.onAutoCategorizeChannels() ?: 0
                    val resp = JSONObject().apply {
                        put("status", "ok")
                        put("count", count)
                        put("message", "已完成 $count 個頻道的智慧分類！")
                    }
                    sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                }

                // 批次匯編更新頻道名稱、Logo、分類、隱藏與排序
                method == "POST" && path == "/api/channels/batch_update" -> {
                    val obj = JSONObject(body)
                    val arr = obj.optJSONArray("channels")
                    if (arr == null || arr.length() == 0) {
                        sendError(socket, 400, "缺少 channels 陣列")
                        return
                    }
                    val edits = ArrayList<BatchChannelEdit>(arr.length())
                    for (i in 0 until arr.length()) {
                        val item = arr.getJSONObject(i)
                        val rawLogo = item.optString("logo", "").trim()
                        val safeLogo = if (ChannelOrderManager.isSafeLogoSource(rawLogo)) rawLogo else ""
                        edits.add(
                            BatchChannelEdit(
                                index = item.getInt("index"),
                                rank = item.optInt("rank", i),
                                name = item.optString("name", "").trim(),
                                logo = safeLogo,
                                category = item.optString("category", "").trim(),
                                isHidden = item.optBoolean("isHidden", false)
                            )
                        )
                    }
                    val ok = webListener?.onBatchUpdateChannels(edits) ?: false
                    if (ok) {
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("message", "已批次儲存 ${edits.size} 個頻道設定與排序！")
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    } else {
                        sendError(socket, 400, "批次儲存失敗")
                    }
                }

                // 編輯更新單一頻道資訊 (名稱、網址、Logo、分類、目標排序位置等)
                method == "POST" && path == "/api/channel/update" -> {
                    val obj = JSONObject(body)
                    val index = obj.optInt("index", -1)
                    val name = obj.optString("name", "").trim()
                    val url = obj.optString("url", "").trim()
                    val format = obj.optString("format", "")
                    val volume = obj.optString("volume", "")
                    val header = obj.optString("header", "")
                    val isWebView = obj.optBoolean("isWebView", false)
                    val logo = obj.optString("logo", "").trim()
                    val category = obj.optString("category", "").trim()
                    val newIndex = if (obj.has("newIndex") && !obj.isNull("newIndex")) {
                        obj.optInt("newIndex", -1).takeIf { it >= 0 }
                    } else null

                    if (index < 0 || name.isEmpty() || url.isEmpty()) {
                        sendError(socket, 400, "頻道編號、名稱與網址不可為空")
                        return
                    }
                    if (!ChannelOrderManager.isSafeLogoSource(logo)) {
                        sendError(socket, 400, "不支援的 Logo 網址格式")
                        return
                    }

                    val ok = webListener?.onChannelUpdate(index, name, url, format, volume, header, isWebView, logo, category, newIndex) ?: false
                    if (ok) {
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("message", "頻道「$name」已更新！")
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    } else {
                        sendError(socket, 400, "無效的頻道編號")
                    }
                }

                // 切換「自訂喜愛」分類標籤
                method == "POST" && path == "/api/channel/toggle_favorite" -> {
                    val obj = JSONObject(body)
                    val index = obj.optInt("index", -1)
                    val favState = if (index >= 0) webListener?.onToggleFavorite(index) else null
                    if (favState != null) {
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("isFavorite", favState)
                            put("message", if (favState) "已加入「自訂喜愛」" else "已從「自訂喜愛」移除")
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    } else {
                        sendError(socket, 400, "無效的頻道編號")
                    }
                }

                // 切換指定頻道播放
                method == "POST" && path == "/api/channel/play" -> {
                    val obj = JSONObject(body)
                    val index = obj.optInt("index", -1)
                    if (index >= 0) {
                        webListener?.onPlayChannel(index)
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("message", "已切換至第 $index 台")
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    } else {
                        sendError(socket, 400, "無效的頻道編號")
                    }
                }

                // 軟隱藏 / 取消隱藏頻道 (符合原則 3：軟刪除機制)
                method == "POST" && path == "/api/channel/toggle_hidden" -> {
                    val obj = JSONObject(body)
                    val index = obj.optInt("index", -1)
                    if (index >= 0) {
                        webListener?.onToggleHidden(index)
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("message", "頻道顯示狀態已變更")
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    } else {
                        sendError(socket, 400, "無效的頻道編號")
                    }
                }

                // 切換「已看過」標記
                method == "POST" && path == "/api/channel/toggle_watched" -> {
                    val obj = JSONObject(body)
                    val index = obj.optInt("index", -1)
                    val resultState = webListener?.onToggleWatched(index)
                    if (resultState == null) {
                        sendError(socket, 400, "無效的頻道編號")
                    } else {
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("isWatched", resultState)
                            put("message", if (resultState) "已標記為已看過" else "已標記為未看過")
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    }
                }

                // 批次整理：比對重複網址隱藏 / 已看過隱藏 / 指定隱藏或恢復顯示
                method == "POST" && path == "/api/channels/cleanup" -> {
                    val obj = if (body.isBlank()) JSONObject() else JSONObject(body)
                    val mode = obj.optString("mode", "")
                    val idxArr = obj.optJSONArray("indices")
                    val indices = ArrayList<Int>()
                    if (idxArr != null) {
                        for (i in 0 until idxArr.length()) {
                            indices.add(idxArr.optInt(i, -1))
                        }
                    }
                    val allowed = setOf("hide_duplicates", "hide_watched", "hide_indices", "show_indices", "unhide_all")
                    if (!allowed.contains(mode)) {
                        sendError(socket, 400, "不支援的整理模式：$mode")
                        return
                    }
                    val res = webListener?.onCleanupChannels(mode, indices)
                    if (res == null) {
                        sendError(socket, 500, "整理執行失敗")
                    } else {
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("affectedCount", res.affectedCount)
                            put("duplicateCount", res.duplicateCount)
                            put("watchedCount", res.watchedCount)
                            put("hiddenCount", res.hiddenCount)
                            put("message", "✅ 整理完成：異動 ${res.affectedCount} 個頻道")
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    }
                }

                // 取得 cookies.txt
                method == "GET" && path == "/api/cookies" -> {
                    val cookiesFile = File(appContext?.getExternalFilesDir(null), "cookies.txt")
                    val content = if (cookiesFile.exists()) cookiesFile.readText() else ""
                    sendResponse(socket, 200, "text/plain; charset=utf-8", content.toByteArray())
                }

                // 儲存 cookies.txt
                method == "POST" && path == "/api/cookies" -> {
                    val cookiesFile = File(appContext?.getExternalFilesDir(null), "cookies.txt")
                    cookiesFile.writeText(body)
                    webListener?.onCookiesUpdated()
                    val resp = JSONObject().apply {
                        put("status", "ok")
                        put("message", "Cookies 已更新儲存！")
                    }
                    sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                }

                // 取得線上收藏清單設定 (Secret Gist / JSON / CSV)
                method == "GET" && path == "/api/online_feed" -> {
                    val (feedUrl, autoSync) = webListener?.getOnlineFeedConfig() ?: ("" to false)
                    val resp = JSONObject().apply {
                        put("status", "ok")
                        put("url", feedUrl)
                        put("autoSync", autoSync)
                    }
                    sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                }

                // 儲存線上收藏設定或立即下載同步
                method == "POST" && path == "/api/online_feed" -> {
                    val obj = if (body.isBlank()) JSONObject() else JSONObject(body)
                    val hasUrl = obj.has("url")
                    val rawUrl = obj.optString("url", "").trim()
                    val currentCfg = webListener?.getOnlineFeedConfig() ?: ("" to false)
                    val effectiveUrl = if (hasUrl) rawUrl else currentCfg.first
                    val effectiveAutoSync = if (obj.has("autoSync")) obj.optBoolean("autoSync", false) else currentCfg.second
                    val action = obj.optString("action", if (obj.optBoolean("syncNow", false)) "sync" else "save")

                    if (hasUrl && effectiveUrl.isNotEmpty() && !OnlineFeedManager.isSafeFeedUrl(effectiveUrl)) {
                        sendError(socket, 400, "線上收藏網址格式不支援（僅允許 Secret Gist ID 或 http/https）")
                        return
                    }
                    if (hasUrl || obj.has("autoSync")) {
                        val saved = webListener?.onSaveOnlineFeedConfig(effectiveUrl, effectiveAutoSync) ?: false
                        if (!saved && hasUrl && effectiveUrl.isNotEmpty()) {
                            sendError(socket, 400, "線上收藏設定儲存失敗")
                            return
                        }
                    }
                    if (action == "sync") {
                        val res = webListener?.onSyncOnlineFeed(effectiveUrl.ifBlank { null })
                        if (res == null) {
                            sendError(socket, 400, "線上同步失敗，請確認網址正確且網路連線正常")
                        } else {
                            val resp = JSONObject().apply {
                                put("status", "ok")
                                put("addedCount", res.addedCount)
                                put("updatedMetaCount", res.updatedMetaCount)
                                put("skippedCount", res.skippedCount)
                                put("newCategories", org.json.JSONArray(res.newCategoriesAdded))
                                put("message", "☁️ 線上同步完成：新增 ${res.addedCount} 台，更新 ${res.updatedMetaCount} 台，略過 ${res.skippedCount} 台")
                            }
                            sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                        }
                    } else {
                        val resp = JSONObject().apply {
                            put("status", "ok")
                            put("url", effectiveUrl)
                            put("autoSync", effectiveAutoSync)
                            put("message", "✅ 已儲存線上收藏清單設定")
                        }
                        sendResponse(socket, 200, "application/json; charset=utf-8", resp.toString().toByteArray())
                    }
                }

                // 手機虛擬遙控器指令
                method == "GET" && path == "/api/remote" -> {
                    val key = params["key"] ?: ""
                    if (key == "aspect") {
                        webListener?.onToggleAspectRatio()
                        sendResponse(socket, 200, "application/json", """{"status":"ok","message":"畫面比例已切換"}""".toByteArray())
                        return
                    }
                    if (key == "speed") {
                        webListener?.onCyclePlaybackSpeed()
                        sendResponse(socket, 200, "application/json", """{"status":"ok","message":"點播速度已切換"}""".toByteArray())
                        return
                    }
                    if (key == "seek_back") {
                        webListener?.onVodSeek(-VodPlaybackHelper.SEEK_STEP_MS)
                        sendResponse(socket, 200, "application/json", """{"status":"ok","message":"倒退 15 秒"}""".toByteArray())
                        return
                    }
                    if (key == "seek_fwd") {
                        webListener?.onVodSeek(VodPlaybackHelper.SEEK_STEP_MS)
                        sendResponse(socket, 200, "application/json", """{"status":"ok","message":"快進 15 秒"}""".toByteArray())
                        return
                    }
                    if (key == "play_pause") {
                        webListener?.onTogglePlayPause()
                        sendResponse(socket, 200, "application/json", """{"status":"ok","message":"已切換暫停/繼續播放"}""".toByteArray())
                        return
                    }
                    val keyCode = when (key) {
                        "up" -> KeyEvent.KEYCODE_DPAD_UP
                        "down" -> KeyEvent.KEYCODE_DPAD_DOWN
                        "left" -> KeyEvent.KEYCODE_DPAD_LEFT
                        "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
                        "ok", "enter" -> KeyEvent.KEYCODE_DPAD_CENTER
                        "back" -> KeyEvent.KEYCODE_BACK
                        "menu" -> KeyEvent.KEYCODE_MENU
                        "ch_up" -> KeyEvent.KEYCODE_CHANNEL_UP
                        "ch_down" -> KeyEvent.KEYCODE_CHANNEL_DOWN
                        "vol_up" -> KeyEvent.KEYCODE_VOLUME_UP
                        "vol_down" -> KeyEvent.KEYCODE_VOLUME_DOWN
                        "0" -> KeyEvent.KEYCODE_0
                        "1" -> KeyEvent.KEYCODE_1
                        "2" -> KeyEvent.KEYCODE_2
                        "3" -> KeyEvent.KEYCODE_3
                        "4" -> KeyEvent.KEYCODE_4
                        "5" -> KeyEvent.KEYCODE_5
                        "6" -> KeyEvent.KEYCODE_6
                        "7" -> KeyEvent.KEYCODE_7
                        "8" -> KeyEvent.KEYCODE_8
                        "9" -> KeyEvent.KEYCODE_9
                        else -> 0
                    }
                    if (keyCode != 0) {
                        webListener?.onRemoteKey(keyCode)
                        sendResponse(socket, 200, "application/json", """{"status":"ok"}""".toByteArray())
                    } else {
                        sendError(socket, 400, "未知的按鍵碼: $key")
                    }
                }

                else -> {
                    sendError(socket, 404, "Not Found")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Route handler error: $path", e)
            sendError(socket, 500, "Internal Server Error: ${e.message}")
        }
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val c = input.read()
            if (c == -1) {
                if (out.size() == 0) return null
                break
            }
            if (c == '\n'.code) break
            if (c != '\r'.code) out.write(c)
        }
        return out.toString("UTF-8")
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        val map = HashMap<String, String>()
        if (query.isEmpty()) return map
        query.split("&").forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx != -1) {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                map[k] = v
            }
        }
        return map
    }

    private fun sendResponse(
        socket: Socket,
        code: Int,
        contentType: String,
        content: ByteArray,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val statusText = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            else -> "Error"
        }
        val out = socket.getOutputStream()
        val extraStr = if (extraHeaders.isNotEmpty()) {
            extraHeaders.entries.joinToString(separator = "\r\n", postfix = "\r\n") { "${it.key}: ${it.value}" }
        } else ""
        val headers = "HTTP/1.1 $code $statusText\r\n" +
                "Content-Type: $contentType\r\n" +
                "Content-Length: ${content.size}\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                extraStr +
                "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(StandardCharsets.UTF_8))
        out.write(content)
        out.flush()
    }

    private fun sendError(socket: Socket, code: Int, message: String) {
        val json = JSONObject().apply {
            put("status", "error")
            put("message", message)
        }.toString()
        sendResponse(socket, code, "application/json; charset=utf-8", json.toByteArray(StandardCharsets.UTF_8))
    }

    /**
     * 產出自給自足之繁體中文 TVBox 後台網頁介面 (無任何外部 CDN 依賴，保證區網離線運作)
     */
    private fun getDashboardHtml(): String {
        return """
<!DOCTYPE html>
<html lang="zh-TW">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>新聞直播 Fork620 遠端管理後台</title>
<style>
  :root {
    --bg-main: #0b0f19;
    --card-bg: #151c2e;
    --card-border: #232f48;
    --primary: #2563eb;
    --primary-hover: #1d4ed8;
    --accent: #10b981;
    --text-main: #f1f5f9;
    --text-sub: #94a3b8;
    --danger: #ef4444;
  }
  * { box-sizing: border-box; margin: 0; padding: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif; }
  body { background-color: var(--bg-main); color: var(--text-main); line-height: 1.6; padding-bottom: 40px; }
  header { background: #111827; border-bottom: 1px solid var(--card-border); padding: 16px 20px; display: flex; align-items: center; justify-content: space-between; }
  header h1 { font-size: 1.25rem; font-weight: 700; color: #60a5fa; display: flex; align-items: center; gap: 8px; }
  .badge { background: #065f46; color: #a7f3d0; font-size: 0.75rem; padding: 4px 8px; border-radius: 9999px; font-weight: 600; }
  .container { max-width: 900px; margin: 20px auto; padding: 0 16px; }
  .tabs { display: flex; gap: 8px; border-bottom: 1px solid var(--card-border); padding-bottom: 12px; margin-bottom: 20px; overflow-x: auto; }
  .tab-btn { background: var(--card-bg); border: 1px solid var(--card-border); color: var(--text-sub); padding: 8px 16px; border-radius: 8px; cursor: pointer; font-size: 0.95rem; white-space: nowrap; font-weight: 500; }
  .tab-btn.active { background: var(--primary); color: #fff; border-color: var(--primary); }
  .card { background: var(--card-bg); border: 1px solid var(--card-border); border-radius: 12px; padding: 20px; margin-bottom: 20px; box-shadow: 0 4px 6px -1px rgba(0,0,0,0.2); }
  .card h2 { font-size: 1.1rem; color: #93c5fd; margin-bottom: 14px; display: flex; align-items: center; gap: 8px; }
  label { display: block; font-size: 0.85rem; color: var(--text-sub); margin-bottom: 6px; font-weight: 500; }
  input[type="text"], input[type="url"], input[type="number"], textarea, select {
    width: 100%; background: #0b1120; border: 1px solid var(--card-border); border-radius: 8px; padding: 10px 12px; color: var(--text-main); font-size: 0.95rem; margin-bottom: 14px;
  }
  input:focus, textarea:focus { outline: none; border-color: #3b82f6; box-shadow: 0 0 0 2px rgba(59,130,246,0.3); }
  textarea { min-height: 240px; font-family: monospace; font-size: 0.85rem; white-space: pre; }
  .btn { display: inline-flex; align-items: center; justify-content: center; gap: 6px; background: var(--primary); color: #fff; border: none; padding: 10px 18px; border-radius: 8px; font-weight: 600; cursor: pointer; font-size: 0.95rem; width: 100%; }
  .btn:hover { background: var(--primary-hover); }
  .btn-accent { background: var(--accent); }
  .btn-accent:hover { background: #059669; }
  .btn-danger { background: var(--danger); }
  .btn-sm { width: auto; padding: 6px 12px; font-size: 0.85rem; }
  .row { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
  @media(max-width: 600px) { .row { grid-template-columns: 1fr; } }
  .channel-item { display: flex; align-items: center; justify-content: space-between; padding: 12px; border-bottom: 1px solid #1e293b; gap: 10px; border-radius: 8px; transition: background 0.15s, border-color 0.15s; }
  .channel-item:last-child { border-bottom: none; }
  .channel-item.dragging { opacity: 0.45; background: #1e293b; }
  .channel-item.drag-over { border-top: 2px solid #3b82f6; background: #0f172a; }
  .drag-handle { cursor: grab; color: #94a3b8; font-size: 1.2rem; padding: 6px 8px; user-select: none; touch-action: none; border-radius: 6px; background: #0f172a; border: 1px solid #232f48; flex-shrink: 0; }
  .drag-handle:active { cursor: grabbing; color: #60a5fa; border-color: #3b82f6; }
  .ch-logo-box { width: 38px; height: 38px; border-radius: 8px; flex-shrink: 0; display: flex; align-items: center; justify-content: center; font-weight: 700; font-size: 0.95rem; color: #fff; overflow: hidden; background: #1e3a8a; border: 1px solid #334155; }
  .ch-logo-box img { width: 100%; height: 100%; object-fit: contain; background: #0b1120; }
  .channel-main { display: flex; align-items: center; gap: 10px; min-width: 0; flex: 1; }
  .channel-meta { min-width: 0; flex: 1; }
  .channel-title { font-weight: 600; font-size: 0.95rem; display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
  .channel-url { font-size: 0.75rem; color: var(--text-sub); word-break: break-all; }
  .channel-actions { display: flex; gap: 5px; flex-shrink: 0; flex-wrap: wrap; justify-content: flex-end; }
  .cat-tabs { display: flex; gap: 6px; flex-wrap: wrap; margin-bottom: 12px; }
  .cat-pill { background: #0f172a; border: 1px solid #334155; color: #cbd5e1; padding: 5px 12px; border-radius: 9999px; font-size: 0.82rem; cursor: pointer; user-select: none; }
  .cat-pill.active { background: #2563eb; border-color: #60a5fa; color: #fff; font-weight: 600; }
  .tag-chip { display: inline-block; background: #1e293b; border: 1px solid #334155; color: #93c5fd; font-size: 0.72rem; padding: 1px 7px; border-radius: 9999px; margin-right: 4px; margin-top: 2px; }
  .pin-badge { background: #854d0e; color: #fef08a; font-size: 0.7rem; padding: 1px 6px; border-radius: 4px; font-weight: 600; }
  .quick-chip { background: #1e293b; border: 1px solid #334155; color: #93c5fd; padding: 3px 9px; border-radius: 6px; font-size: 0.76rem; cursor: pointer; display: inline-block; }
  .quick-chip:hover { border-color: #60a5fa; background: #1e3a8a; color: #fff; }
  .modal-backdrop { position: fixed; inset: 0; background: rgba(0,0,0,0.72); display: none; align-items: center; justify-content: center; z-index: 1000; padding: 16px; }
  .modal-backdrop.open { display: flex; }
  .modal-card { background: var(--card-bg); border: 1px solid #334155; border-radius: 14px; padding: 20px; width: 100%; max-width: 560px; max-height: 90vh; overflow-y: auto; }
  .remote-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 12px; max-width: 320px; margin: 0 auto; }
  .remote-btn { background: #1e293b; border: 1px solid #334155; color: #fff; padding: 16px; border-radius: 12px; font-size: 1.1rem; font-weight: bold; cursor: pointer; text-align: center; user-select: none; }
  .remote-btn:active { background: #3b82f6; transform: scale(0.96); }
  .toast { position: fixed; bottom: 20px; left: 50%; transform: translateX(-50%); background: #10b981; color: #fff; padding: 10px 20px; border-radius: 30px; font-weight: 600; box-shadow: 0 4px 12px rgba(0,0,0,0.5); opacity: 0; pointer-events: none; transition: opacity 0.3s; z-index: 1100; }
  .toast.show { opacity: 1; }
  @media(max-width: 640px) { .channel-item { flex-direction: column; align-items: stretch; } .channel-actions { justify-content: flex-start; margin-top: 6px; } }
</style>
</head>
<body>

<header>
  <h1>📺 新聞直播 Fork620 遠端管理</h1>
  <div class="badge" id="statusBadge">🟢 區網連線中</div>
</header>

<div class="container">
  <div class="tabs">
    <button class="tab-btn active" onclick="switchTab('channels', this)">📺 頻道管理</button>
    <button class="tab-btn" onclick="switchTab('cleanup', this)">🧹 整理 / 查重 / 隱藏</button>
    <button class="tab-btn" onclick="switchTab('config', this)">📄 頻道清單 (config.txt)</button>
    <button class="tab-btn" onclick="switchTab('cookies', this)">🍪 Cookies 授權</button>
    <button class="tab-btn" onclick="switchTab('remote', this)">📱 手機虛擬遙控器</button>
  </div>

  <!-- 分頁 1: 頻道管理 -->
  <div id="tab-channels">
    <div class="card">
      <h2>🔍 YouTube 關鍵字搜尋一鍵導入</h2>
      <p style="font-size:0.85rem; color:var(--text-sub); margin-bottom:10px;">
        在下方輸入新聞、頻道或節目關鍵字，一鍵自動抓取影片網址與名稱填入新增表單：
      </p>
      <div style="display:flex; gap:8px;">
        <input type="text" id="ytSearchQuery" placeholder="例如：機場直播、流行音樂、穿越短劇、公視新聞" style="margin-bottom:0;" onkeydown="if(event.key==='Enter') searchYouTube()">
        <button class="btn btn-sm" style="width:auto; padding:0 18px; white-space:nowrap; background:#0284c7;" onclick="searchYouTube()">🔍 搜尋</button>
      </div>
      <div id="ytSearchHistoryContainer" style="margin-top:10px; display:flex; gap:6px; flex-wrap:wrap; align-items:center;">
        <span style="font-size:0.8rem; color:var(--text-sub);">📜 歷史查詢：</span>
        <div id="ytHistoryTags" style="display:inline-flex; gap:6px; flex-wrap:wrap;"></div>
      </div>
      <div id="ytSearchResults" style="margin-top:14px; display:none;"></div>
    </div>

    <!-- 頻道備份與還原工具列 (匯出 / 匯入) -->
    <div class="card" style="background: linear-gradient(135deg, #1e293b 0%, #0f172a 100%); border: 1px solid #334155;">
      <div style="display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:12px;">
        <div>
          <h2 style="margin-bottom:4px;">💾 頻道備份與還原 (匯出 / 匯入)</h2>
          <p style="font-size:0.85rem; color:var(--text-sub); margin:0;">
            隨時將您辛苦設定的頻道清單下載備份至電腦或手機，或一鍵還原導入，更新與換機零風險！
          </p>
        </div>
        <div style="display:flex; gap:10px; flex-wrap:wrap;">
          <a href="/api/channels/export" class="btn btn-sm" style="background:#10b981; text-decoration:none; display:inline-flex; align-items:center; gap:6px; padding:9px 16px; width:auto;" download="news_channels_backup.json">
            💾 一鍵匯出頻道備份 (JSON 下載)
          </a>
          <button class="btn btn-sm" style="background:#6366f1; width:auto; padding:9px 16px;" onclick="document.getElementById('importBackupFileInput').click()">
            📥 一鍵匯入頻道備份 (選擇檔案)
          </button>
          <button class="btn btn-sm" style="background:#475569; width:auto; padding:9px 16px;" onclick="togglePasteImportBox()">
            📋 貼上文字匯入
          </button>
          <input type="file" id="importBackupFileInput" accept=".json,.txt" style="display:none;" onchange="handleBackupFileSelect(this)">
        </div>
      </div>

      <!-- 貼上文字匯入展開區 -->
      <div id="pasteImportBox" style="display:none; margin-top:14px; padding-top:14px; border-top:1px solid #334155;">
        <label>貼上先前匯出的 JSON 或 config.txt 頻道內容：</label>
        <textarea id="pasteImportContent" style="height:110px; margin-bottom:10px;" placeholder='{"channelList": [{"name": "頻道名", "url": "https://..."}]}'></textarea>
        <div style="display:flex; gap:10px;">
          <button class="btn btn-sm" style="background:#6366f1; width:auto;" onclick="submitPasteImport()">🚀 確認匯入並同步至電視</button>
          <button class="btn btn-sm" style="background:#334155; width:auto;" onclick="togglePasteImportBox()">取消</button>
        </div>
      </div>
      <div id="importStatusBox" style="margin-top:12px; display:none; padding:10px 14px; border-radius:8px; font-size:0.9rem;"></div>
    </div>

    <div class="card">
      <h2>➕ 快速新增頻道至電視</h2>
      <div class="row">
        <div>
          <label>頻道名稱 (YouTube 網址留空可自動判讀)</label>
          <div style="display:flex; gap:6px; align-items:flex-start;">
            <input type="text" id="addName" placeholder="留空貼上 YouTube 網址將自動判讀名稱" style="margin-bottom:4px;">
            <button type="button" class="btn btn-sm" style="background:#0284c7; white-space:nowrap; height:40px;" onclick="autoResolveYouTubeName(true)">✨ 抓名</button>
          </div>
          <div id="addNameHint" style="font-size:0.75rem; color:#93c5fd; margin-bottom:10px; min-height:16px;"></div>
        </div>
        <div>
          <label>串流網址 / YouTube / M3U8 (必填)</label>
          <input type="url" id="addUrl" placeholder="https://..." oninput="scheduleAutoResolveYouTubeName()" onblur="autoResolveYouTubeName(false)">
        </div>
      </div>
      <div class="row">
        <div>
          <label>頻道台標 Logo (選填，支援網址或內建圖示)</label>
          <input type="text" id="addLogo" placeholder="https://.../logo.png 或 res:news" style="margin-bottom:6px;">
          <div style="display:flex; gap:5px; flex-wrap:wrap; margin-bottom:14px;">
            <span class="quick-chip" onclick="document.getElementById('addLogo').value='res:news'">📰 新聞</span>
            <span class="quick-chip" onclick="document.getElementById('addLogo').value='res:finance'">💹 財經</span>
            <span class="quick-chip" onclick="document.getElementById('addLogo').value='res:general'">🎬 綜合</span>
            <span class="quick-chip" onclick="document.getElementById('addLogo').value='res:livecam'">📷 LiveCam</span>
            <span class="quick-chip" onclick="document.getElementById('addLogo').value='res:favorite'">⭐ 喜愛</span>
          </div>
        </div>
        <div>
          <label>頻道分類標籤 (選填，多分類以逗號分隔)</label>
          <input type="text" id="addCategory" placeholder="例如：新聞台,自訂喜愛" style="margin-bottom:6px;">
          <div id="addCategoryChips" style="display:flex; gap:5px; flex-wrap:wrap; margin-bottom:14px;">
            <span class="quick-chip" onclick="toggleCategoryInput('addCategory','新聞台')">新聞台</span>
            <span class="quick-chip" onclick="toggleCategoryInput('addCategory','財經台')">財經台</span>
            <span class="quick-chip" onclick="toggleCategoryInput('addCategory','綜合台')">綜合台</span>
            <span class="quick-chip" onclick="toggleCategoryInput('addCategory','即時路況/景點 LiveCam')">LiveCam</span>
            <span class="quick-chip" onclick="toggleCategoryInput('addCategory','自訂喜愛')">⭐ 自訂喜愛</span>
          </div>
        </div>
      </div>
      <div class="row">
        <div>
          <label>yt-dlp 畫質格式 (預設 bv*[height&lt;=1080]+ba/b)</label>
          <input type="text" id="addFormat" placeholder="bv*[height&lt;=1080]+ba/b" value="bv*[height&lt;=1080]+ba/b">
          <div style="margin-top:4px; display:flex; gap:6px; flex-wrap:wrap; align-items:center;">
            <span style="font-size:0.75rem; color:var(--text-sub);">推薦：</span>
            <span style="background:#1e293b; border:1px solid #334155; color:#38bdf8; padding:1px 6px; border-radius:4px; font-size:0.75rem; cursor:pointer;" onclick="document.getElementById('addFormat').value='bv*[height<=1080]+ba/b'">1080p高清</span>
            <span style="background:#1e293b; border:1px solid #334155; color:#38bdf8; padding:1px 6px; border-radius:4px; font-size:0.75rem; cursor:pointer;" onclick="document.getElementById('addFormat').value='bv*[height<=720]+ba/b'">720p流暢防卡</span>
            <span style="background:#1e293b; border:1px solid #334155; color:#38bdf8; padding:1px 6px; border-radius:4px; font-size:0.75rem; cursor:pointer;" onclick="document.getElementById('addFormat').value='b'">單一串流(相容度高)</span>
          </div>
        </div>
        <div>
          <label>音量係數 (選填，預設 1.0)</label>
          <input type="number" step="0.1" id="addVolume" placeholder="1.0">
        </div>
      </div>
      <div>
        <label>自訂 HTTP Headers (選填，多組以 \\r\\n 分隔)</label>
        <input type="text" id="addHeader" placeholder="Referer: https://...\\r\\nUser-Agent: ...">
      </div>
      <div style="margin-bottom: 14px;">
        <label style="display:inline-flex; align-items:center; gap:8px; cursor:pointer;">
          <input type="checkbox" id="addIsWebView"> 啟用 WebView 網頁播放模式 (針對加密網頁或反爬蟲)
        </label>
      </div>
      <button class="btn btn-accent" onclick="addNewChannel()">🚀 新增頻道並推播至電視</button>
    </div>

    <!-- 🏷️ 分類群組種類設定區 (支援新增/重新命名/刪除分類與智慧分類) -->
    <div class="card" id="categoryManagerCard">
      <div style="display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:8px; margin-bottom:10px;">
        <h2 style="margin-bottom:0;">🏷️ 分類群組種類管理</h2>
        <button class="btn btn-sm" style="background:#0284c7; width:auto;" onclick="autoCategorizeChannels()">✨ 智慧自動分類未分類頻道</button>
      </div>
      <div style="display:flex; gap:8px; margin-bottom:10px; flex-wrap:wrap;">
        <input type="text" id="newCategoryNameInput" placeholder="輸入新分類名稱 (例如：體育台、音樂台)" style="flex:1; min-width:200px; margin-bottom:0;">
        <button class="btn btn-sm btn-accent" style="width:auto;" onclick="addCustomCategory()">➕ 新增分類種類</button>
      </div>
      <div id="categoryManagerList" style="display:flex; gap:8px; flex-wrap:wrap;"></div>
    </div>

    <!-- ☁️ 線上收藏清單同步 (GitHub Secret Gist / JSON / CSV) -->
    <div class="card" id="onlineFeedCard">
      <h2>☁️ 線上收藏清單同步 (Secret Gist / JSON / CSV)</h2>
      <p style="font-size:0.82rem; color:var(--text-sub); margin-bottom:10px;">
        搭配 Chrome 擴充元件，平時在電腦看 YouTube 可先一鍵加入 Secret Gist 收藏；電視開啟時自動或手動同步進播放清單，且不會打亂前排順序。
      </p>
      <label style="font-size:0.82rem; color:var(--text-sub); display:block; margin-bottom:4px;">線上清單網址或 Secret Gist ID</label>
      <input type="text" id="onlineFeedUrlInput" placeholder="https://gist.github.com/... 或 32位 Gist ID 或 Raw JSON/CSV URL" style="margin-bottom:8px;">
      <label style="display:flex; align-items:center; gap:8px; font-size:0.85rem; margin-bottom:10px; cursor:pointer;">
        <input type="checkbox" id="onlineFeedAutoSyncInput" style="width:auto; margin:0;">
        <span>電視 APP 啟動時自動在背景靜默同步新收藏</span>
      </label>
      <div style="display:flex; gap:8px; flex-wrap:wrap;">
        <button class="btn btn-sm" style="background:#334155; width:auto;" onclick="saveOnlineFeedConfig()">💾 儲存設定</button>
        <button class="btn btn-sm btn-accent" style="width:auto;" onclick="syncOnlineFeedNow()">☁️ 立即下載同步新頻道</button>
      </div>
      <div id="onlineFeedStatus" style="margin-top:8px; font-size:0.82rem; color:#93c5fd;"></div>
    </div>

    <div class="card">
      <div style="display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:8px; margin-bottom:10px;">
        <h2 style="margin-bottom:0;">📋 電視目前頻道總表 (<span id="channelCount">0</span> 台)</h2>
        <div style="display:flex; gap:8px; flex-wrap:wrap; align-items:center;">
          <button class="btn btn-sm" id="btnToggleBatchEdit" style="background:#6366f1; width:auto;" onclick="toggleBatchEditMode()">📝 批次匯編頻道與分類</button>
        </div>
      </div>
      <div style="font-size:0.78rem; color:#93c5fd; margin-bottom:10px;">
        💡 拖曳左側 ☰ 把手、點 ▲▼、或直接調整排序號（前 5 台 0~4 開機秒播）；調整排序時畫面鎖定該頻道不跳位！
      </div>
      <div id="batchEditToolbar" style="display:none; background:#1e293b; border:1px solid #3b82f6; border-radius:8px; padding:10px 12px; margin-bottom:12px; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:8px;">
        <span style="font-size:0.85rem; color:#e2e8f0;">📝 <strong>批次匯編模式</strong>：更改序號時該列會留在原位、其他頻道自動順移，改完請按儲存！</span>
        <div style="display:flex; gap:8px;">
          <button class="btn btn-sm btn-accent" onclick="saveBatchEdits()">💾 一次儲存全部匯編與排序</button>
          <button class="btn btn-sm" style="background:#475569;" onclick="toggleBatchEditMode()">取消</button>
        </div>
      </div>
      <div id="webCategoryTabs" class="cat-tabs"></div>
      <div id="channelListContainer">載入中...</div>
    </div>
  </div>

  <!-- 分頁 1.5: 線上收藏整理 / 重複網址比對 / 已看過影片隱藏 -->
  <div id="tab-cleanup" style="display:none;">
    <div class="card">
      <h2>🧹 線上 YouTube 影片整理、比對重複與已看過隱藏</h2>
      <p style="font-size:0.84rem; color:var(--text-sub); margin-bottom:12px;">
        自動比對相同影片網址（包含 <code style="color:#93c5fd;">watch?v=</code>、<code style="color:#93c5fd;">youtu.be/</code>、<code style="color:#93c5fd;">/shorts/</code>），標示「✔ 已看過」與「☁️ 線上擴充新增」頻道，並提供安全的軟隱藏（隨時可取消隱藏恢復）。
      </p>
      <div id="cleanupSummaryRow" style="display:grid; grid-template-columns:repeat(auto-fit, minmax(120px,1fr)); gap:8px; margin-bottom:14px;"></div>
      <div style="display:flex; gap:8px; flex-wrap:wrap; margin-bottom:12px;">
        <button class="btn btn-sm" style="background:#b45309; width:auto;" onclick="runCleanupBatch('hide_duplicates')">🔁 一鍵隱藏重複網址 (保留最前順位)</button>
        <button class="btn btn-sm" style="background:#6d28d9; width:auto;" onclick="runCleanupBatch('hide_watched')">✔ 一鍵隱藏已看過影片</button>
        <button class="btn btn-sm" style="background:#334155; width:auto;" onclick="loadChannels()">🔄 重新比對掃描</button>
      </div>
      <div style="display:flex; gap:8px; flex-wrap:wrap; align-items:center; margin-bottom:10px;">
        <div id="cleanupFilterPills" class="cat-tabs" style="margin-bottom:0; flex:1;">
          <span class="cat-pill active" data-filter="all" onclick="setCleanupFilter('all')">全部</span>
          <span class="cat-pill" data-filter="duplicates" onclick="setCleanupFilter('duplicates')">🔁 重複網址</span>
          <span class="cat-pill" data-filter="watched" onclick="setCleanupFilter('watched')">✔ 已看過</span>
          <span class="cat-pill" data-filter="online" onclick="setCleanupFilter('online')">☁️ 線上擴充新增</span>
          <span class="cat-pill" data-filter="hidden" onclick="setCleanupFilter('hidden')">🙈 已隱藏</span>
        </div>
        <input type="text" id="cleanupSearchInput" placeholder="🔎 搜尋影片名稱或網址..." oninput="renderCleanupTab()" style="width:220px; margin-bottom:0;">
      </div>
      <div id="cleanupListContainer">載入中...</div>
    </div>
  </div>

  <!-- 分頁 2: config.txt 編輯 -->
  <div id="tab-config" style="display:none;">
    <div class="card">
      <h2>📄 匯入或編輯頻道設定檔 (config.txt)</h2>
      <p style="font-size:0.85rem; color:var(--text-sub); margin-bottom:12px;">
        您可以直接上傳本機的 JSON 頻道檔案，或在此處線上編輯後儲存套用至電視。
      </p>
      <div style="margin-bottom:14px;">
        <label>選擇本機檔案上傳 (.txt / .json)</label>
        <input type="file" id="configFile" accept=".txt,.json" onchange="uploadConfigFile(this)">
      </div>
      <label>JSON 內容編輯器</label>
      <textarea id="configContent" placeholder="載入中..."></textarea>
      <div class="row">
        <button class="btn" onclick="saveConfigContent()">💾 儲存並通知電視即時更新</button>
        <button class="btn" style="background:#475569;" onclick="loadConfigContent()">🔄 重新整理</button>
      </div>
    </div>
  </div>

  <!-- 分頁 3: Cookies 設定 -->
  <div id="tab-cookies" style="display:none;">
    <div class="card">
      <h2>🍪 YouTube / 會員串流 Cookies 設定 (cookies.txt)</h2>
      <p style="font-size:0.85rem; color:var(--text-sub); margin-bottom:12px;">
        如頻道需要會員登入或遭遇 YouTube Bot 偵測，可透過瀏覽器擴充套件導出 Netscape 格式 cookies.txt 貼於此處。
      </p>
      <div style="margin-bottom:14px;">
        <label>上傳 cookies.txt</label>
        <input type="file" accept=".txt" onchange="uploadCookiesFile(this)">
      </div>
      <label>Cookies 內容 (Netscape 格式)</label>
      <textarea id="cookiesContent" placeholder="# Netscape HTTP Cookie File..."></textarea>
      <button class="btn" onclick="saveCookiesContent()">💾 儲存 Cookies 授權檔</button>
    </div>
  </div>

  <!-- 分頁 4: 手機虛擬遙控器 -->
  <div id="tab-remote" style="display:none;">
    <div class="card">
      <h2>📱 手機觸控遙控器</h2>
      <p style="font-size:0.85rem; color:var(--text-sub); margin-bottom:16px; text-align:center;">
        直接使用手機操控電視，支援方向鍵、音量、跳台與快速鍵
      </p>
      
      <div class="remote-grid" style="margin-bottom:16px;">
        <div class="remote-btn" onclick="sendKey('vol_down')">🔉 音量-</div>
        <div class="remote-btn" onclick="sendKey('up')">▲ 上</div>
        <div class="remote-btn" onclick="sendKey('vol_up')">🔊 音量+</div>

        <div class="remote-btn" onclick="sendKey('left')">◀ 左</div>
        <div class="remote-btn" style="background:#2563eb;" onclick="sendKey('ok')">OK</div>
        <div class="remote-btn" onclick="sendKey('right')">▶ 右</div>

        <div class="remote-btn" onclick="sendKey('back')">⮌ 返回</div>
        <div class="remote-btn" onclick="sendKey('down')">▼ 下</div>
        <div class="remote-btn" onclick="sendKey('menu')">≡ 選單</div>
      </div>

      <div class="remote-grid" style="margin-bottom:16px;">
        <div class="remote-btn" onclick="sendKey('ch_up')">🔼 上一台</div>
        <div class="remote-btn" style="background:#0284c7; color:#fff;" onclick="sendKey('aspect')">📐 畫面比例</div>
        <div class="remote-btn" onclick="sendKey('ch_down')">🔽 下一台</div>
      </div>

      <div class="remote-grid" style="margin-bottom:16px;">
        <div class="remote-btn" onclick="sendKey('seek_back')">⏪ -15秒</div>
        <div class="remote-btn" style="background:#059669; color:#fff;" onclick="sendKey('play_pause')">⏯ 暫停/繼續</div>
        <div class="remote-btn" onclick="sendKey('seek_fwd')">⏩ +15秒</div>
      </div>
      <div class="remote-grid">
        <div class="remote-btn" style="grid-column: span 3; background:#b45309; color:#fff;" onclick="sendKey('speed')">⚡ 點播倍速切換 (0.5x ~ 2x)</div>
      </div>
    </div>
  </div>
</div>

<div class="modal-backdrop" id="editChannelModal" onclick="if(event.target===this) closeEditModal()">
  <div class="modal-card">
    <h2 style="margin-bottom:14px; color:#93c5fd;">✏️ 編輯頻道設定 (<span id="editChannelNumLabel">CH 0</span>)</h2>
    <input type="hidden" id="editIndex">
    <label>頻道名稱</label>
    <input type="text" id="editName">
    <label>目標排序號 (0 ~ <span id="editMaxRank">0</span>，修改後其他頻道自動上下順移)</label>
    <div style="display:flex; gap:6px; align-items:center; margin-bottom:14px;">
      <button type="button" class="btn btn-sm" style="background:#1e293b; border:1px solid #334155;" onclick="stepEditRank(-1)">-1 往前</button>
      <input type="number" id="editNewIndex" min="0" style="margin-bottom:0; text-align:center; width:90px;">
      <button type="button" class="btn btn-sm" style="background:#1e293b; border:1px solid #334155;" onclick="stepEditRank(1)">+1 往後</button>
    </div>
    <label>串流網址</label>
    <input type="url" id="editUrl">
    <label>台標 Logo (URL 或 res:news 等本地圖示)</label>
    <input type="text" id="editLogo" style="margin-bottom:6px;">
    <div style="display:flex; gap:5px; flex-wrap:wrap; margin-bottom:14px;">
      <span class="quick-chip" onclick="document.getElementById('editLogo').value='res:news'">📰 新聞</span>
      <span class="quick-chip" onclick="document.getElementById('editLogo').value='res:finance'">💹 財經</span>
      <span class="quick-chip" onclick="document.getElementById('editLogo').value='res:general'">🎬 綜合</span>
      <span class="quick-chip" onclick="document.getElementById('editLogo').value='res:livecam'">📷 LiveCam</span>
      <span class="quick-chip" onclick="document.getElementById('editLogo').value='res:favorite'">⭐ 喜愛</span>
      <span class="quick-chip" onclick="document.getElementById('editLogo').value=''">清除</span>
    </div>
    <label>頻道分類標籤 (多標籤以逗號分隔)</label>
    <input type="text" id="editCategory" style="margin-bottom:6px;">
    <div id="editCategoryChips" style="display:flex; gap:5px; flex-wrap:wrap; margin-bottom:14px;">
      <span class="quick-chip" onclick="toggleCategoryInput('editCategory','新聞台')">新聞台</span>
      <span class="quick-chip" onclick="toggleCategoryInput('editCategory','財經台')">財經台</span>
      <span class="quick-chip" onclick="toggleCategoryInput('editCategory','綜合台')">綜合台</span>
      <span class="quick-chip" onclick="toggleCategoryInput('editCategory','即時路況/景點 LiveCam')">LiveCam</span>
      <span class="quick-chip" onclick="toggleCategoryInput('editCategory','自訂喜愛')">⭐ 自訂喜愛</span>
    </div>
    <div class="row">
      <div>
        <label>yt-dlp 格式</label>
        <input type="text" id="editFormat">
      </div>
      <div>
        <label>音量係數</label>
        <input type="number" step="0.1" id="editVolume">
      </div>
    </div>
    <label>自訂 HTTP Headers</label>
    <input type="text" id="editHeader">
    <div style="display:flex; gap:10px; margin-top:6px;">
      <button class="btn btn-accent" onclick="saveChannelEdit()">💾 儲存並同步電視</button>
      <button class="btn" style="background:#475569;" onclick="closeEditModal()">取消</button>
    </div>
  </div>
</div>

<div class="toast" id="toast"></div>

<script>
  let lastYtResults = [];

  function searchYouTube() {
    const q = document.getElementById('ytSearchQuery').value.trim();
    if (!q) {
      alert('請輸入搜尋關鍵字');
      return;
    }
    const box = document.getElementById('ytSearchResults');
    box.style.display = 'block';
    box.innerHTML = '<div style="color:var(--text-sub); text-align:center; padding:12px;">🔍 正在搜尋 YouTube，請稍候...</div>';

    fetch('/api/youtube/search?q=' + encodeURIComponent(q))
      .then(r => r.json())
      .then(items => {
        loadYouTubeHistory();
        lastYtResults = items || [];
        if (lastYtResults.length === 0) {
          box.innerHTML = '<div style="color:var(--text-sub); text-align:center; padding:12px;">未找到相關影片，請更換關鍵字再試</div>';
          return;
        }
        let html = '<div style="display:flex; flex-direction:column; gap:8px;">';
        lastYtResults.forEach((it, idx) => {
          const safeTitle = escapeHtml(it.title);
          const safeUrl = escapeHtml(it.url);
          const safeUploader = escapeHtml(it.uploader);
          const liveBadge = it.isLive ? '<span style="background:#dc2626; color:#fff; font-size:0.75rem; padding:2px 6px; border-radius:4px; margin-right:6px; font-weight:bold;">🔴 直播</span>' : '🎬 ';
          html += `
            <div style="background:#1e293b; border:1px solid #334155; border-radius:8px; padding:10px; display:flex; justify-content:space-between; align-items:center; gap:10px;">
              <div>
                <div style="font-weight:600; font-size:0.9rem;">${'$'}{liveBadge}${'$'}{safeTitle}</div>
                <div style="font-size:0.75rem; color:var(--text-sub); margin-top:2px;">頻道: ${'$'}{safeUploader} | ${'$'}{safeUrl}</div>
              </div>
              <button class="btn btn-sm btn-accent" style="flex-shrink:0;" onclick="importYtByIndex(${'$'}{idx})">🚀 一鍵導入</button>
            </div>
          `;
        });
        html += '</div>';
        box.innerHTML = html;
      })
      .catch(err => {
        box.innerHTML = '<div style="color:#ef4444; padding:10px;">搜尋失敗: ' + err + '</div>';
      });
  }

  function importYtByIndex(idx) {
    if (!lastYtResults[idx]) return;
    const item = lastYtResults[idx];
    document.getElementById('addName').value = item.title;
    document.getElementById('addUrl').value = item.url;
    document.getElementById('addFormat').value = 'bv*[height<=1080]+ba/b';
    showToast('已將「' + item.title + '」填入下方新增表單！');
    const target = document.getElementById('addName');
    target.focus();
    target.scrollIntoView({ behavior: 'smooth' });
  }

  let allChannels = [];
  let allCategoryNames = ['新聞台', '財經台', '綜合台', '即時路況/景點 LiveCam', '自訂喜愛'];
  let presetCategoryNames = ['新聞台', '財經台', '綜合台', '即時路況/景點 LiveCam', '自訂喜愛'];
  let selectedCategory = '全部';
  let dragSourceIndex = null;
  let touchDragIndex = null;
  let batchEditMode = false;
  let batchDrafts = [];

  function loadYouTubeHistory() {
    fetch('/api/youtube/history')
      .then(r => r.json())
      .then(list => {
        const c = document.getElementById('ytHistoryTags');
        if (!c) return;
        if (!list || list.length === 0) {
          c.innerHTML = '<span style="color:#64748b; font-size:0.75rem;">尚無歷史</span>';
          return;
        }
        c.innerHTML = '';
        list.slice(0, 10).forEach(kw => {
          const span = document.createElement('span');
          span.style.cssText = 'background:#1e293b; border:1px solid #334155; color:#93c5fd; padding:3px 10px; border-radius:12px; font-size:0.8rem; cursor:pointer;';
          span.textContent = kw;
          span.onclick = () => searchYouTubeTag(kw);
          c.appendChild(span);
        });
      })
      .catch(e => console.error('Load history error', e));
  }

  function searchYouTubeTag(kw) {
    document.getElementById('ytSearchQuery').value = kw;
    searchYouTube();
  }

  function showToast(msg) {
    const t = document.getElementById('toast');
    t.innerText = msg;
    t.classList.add('show');
    if (navigator.vibrate) navigator.vibrate(25);
    setTimeout(() => t.classList.remove('show'), 2500);
  }

  function switchTab(tab, btnEl) {
    document.querySelectorAll('.tab-btn').forEach(b => b.classList.remove('active'));
    const targetBtn = btnEl || (typeof event !== 'undefined' && event && event.target);
    if (targetBtn) targetBtn.classList.add('active');
    ['channels', 'cleanup', 'config', 'cookies', 'remote'].forEach(t => {
      document.getElementById('tab-' + t).style.display = (t === tab ? 'block' : 'none');
    });
    if (tab === 'channels' || tab === 'cleanup') loadChannels();
    if (tab === 'config') loadConfigContent();
    if (tab === 'cookies') loadCookiesContent();
  }

  function sendKey(key) {
    if (navigator.vibrate) navigator.vibrate(20);
    fetch('/api/remote?key=' + key).catch(e => console.error(e));
  }

  function parseCategoryTags(catStr) {
    if (!catStr) return [];
    return catStr.split(/[,、;]/).map(s => s.trim()).filter(Boolean);
  }

  function toggleCategoryInput(inputId, tag) {
    const el = document.getElementById(inputId);
    const tags = parseCategoryTags(el.value);
    const idx = tags.findIndex(t => t.toLowerCase() === tag.toLowerCase());
    if (idx >= 0) tags.splice(idx, 1);
    else tags.push(tag);
    el.value = tags.join(',');
  }

  function isSafeHttpUrl(url) {
    if (!url) return false;
    const lower = url.trim().toLowerCase();
    return lower.startsWith('http://') || lower.startsWith('https://');
  }

  function buildLogoHtml(ch) {
    const logo = (ch.logo || '').trim();
    const firstChar = escapeHtml(((ch.name || 'TV').trim()[0] || 'T').toUpperCase());
    const presetIcons = {
      'res:news': '📰', 'local:news': '📰',
      'res:finance': '💹', 'local:finance': '💹',
      'res:general': '🎬', 'local:general': '🎬',
      'res:livecam': '📷', 'local:livecam': '📷',
      'res:favorite': '⭐', 'local:favorite': '⭐',
      'res:default': '📺', 'local:default': '📺'
    };
    if (isSafeHttpUrl(logo)) {
      return '<div class="ch-logo-box"><img src="' + escapeHtml(logo) + '" alt="" onerror="this.parentNode.innerText=\'' + firstChar + '\'"></div>';
    }
    const lower = logo.toLowerCase();
    if (presetIcons[lower]) {
      return '<div class="ch-logo-box" style="background:#1e293b; font-size:1.15rem;">' + presetIcons[lower] + '</div>';
    }
    return '<div class="ch-logo-box">' + firstChar + '</div>';
  }

  function loadCategories() {
    fetch('/api/categories')
      .then(r => r.json())
      .then(data => {
        if (data && Array.isArray(data.categories)) {
          allCategoryNames = data.categories;
        }
        if (data && Array.isArray(data.presetCategories)) {
          presetCategoryNames = data.presetCategories;
        }
        renderCategoryManager();
        renderQuickCategoryChips('addCategoryChips', 'addCategory');
        renderQuickCategoryChips('editCategoryChips', 'editCategory');
        renderCategoryTabs();
      })
      .catch(e => console.error('Load categories error', e));
  }

  function renderQuickCategoryChips(containerId, inputId) {
    const el = document.getElementById(containerId);
    if (!el) return;
    let html = '';
    allCategoryNames.forEach(cat => {
      html += '<span class="quick-chip" data-cat="' + escapeHtml(cat) + '" onclick="toggleCategoryInput(\'' + inputId + '\', this.getAttribute(\'data-cat\'))">' + escapeHtml(cat) + '</span>';
    });
    el.innerHTML = html;
  }

  function renderCategoryManager() {
    const el = document.getElementById('categoryManagerList');
    if (!el) return;
    let html = '';
    allCategoryNames.forEach(cat => {
      const isPreset = presetCategoryNames.some(p => p.toLowerCase() === cat.toLowerCase());
      const count = allChannels.filter(ch => parseCategoryTags(ch.category).some(t => t.toLowerCase() === cat.toLowerCase())).length;
      html += '<span style="display:inline-flex; align-items:center; gap:6px; background:#0f172a; border:1px solid #334155; padding:4px 10px; border-radius:9999px; font-size:0.82rem;">' +
        '<span>' + escapeHtml(cat) + ' (' + count + ')</span>';
      if (!isPreset) {
        html += '<span style="cursor:pointer; color:#60a5fa;" title="重新命名" data-cat="' + escapeHtml(cat) + '" onclick="renameCustomCategory(this.getAttribute(\'data-cat\'))">✏️</span>' +
          '<span style="cursor:pointer; color:#f87171;" title="刪除分類" data-cat="' + escapeHtml(cat) + '" onclick="deleteCustomCategory(this.getAttribute(\'data-cat\'))">✕</span>';
      }
      html += '</span>';
    });
    el.innerHTML = html;
  }

  function addCustomCategory() {
    const input = document.getElementById('newCategoryNameInput');
    const name = input.value.trim();
    if (!name) {
      alert('請輸入分類名稱');
      return;
    }
    fetch('/api/categories', {
      method: 'POST',
      body: JSON.stringify({ action: 'add', name: name })
    })
    .then(r => r.json())
    .then(data => {
      if (data.status === 'ok') {
        input.value = '';
        showToast(data.message || '分類已新增');
        loadCategories();
      } else {
        alert(data.message || '新增分類失敗');
      }
    })
    .catch(e => showToast('新增分類失敗: ' + e));
  }

  function renameCustomCategory(oldName) {
    const newName = prompt('請輸入「' + oldName + '」的新名稱：', oldName);
    if (!newName || !newName.trim() || newName.trim() === oldName) return;
    fetch('/api/categories', {
      method: 'POST',
      body: JSON.stringify({ action: 'rename', name: oldName, newName: newName.trim() })
    })
    .then(r => r.json())
    .then(data => {
      showToast(data.message || '分類已更名');
      if (selectedCategory === oldName) selectedCategory = newName.trim();
      loadChannels();
    })
    .catch(e => showToast('更名失敗: ' + e));
  }

  function deleteCustomCategory(name) {
    if (!confirm('確定要刪除自訂分類「' + name + '」嗎？（不會刪除頻道本身）')) return;
    fetch('/api/categories', {
      method: 'POST',
      body: JSON.stringify({ action: 'delete', name: name })
    })
    .then(r => r.json())
    .then(data => {
      showToast(data.message || '分類已移除');
      if (selectedCategory === name) selectedCategory = '全部';
      loadChannels();
    })
    .catch(e => showToast('刪除失敗: ' + e));
  }

  function autoCategorizeChannels() {
    fetch('/api/channels/auto_categorize', { method: 'POST', body: '{}' })
      .then(r => r.json())
      .then(data => {
        showToast(data.message || '智慧分類完成');
        loadChannels();
      })
      .catch(e => showToast('智慧分類失敗: ' + e));
  }

  function renderCategoryTabs() {
    const tabsEl = document.getElementById('webCategoryTabs');
    if (!tabsEl) return;
    const allTags = ['全部', ...allCategoryNames];
    allChannels.forEach(ch => {
      parseCategoryTags(ch.category).forEach(tag => {
        if (!allTags.some(t => t.toLowerCase() === tag.toLowerCase())) {
          allTags.push(tag);
        }
      });
    });

    let html = '';
    allTags.forEach((cat, idx) => {
      const count = cat === '全部'
        ? allChannels.length
        : allChannels.filter(ch => parseCategoryTags(ch.category).some(t => t.toLowerCase() === cat.toLowerCase())).length;
      const activeCls = (cat === selectedCategory) ? ' active' : '';
      html += '<span class="cat-pill' + activeCls + '" data-cat-idx="' + idx + '" onclick="selectCategoryByName(this.getAttribute(\'data-cat\'))" data-cat="' + escapeHtml(cat) + '">' + escapeHtml(cat) + ' (' + count + ')</span>';
    });
    tabsEl.innerHTML = html;
  }

  function selectCategoryByName(cat) {
    selectedCategory = cat || '全部';
    renderCategoryTabs();
    renderChannelList();
  }

  function loadChannels(anchorUid, anchorTop) {
    fetch('/api/channels')
      .then(r => r.json())
      .then(channels => {
        allChannels = channels || [];
        document.getElementById('channelCount').innerText = allChannels.length;
        loadCategories();
        renderChannelList();
        renderCleanupTab();
        if (anchorUid) {
          const anchoredEl = document.querySelector('#channelListContainer .channel-item[data-uid="' + CSS.escape(anchorUid) + '"]');
          if (anchoredEl) {
            if (typeof anchorTop === 'number') {
              const newTop = anchoredEl.getBoundingClientRect().top;
              window.scrollBy(0, newTop - anchorTop);
            }
            anchoredEl.style.background = '#1e3a8a';
            setTimeout(() => { anchoredEl.style.background = ''; }, 900);
          }
        }
      })
      .catch(e => {
        document.getElementById('channelListContainer').innerText = '載入頻道失敗: ' + e;
      });
  }

  function toggleBatchEditMode() {
    batchEditMode = !batchEditMode;
    const toolbar = document.getElementById('batchEditToolbar');
    const btn = document.getElementById('btnToggleBatchEdit');
    if (batchEditMode) {
      batchDrafts = allChannels.map((ch, idx) => ({
        index: ch.index,
        uid: ch.uid || ('idx:' + ch.index),
        rank: idx,
        name: ch.name || '',
        logo: ch.logo || '',
        category: ch.category || '',
        isHidden: !!ch.isHidden,
        url: ch.url || ''
      }));
      toolbar.style.display = 'flex';
      btn.innerText = '✖ 結束批次匯編';
      btn.style.background = '#475569';
    } else {
      toolbar.style.display = 'none';
      btn.innerText = '📝 批次匯編頻道與分類';
      btn.style.background = '#6366f1';
    }
    renderChannelList();
  }

  function stepBatchRank(uid, delta) {
    const target = batchDrafts.find(d => d.uid === uid);
    if (!target) return;
    setBatchRank(uid, target.rank + delta);
  }

  function setBatchRank(uid, rawRank) {
    const n = batchDrafts.length;
    const target = batchDrafts.find(d => d.uid === uid);
    if (!target || n === 0) return;
    const newRank = Math.max(0, Math.min(n - 1, parseInt(rawRank, 10) || 0));
    const oldRank = target.rank;
    if (newRank === oldRank) {
      renderChannelList();
      return;
    }
    // 該頻道畫面位置不動，只變動目標排序號，其餘頻道自動上下順移
    batchDrafts.forEach(d => {
      if (d.uid === uid) {
        d.rank = newRank;
      } else if (newRank < oldRank && d.rank >= newRank && d.rank < oldRank) {
        d.rank += 1;
      } else if (newRank > oldRank && d.rank > oldRank && d.rank <= newRank) {
        d.rank -= 1;
      }
    });
    renderChannelList();
  }

  function toggleBatchDraftCategory(uid, cat) {
    const d = batchDrafts.find(item => item.uid === uid);
    if (!d) return;
    const tags = parseCategoryTags(d.category);
    const idx = tags.findIndex(t => t.toLowerCase() === cat.toLowerCase());
    if (idx >= 0) tags.splice(idx, 1);
    else tags.push(cat);
    d.category = tags.join(',');
    renderChannelList();
  }

  function saveBatchEdits() {
    const payload = batchDrafts.map(d => ({
      index: d.index,
      rank: d.rank,
      name: d.name.trim(),
      logo: d.logo.trim(),
      category: d.category.trim(),
      isHidden: !!d.isHidden
    }));
    fetch('/api/channels/batch_update', {
      method: 'POST',
      body: JSON.stringify({ channels: payload })
    })
    .then(r => r.json())
    .then(data => {
      if (data.status === 'ok') {
        showToast(data.message || '批次匯編儲存成功！');
        batchEditMode = false;
        document.getElementById('batchEditToolbar').style.display = 'none';
        document.getElementById('btnToggleBatchEdit').innerText = '📝 批次匯編頻道與分類';
        document.getElementById('btnToggleBatchEdit').style.background = '#6366f1';
        loadChannels();
      } else {
        alert('儲存失敗: ' + (data.message || '未知錯誤'));
      }
    })
    .catch(e => showToast('儲存失敗: ' + e));
  }

  function renderChannelList() {
    const c = document.getElementById('channelListContainer');
    if (batchEditMode) {
      const visibleDrafts = batchDrafts.filter(d => {
        if (selectedCategory === '全部') return true;
        return parseCategoryTags(d.category).some(t => t.toLowerCase() === selectedCategory.toLowerCase());
      });
      if (visibleDrafts.length === 0) {
        c.innerHTML = '<div style="color:var(--text-sub); text-align:center; padding:20px;">此分類尚無頻道資料</div>';
        return;
      }
      let bHtml = '';
      visibleDrafts.forEach(d => {
        const uidAttr = escapeHtml(d.uid);
        let catChips = '';
        allCategoryNames.forEach(cat => {
          const active = parseCategoryTags(d.category).some(t => t.toLowerCase() === cat.toLowerCase());
          catChips += '<span class="quick-chip" style="' + (active ? 'background:#2563eb; color:#fff; border-color:#60a5fa;' : '') + '" data-uid="' + uidAttr + '" data-cat="' + escapeHtml(cat) + '" onclick="toggleBatchDraftCategory(this.getAttribute(\'data-uid\'), this.getAttribute(\'data-cat\'))">' + escapeHtml(cat) + '</span> ';
        });
        bHtml +=
          '<div class="channel-item" style="flex-direction:column; align-items:stretch; background:#0f172a; border:1px solid #232f48; margin-bottom:10px;" data-uid="' + uidAttr + '">' +
            '<div style="display:flex; gap:8px; align-items:center; flex-wrap:wrap; margin-bottom:8px;">' +
              '<span style="font-size:0.8rem; color:#93c5fd; font-weight:bold;">序號</span>' +
              '<button type="button" class="btn btn-sm" style="background:#1e293b; border:1px solid #334155;" data-uid="' + uidAttr + '" onclick="stepBatchRank(this.getAttribute(\'data-uid\'), -1)">-1</button>' +
              '<input type="number" min="0" max="' + (batchDrafts.length - 1) + '" value="' + d.rank + '" style="width:72px; margin-bottom:0; text-align:center; padding:6px;" data-uid="' + uidAttr + '" onchange="setBatchRank(this.getAttribute(\'data-uid\'), this.value)">' +
              '<button type="button" class="btn btn-sm" style="background:#1e293b; border:1px solid #334155;" data-uid="' + uidAttr + '" onclick="stepBatchRank(this.getAttribute(\'data-uid\'), 1)">+1</button>' +
              '<input type="text" value="' + escapeHtml(d.name) + '" placeholder="頻道名稱" style="flex:1; min-width:160px; margin-bottom:0; padding:7px 10px;" data-uid="' + uidAttr + '" oninput="const x=batchDrafts.find(i=>i.uid===this.getAttribute(\'data-uid\')); if(x) x.name=this.value;">' +
              '<label style="display:inline-flex; align-items:center; gap:4px; margin:0; font-size:0.8rem; cursor:pointer;"><input type="checkbox" ' + (d.isHidden ? 'checked' : '') + ' data-uid="' + uidAttr + '" onchange="const x=batchDrafts.find(i=>i.uid===this.getAttribute(\'data-uid\')); if(x) x.isHidden=this.checked;"> 隱藏</label>' +
            '</div>' +
            '<div style="display:flex; gap:8px; flex-wrap:wrap; margin-bottom:6px;">' +
              '<input type="text" value="' + escapeHtml(d.category) + '" placeholder="分類標籤(逗號分隔)" style="flex:1; min-width:160px; margin-bottom:0; padding:6px 10px; font-size:0.85rem;" data-uid="' + uidAttr + '" oninput="const x=batchDrafts.find(i=>i.uid===this.getAttribute(\'data-uid\')); if(x) x.category=this.value;">' +
              '<input type="text" value="' + escapeHtml(d.logo) + '" placeholder="台標 Logo URL 或 res:news" style="flex:1; min-width:160px; margin-bottom:0; padding:6px 10px; font-size:0.85rem;" data-uid="' + uidAttr + '" oninput="const x=batchDrafts.find(i=>i.uid===this.getAttribute(\'data-uid\')); if(x) x.logo=this.value;">' +
            '</div>' +
            '<div style="display:flex; gap:5px; flex-wrap:wrap;">' + catChips + '</div>' +
          '</div>';
      });
      c.innerHTML = bHtml;
      return;
    }

    const visible = allChannels.filter(ch => {
      if (selectedCategory === '全部') return true;
      return parseCategoryTags(ch.category).some(t => t.toLowerCase() === selectedCategory.toLowerCase());
    });

    if (visible.length === 0) {
      c.innerHTML = '<div style="color:var(--text-sub); text-align:center; padding:20px;">此分類尚無頻道資料</div>';
      return;
    }

    let html = '';
    visible.forEach(ch => {
      const safeName = escapeHtml(ch.name);
      const safeUrl = escapeHtml(ch.url);
      const uidAttr = escapeHtml(ch.uid || ('idx:' + ch.index));
      const hiddenTag = ch.isHidden ? '<span style="color:#ef4444; font-size:0.75rem;">(隱藏中)</span>' : '';
      const pinTag = ch.index < 5 ? '<span class="pin-badge">⭐ 前5快播</span>' : '';
      const tags = parseCategoryTags(ch.category);
      const isFav = tags.some(t => t === '自訂喜愛');
      const tagsHtml = tags.map(t => '<span class="tag-chip">' + escapeHtml(t) + '</span>').join('');
      const logoHtml = buildLogoHtml(ch);

      html +=
        '<div class="channel-item" draggable="true" data-index="' + ch.index + '" data-uid="' + uidAttr + '">' +
          '<div class="channel-main">' +
            '<span class="drag-handle" title="按住拖曳調整順序">☰</span>' +
            logoHtml +
            '<div class="channel-meta">' +
              '<div class="channel-title">' + ch.index + '. ' + safeName + ' ' + pinTag + ' ' + hiddenTag + '</div>' +
              (tagsHtml ? '<div>' + tagsHtml + '</div>' : '') +
              '<div class="channel-url">' + safeUrl + '</div>' +
            '</div>' +
          '</div>' +
          '<div class="channel-actions">' +
            '<button class="btn btn-sm" style="background:#1e293b; border:1px solid #334155;" title="上移(畫面鎖定本台)" onclick="moveChannel(' + ch.index + ', -1)">▲</button>' +
            '<button class="btn btn-sm" style="background:#1e293b; border:1px solid #334155;" title="下移(畫面鎖定本台)" onclick="moveChannel(' + ch.index + ', 1)">▼</button>' +
            '<button class="btn btn-sm" style="background:' + (isFav ? '#b45309' : '#334155') + ';" title="喜愛標籤" onclick="toggleFavorite(' + ch.index + ')">' + (isFav ? '⭐' : '☆') + '</button>' +
            '<button class="btn btn-sm" style="background:#0284c7;" onclick="openEditModal(' + ch.index + ')">✏️ 編輯</button>' +
            '<button class="btn btn-sm btn-accent" onclick="playChannel(' + ch.index + ')">▶ 播放</button>' +
            '<button class="btn btn-sm" style="background:#334155;" onclick="toggleHidden(' + ch.index + ')">' + (ch.isHidden ? '👁 顯示' : '🚫 隱藏') + '</button>' +
          '</div>' +
        '</div>';
    });
    c.innerHTML = html;
    attachDragHandlers();
  }

  function attachDragHandlers() {
    const items = document.querySelectorAll('#channelListContainer .channel-item');
    items.forEach(item => {
      item.addEventListener('dragstart', e => {
        dragSourceIndex = parseInt(item.getAttribute('data-index'), 10);
        item.classList.add('dragging');
        if (e.dataTransfer) {
          e.dataTransfer.effectAllowed = 'move';
          e.dataTransfer.setData('text/plain', String(dragSourceIndex));
        }
      });
      item.addEventListener('dragover', e => {
        e.preventDefault();
        item.classList.add('drag-over');
      });
      item.addEventListener('dragleave', () => {
        item.classList.remove('drag-over');
      });
      item.addEventListener('drop', e => {
        e.preventDefault();
        item.classList.remove('drag-over');
        const targetIndex = parseInt(item.getAttribute('data-index'), 10);
        if (dragSourceIndex !== null && dragSourceIndex !== targetIndex) {
          reorderChannels(dragSourceIndex, targetIndex);
        }
        dragSourceIndex = null;
      });
      item.addEventListener('dragend', () => {
        item.classList.remove('dragging');
        document.querySelectorAll('.channel-item.drag-over').forEach(el => el.classList.remove('drag-over'));
      });

      const handle = item.querySelector('.drag-handle');
      if (handle) {
        handle.addEventListener('touchstart', () => {
          touchDragIndex = parseInt(item.getAttribute('data-index'), 10);
          item.classList.add('dragging');
        }, { passive: true });
        handle.addEventListener('touchmove', e => {
          if (touchDragIndex === null) return;
          e.preventDefault();
          const touch = e.touches[0];
          const overEl = document.elementFromPoint(touch.clientX, touch.clientY);
          const overItem = overEl ? overEl.closest('.channel-item') : null;
          document.querySelectorAll('.channel-item.drag-over').forEach(el => el.classList.remove('drag-over'));
          if (overItem && overItem !== item) {
            overItem.classList.add('drag-over');
          }
        }, { passive: false });
        handle.addEventListener('touchend', e => {
          item.classList.remove('dragging');
          const overItem = document.querySelector('#channelListContainer .channel-item.drag-over');
          document.querySelectorAll('.channel-item.drag-over').forEach(el => el.classList.remove('drag-over'));
          if (overItem && touchDragIndex !== null) {
            const targetIndex = parseInt(overItem.getAttribute('data-index'), 10);
            if (targetIndex !== touchDragIndex) {
              reorderChannels(touchDragIndex, targetIndex);
            }
          }
          touchDragIndex = null;
        });
      }
    });
  }

  function moveChannel(fromIndex, delta) {
    const toIndex = fromIndex + delta;
    if (toIndex < 0 || toIndex >= allChannels.length) return;
    reorderChannels(fromIndex, toIndex);
  }

  function reorderChannels(fromIndex, toIndex) {
    if (fromIndex < 0 || toIndex < 0 || fromIndex >= allChannels.length || toIndex >= allChannels.length) return;
    const movedCh = allChannels[fromIndex];
    const anchorUid = movedCh ? (movedCh.uid || ('idx:' + movedCh.index)) : null;
    const rowEl = anchorUid ? document.querySelector('#channelListContainer .channel-item[data-uid="' + CSS.escape(anchorUid) + '"]') : null;
    const anchorTop = rowEl ? rowEl.getBoundingClientRect().top : null;

    const order = allChannels.map(ch => ch.index);
    const [moved] = order.splice(fromIndex, 1);
    order.splice(toIndex, 0, moved);

    fetch('/api/channels/reorder', {
      method: 'POST',
      body: JSON.stringify({ order: order })
    })
    .then(r => r.json())
    .then(data => {
      if (data.status === 'ok') {
        showToast(data.message || '順序已更新！');
        loadChannels(anchorUid, anchorTop);
      } else {
        showToast('排序失敗: ' + (data.message || '未知錯誤'));
      }
    })
    .catch(e => showToast('排序失敗: ' + e));
  }

  function toggleFavorite(index) {
    fetch('/api/channel/toggle_favorite', {
      method: 'POST',
      body: JSON.stringify({ index: index })
    })
    .then(r => r.json())
    .then(data => {
      showToast(data.message || '已更新喜愛標籤');
      loadChannels();
    })
    .catch(e => showToast('操作失敗: ' + e));
  }

  function openEditModal(index) {
    const ch = allChannels.find(item => item.index === index);
    if (!ch) return;
    document.getElementById('editIndex').value = ch.index;
    document.getElementById('editNewIndex').value = ch.index;
    document.getElementById('editNewIndex').max = Math.max(0, allChannels.length - 1);
    document.getElementById('editMaxRank').innerText = Math.max(0, allChannels.length - 1);
    document.getElementById('editChannelNumLabel').innerText = 'CH ' + ch.index;
    document.getElementById('editName').value = ch.name || '';
    document.getElementById('editUrl').value = ch.url || '';
    document.getElementById('editLogo').value = ch.logo || '';
    document.getElementById('editCategory').value = ch.category || '';
    document.getElementById('editFormat').value = ch.format || '';
    document.getElementById('editVolume').value = ch.volume !== undefined ? ch.volume : '';
    document.getElementById('editHeader').value = ch.header || '';
    renderQuickCategoryChips('editCategoryChips', 'editCategory');
    document.getElementById('editChannelModal').classList.add('open');
  }

  function stepEditRank(delta) {
    const el = document.getElementById('editNewIndex');
    const maxRank = Math.max(0, allChannels.length - 1);
    const cur = parseInt(el.value, 10) || 0;
    el.value = Math.max(0, Math.min(maxRank, cur + delta));
  }

  function closeEditModal() {
    document.getElementById('editChannelModal').classList.remove('open');
  }

  function saveChannelEdit() {
    const index = parseInt(document.getElementById('editIndex').value, 10);
    const newIndexRaw = parseInt(document.getElementById('editNewIndex').value, 10);
    const newIndex = isNaN(newIndexRaw) ? index : Math.max(0, Math.min(allChannels.length - 1, newIndexRaw));
    const name = document.getElementById('editName').value.trim();
    const url = document.getElementById('editUrl').value.trim();
    const logo = document.getElementById('editLogo').value.trim();
    const category = document.getElementById('editCategory').value.trim();
    const format = document.getElementById('editFormat').value.trim();
    const volume = document.getElementById('editVolume').value.trim();
    const header = document.getElementById('editHeader').value.trim();

    if (!name || !url) {
      alert('頻道名稱與串流網址不可為空');
      return;
    }

    const ch = allChannels.find(item => item.index === index);
    const anchorUid = ch ? (ch.uid || ('idx:' + ch.index)) : null;

    fetch('/api/channel/update', {
      method: 'POST',
      body: JSON.stringify({ index, newIndex, name, url, logo, category, format, volume, header })
    })
    .then(r => r.json())
    .then(data => {
      if (data.status === 'ok') {
        showToast(data.message || '更新成功！');
        closeEditModal();
        loadChannels(anchorUid);
      } else {
        alert('更新失敗: ' + (data.message || '未知錯誤'));
      }
    })
    .catch(e => showToast('更新失敗: ' + e));
  }

  function escapeHtml(str) {
    if (!str) return '';
    return str.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;").replace(/'/g, "&#039;");
  }

  function playChannel(index) {
    fetch('/api/channel/play', {
      method: 'POST',
      body: JSON.stringify({ index: index })
    })
    .then(r => r.json())
    .then(data => showToast(data.message || '指令已送出'))
    .catch(e => showToast('播放失敗: ' + e));
  }

  function toggleHidden(index) {
    fetch('/api/channel/toggle_hidden', {
      method: 'POST',
      body: JSON.stringify({ index: index })
    })
    .then(r => r.json())
    .then(data => {
      showToast(data.message || '狀態已切換');
      loadChannels();
    })
    .catch(e => showToast('切換失敗: ' + e));
  }

  let resolveTimer = null;

  function isYouTubeUrlJs(url) {
    if (!url) return false;
    try {
      const u = new URL(url.trim());
      const h = u.hostname.toLowerCase();
      return h === 'youtu.be' || h === 'youtube.com' || h.endsWith('.youtube.com') || h === 'youtube-nocookie.com';
    } catch (e) {
      return false;
    }
  }

  function scheduleAutoResolveYouTubeName() {
    clearTimeout(resolveTimer);
    resolveTimer = setTimeout(() => autoResolveYouTubeName(false), 550);
  }

  function autoResolveYouTubeName(force) {
    const nameEl = document.getElementById('addName');
    const urlEl = document.getElementById('addUrl');
    const hintEl = document.getElementById('addNameHint');
    const url = urlEl.value.trim();
    if (!isYouTubeUrlJs(url)) return;
    if (!force && nameEl.value.trim() !== '') return;

    if (hintEl) hintEl.innerText = '🔍 正在自動判讀 YouTube 名稱...';
    fetch('/api/youtube/resolve?url=' + encodeURIComponent(url))
      .then(r => r.json())
      .then(data => {
        if (data.status === 'ok' && data.suggestedName) {
          if (force || nameEl.value.trim() === '') {
            nameEl.value = data.suggestedName;
          }
          if (hintEl) hintEl.innerText = '✅ 已自動判讀名稱：' + data.suggestedName;
        } else {
          if (hintEl) hintEl.innerText = force ? ('⚠️ ' + (data.message || '無法取得名稱')) : '';
        }
      })
      .catch(() => {
        if (hintEl) hintEl.innerText = '';
      });
  }

  function addNewChannel() {
    const name = document.getElementById('addName').value.trim();
    const url = document.getElementById('addUrl').value.trim();
    const logo = document.getElementById('addLogo').value.trim();
    const category = document.getElementById('addCategory').value.trim();
    const format = document.getElementById('addFormat').value.trim();
    const volume = document.getElementById('addVolume').value.trim();
    const header = document.getElementById('addHeader').value.trim();
    const isWebView = document.getElementById('addIsWebView').checked;

    if (!url) {
      alert('請填寫串流網址');
      return;
    }
    if (!name && !isYouTubeUrlJs(url)) {
      alert('非 YouTube 網址請填寫頻道名稱');
      return;
    }
    if (!name && isYouTubeUrlJs(url)) {
      showToast('正在自動判讀 YouTube 頻道名稱並新增...');
    }

    fetch('/api/channel/add', {
      method: 'POST',
      body: JSON.stringify({ name, url, logo, category, format, volume, header, isWebView })
    })
    .then(r => r.json())
    .then(data => {
      if (data.status === 'ok') {
        showToast(data.message || '頻道新增成功！');
        document.getElementById('addName').value = '';
        document.getElementById('addUrl').value = '';
        document.getElementById('addLogo').value = '';
        document.getElementById('addCategory').value = '';
        const hintEl = document.getElementById('addNameHint');
        if (hintEl) hintEl.innerText = '';
        loadChannels();
      } else {
        showToast('新增失敗: ' + (data.message || '未知錯誤'));
      }
    })
    .catch(e => showToast('新增失敗: ' + e));
  }

  function loadConfigContent() {
    fetch('/api/config')
      .then(r => r.text())
      .then(t => {
        try {
          const parsed = JSON.parse(t);
          document.getElementById('configContent').value = JSON.stringify(parsed, null, 2);
        } catch(e) {
          document.getElementById('configContent').value = t;
        }
      })
      .catch(e => showToast('載入失敗: ' + e));
  }

  function saveConfigContent() {
    const content = document.getElementById('configContent').value.trim();
    try {
      JSON.parse(content);
    } catch(e) {
      alert('JSON 格式錯誤，請檢查語法後再儲存：\n' + e.message);
      return;
    }
    fetch('/api/config', {
      method: 'POST',
      body: content
    })
    .then(r => r.json())
    .then(data => showToast(data.message || '儲存成功！'))
    .catch(e => showToast('儲存失敗: ' + e));
  }

  function uploadConfigFile(input) {
    if (!input.files || input.files.length === 0) return;
    const file = input.files[0];
    const reader = new FileReader();
    reader.onload = function(e) {
      const text = e.target.result;
      try {
        const parsed = JSON.parse(text);
        document.getElementById('configContent').value = JSON.stringify(parsed, null, 2);
        showToast('已載入檔案，請檢視後點擊「儲存」按鈕！');
      } catch(err) {
        alert('上傳檔案非有效 JSON 格式：' + err.message);
      }
    };
    reader.readAsText(file);
  }

  function loadCookiesContent() {
    fetch('/api/cookies')
      .then(r => r.text())
      .then(t => document.getElementById('cookiesContent').value = t)
      .catch(e => showToast('載入 Cookies 失敗: ' + e));
  }

  function saveCookiesContent() {
    const text = document.getElementById('cookiesContent').value;
    fetch('/api/cookies', {
      method: 'POST',
      body: text
    })
    .then(r => r.json())
    .then(data => showToast(data.message || 'Cookies 儲存成功！'))
    .catch(e => showToast('儲存失敗: ' + e));
  }

  function uploadCookiesFile(input) {
    if (!input.files || input.files.length === 0) return;
    const reader = new FileReader();
    reader.onload = function(e) {
      document.getElementById('cookiesContent').value = e.target.result;
      showToast('已讀取 cookies 檔案，請點擊「儲存」套用');
    };
    reader.readAsText(input.files[0]);
  }

  function togglePasteImportBox() {
    const box = document.getElementById('pasteImportBox');
    box.style.display = box.style.display === 'none' ? 'block' : 'none';
  }

  function handleBackupFileSelect(input) {
    if (!input.files || input.files.length === 0) return;
    const file = input.files[0];
    const reader = new FileReader();
    reader.onload = function(e) {
      processChannelImport(e.target.result);
      input.value = '';
    };
    reader.readAsText(file);
  }

  function submitPasteImport() {
    const text = document.getElementById('pasteImportContent').value.trim();
    if (!text) {
      alert('請先貼上欲匯入的 JSON 內容！');
      return;
    }
    processChannelImport(text);
  }

  function processChannelImport(jsonText) {
    try {
      const parsed = JSON.parse(jsonText);
      let count = 0;
      if (Array.isArray(parsed)) {
        count = parsed.length;
      } else if (parsed.channelList && Array.isArray(parsed.channelList)) {
        count = parsed.channelList.length;
      } else if (parsed.newChannelArray && Array.isArray(parsed.newChannelArray)) {
        count = parsed.newChannelArray.length;
      }
      if (!confirm('偵測到約 ' + count + ' 個頻道資料，是否確認匯入並即時同步至電視？')) {
        return;
      }
    } catch(err) {
      alert('JSON 格式錯誤，無法解析：' + err.message);
      return;
    }

    const statusBox = document.getElementById('importStatusBox');
    statusBox.style.display = 'block';
    statusBox.style.background = '#1e3a8a';
    statusBox.style.color = '#93c5fd';
    statusBox.innerText = '正在匯入頻道至電視中，請稍候...';

    fetch('/api/channels/import', {
      method: 'POST',
      body: jsonText
    })
    .then(r => r.json())
    .then(data => {
      if (data.status === 'ok') {
        statusBox.style.background = '#064e3b';
        statusBox.style.color = '#6ee7b7';
        statusBox.innerText = '✅ ' + (data.message || '頻道匯入成功！');
        showToast(data.message || '頻道匯入成功！');
        loadChannels();
        const pasteBox = document.getElementById('pasteImportBox');
        if (pasteBox) pasteBox.style.display = 'none';
      } else {
        statusBox.style.background = '#7f1d1d';
        statusBox.style.color = '#fca5a5';
        statusBox.innerText = '❌ 匯入失敗: ' + (data.message || '未知錯誤');
      }
    })
    .catch(err => {
      statusBox.style.background = '#7f1d1d';
      statusBox.style.color = '#fca5a5';
      statusBox.innerText = '❌ 匯入連線失敗: ' + err;
    });
  }

  function loadOnlineFeedConfig() {
    fetch('/api/online_feed')
      .then(r => r.json())
      .then(data => {
        if (data && data.status === 'ok') {
          const urlEl = document.getElementById('onlineFeedUrlInput');
          const autoEl = document.getElementById('onlineFeedAutoSyncInput');
          if (urlEl) urlEl.value = data.url || '';
          if (autoEl) autoEl.checked = !!data.autoSync;
        }
      })
      .catch(e => console.error('Load online feed config error', e));
  }

  function saveOnlineFeedConfig() {
    const url = (document.getElementById('onlineFeedUrlInput')?.value || '').trim();
    const autoSync = !!document.getElementById('onlineFeedAutoSyncInput')?.checked;
    const statusEl = document.getElementById('onlineFeedStatus');
    fetch('/api/online_feed', {
      method: 'POST',
      body: JSON.stringify({ url, autoSync, action: 'save' })
    })
    .then(r => r.json())
    .then(data => {
      if (data.status === 'ok') {
        if (statusEl) {
          statusEl.style.color = '#6ee7b7';
          statusEl.innerText = data.message || '✅ 設定已儲存';
        }
        showToast(data.message || '已儲存線上收藏設定');
      } else {
        if (statusEl) {
          statusEl.style.color = '#fca5a5';
          statusEl.innerText = '❌ ' + (data.message || '儲存失敗');
        }
        alert(data.message || '儲存失敗');
      }
    })
    .catch(err => showToast('❌ 儲存失敗: ' + err));
  }

  function syncOnlineFeedNow() {
    const url = (document.getElementById('onlineFeedUrlInput')?.value || '').trim();
    const autoSync = !!document.getElementById('onlineFeedAutoSyncInput')?.checked;
    const statusEl = document.getElementById('onlineFeedStatus');
    if (!url) {
      alert('請先填入 Secret Gist 網址、Gist ID 或 JSON/CSV 網址！');
      return;
    }
    if (statusEl) {
      statusEl.style.color = '#93c5fd';
      statusEl.innerText = '⏳ 正在連線下載並合併新頻道...';
    }
    fetch('/api/online_feed', {
      method: 'POST',
      body: JSON.stringify({ url, autoSync, action: 'sync' })
    })
    .then(r => r.json())
    .then(data => {
      if (data.status === 'ok') {
        if (statusEl) {
          statusEl.style.color = '#6ee7b7';
          statusEl.innerText = data.message || '☁️ 同步完成！';
        }
        showToast(data.message || '☁️ 線上同步完成');
        loadChannels();
        loadCategories();
      } else {
        if (statusEl) {
          statusEl.style.color = '#fca5a5';
          statusEl.innerText = '❌ ' + (data.message || '同步失敗');
        }
        alert(data.message || '同步失敗');
      }
    })
    .catch(err => {
      if (statusEl) {
        statusEl.style.color = '#fca5a5';
        statusEl.innerText = '❌ 同步連線失敗: ' + err;
      }
      showToast('❌ 同步連線失敗: ' + err);
    });
  }

  let cleanupFilter = 'all';

  function setCleanupFilter(filterName) {
    cleanupFilter = filterName || 'all';
    document.querySelectorAll('#cleanupFilterPills .cat-pill').forEach(el => {
      el.classList.toggle('active', el.getAttribute('data-filter') === cleanupFilter);
    });
    renderCleanupTab();
  }

  function renderCleanupTab() {
    const summaryEl = document.getElementById('cleanupSummaryRow');
    const listEl = document.getElementById('cleanupListContainer');
    if (!summaryEl || !listEl) return;

    const total = allChannels.length;
    const onlineCnt = allChannels.filter(c => c.source === 'online').length;
    const dupVisibleCnt = allChannels.filter(c => c.duplicateOf >= 0 && !c.isHidden).length;
    const watchedVisibleCnt = allChannels.filter(c => c.isWatched && !c.isHidden).length;
    const hiddenCnt = allChannels.filter(c => c.isHidden).length;

    summaryEl.innerHTML =
      '<div style="background:#0f172a;border:1px solid #1e293b;border-radius:8px;padding:10px;"><div style="font-size:0.75rem;color:#94a3b8;">總頻道數</div><div style="font-size:1.25rem;font-weight:700;">' + total + '</div></div>' +
      '<div style="background:#0f172a;border:1px solid #1e293b;border-radius:8px;padding:10px;"><div style="font-size:0.75rem;color:#93c5fd;">☁️ 線上擴充</div><div style="font-size:1.25rem;font-weight:700;color:#60a5fa;">' + onlineCnt + '</div></div>' +
      '<div style="background:#0f172a;border:1px solid #78350f;border-radius:8px;padding:10px;"><div style="font-size:0.75rem;color:#fcd34d;">🔁 未隱藏重複</div><div style="font-size:1.25rem;font-weight:700;color:#fbbf24;">' + dupVisibleCnt + '</div></div>' +
      '<div style="background:#0f172a;border:1px solid #4c1d95;border-radius:8px;padding:10px;"><div style="font-size:0.75rem;color:#ddd6fe;">✔ 未隱藏已看</div><div style="font-size:1.25rem;font-weight:700;color:#c084fc;">' + watchedVisibleCnt + '</div></div>' +
      '<div style="background:#0f172a;border:1px solid #334155;border-radius:8px;padding:10px;"><div style="font-size:0.75rem;color:#94a3b8;">🙈 已隱藏</div><div style="font-size:1.25rem;font-weight:700;color:#94a3b8;">' + hiddenCnt + '</div></div>';

    const query = (document.getElementById('cleanupSearchInput')?.value || '').trim().toLowerCase();
    const filtered = allChannels.filter(c => {
      if (cleanupFilter === 'duplicates' && !(c.duplicateOf >= 0)) return false;
      if (cleanupFilter === 'watched' && !c.isWatched) return false;
      if (cleanupFilter === 'online' && c.source !== 'online') return false;
      if (cleanupFilter === 'hidden' && !c.isHidden) return false;
      if (query) {
        const hay = ((c.name || '') + ' ' + (c.url || '') + ' ' + (c.canonicalKey || '')).toLowerCase();
        if (!hay.includes(query)) return false;
      }
      return true;
    });

    if (filtered.length === 0) {
      listEl.innerHTML = '<div style="padding:20px; text-align:center; color:#94a3b8;">目前篩選條件下無符合項目</div>';
      return;
    }

    let html = '';
    filtered.forEach(ch => {
      const badges = [];
      if (ch.source === 'online') badges.push('<span class="tag-chip" style="border-color:#0284c7;color:#7dd3fc;">☁️ 線上</span>');
      if (ch.duplicateOf >= 0) badges.push('<span class="tag-chip" style="background:#78350f;border-color:#d97706;color:#fef3c7;">🔁 重複於 #' + ch.duplicateOf + '</span>');
      if (ch.isWatched) badges.push('<span class="tag-chip" style="background:#4c1d95;border-color:#8b5cf6;color:#ede9fe;">✔ 已看過</span>');
      if (ch.isHidden) badges.push('<span class="tag-chip" style="background:#334155;color:#cbd5e1;">🙈 已隱藏</span>');

      html += '<div class="channel-item" style="' + (ch.isHidden ? 'opacity:0.65;' : '') + '">' +
        '<div class="channel-main">' +
          buildLogoBadgeHtml(ch) +
          '<div class="channel-meta">' +
            '<div class="channel-title">' + ch.index + '. ' + escapeHtml(ch.name) + ' ' + badges.join(' ') + '</div>' +
            '<div class="channel-url">' + escapeHtml(ch.url) + (ch.canonicalKey && ch.canonicalKey !== ch.url ? ' <span style="color:#60a5fa;">[' + escapeHtml(ch.canonicalKey) + ']</span>' : '') + '</div>' +
          '</div>' +
        '</div>' +
        '<div class="channel-actions">' +
          '<button class="btn btn-sm" style="background:' + (ch.isWatched ? '#6d28d9' : '#1e293b') + ';" onclick="toggleWatched(' + ch.index + ')">' + (ch.isWatched ? '已看' : '未看') + '</button>' +
          '<button class="btn btn-sm" style="background:' + (ch.isHidden ? '#059669' : '#475569') + ';" onclick="toggleHidden(' + ch.index + ')">' + (ch.isHidden ? '👁️ 恢復顯示' : '🙈 隱藏') + '</button>' +
          '<button class="btn btn-sm" onclick="playChannel(' + ch.index + ')">▶ 播放</button>' +
        '</div>' +
      '</div>';
    });
    listEl.innerHTML = html;
  }

  function toggleWatched(idx) {
    fetch('/api/channel/toggle_watched', {
      method: 'POST',
      body: JSON.stringify({ index: idx })
    })
    .then(r => r.json())
    .then(data => {
      showToast(data.message || '已更新觀看狀態');
      loadChannels();
    })
    .catch(e => showToast('更新失敗: ' + e));
  }

  function runCleanupBatch(mode) {
    const confirmMsg = mode === 'hide_duplicates'
      ? '將自動比對相同網址與相同 YouTube 影片，保留排序最前面那一台，並將其餘重複項目設為隱藏（可隨時恢復），確定執行嗎？'
      : '將把所有「✔ 已看過」的頻道設為隱藏（可隨時在總整理或 Web 後台恢復），確定執行嗎？';
    if (!confirm(confirmMsg)) return;
    fetch('/api/channels/cleanup', {
      method: 'POST',
      body: JSON.stringify({ mode })
    })
    .then(r => r.json())
    .then(data => {
      if (data.status === 'ok') {
        showToast(data.message || '整理完成！');
        loadChannels();
      } else {
        alert(data.message || '整理失敗');
      }
    })
    .catch(e => showToast('整理連線失敗: ' + e));
  }

  // 初始載入
  loadChannels();
  loadYouTubeHistory();
  loadOnlineFeedConfig();
</script>
</body>
</html>
        """.trimIndent()
    }
}
