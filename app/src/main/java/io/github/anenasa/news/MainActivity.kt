package io.github.anenasa.news

import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Rect
import android.media.AudioManager
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import kotlin.math.abs
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResult
import android.view.Gravity
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import io.github.anenasa.news.YtDlp.Companion.create
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import kotlin.system.exitProcess
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class MainActivity : AppCompatActivity() {

    @Volatile
    var channelNum: Int = 0
    var channel: ArrayList<Channel> = ArrayList()
    var channelLengthOfConfig: Int = 0
    var input: String = ""
    var defaultFormat: String = ""
    var defaultVolume: String = ""
    var isShowErrorMessage: Boolean = false
    var enableBackgroundExtract: Boolean = false
    var saveVideoUrl: Boolean = false
    var invertChannelButtons: Boolean = false
    var hideNavigationBar: Boolean = false
    var hideStatusBar: Boolean = false
    var useExternalJS: Boolean = false
    var onlineFeedUrl: String = ""
    var autoSyncOnlineFeed: Boolean = false
    private var hasAutoSyncedFeedOnStartup: Boolean = false
    var channelListLoaded: Boolean = false

    var ytDlp: YtDlp? = null
    val player: ExoPlayer by lazy {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 60_000,
                /* bufferForPlaybackMs = */ 1_000,
                /* bufferForPlaybackAfterRebufferMs = */ 2_500
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(/* backBufferDurationMs = */ 10_000, /* retainBackBufferFromKeyframe = */ false)
            .build()

        ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .build()
    }
    var webView: WebView? = null
    var webViewHelper: WebViewHelper? = null
    val playerView: SurfaceView by lazy { findViewById(R.id.playerView) }
    val textView: TextView by lazy { findViewById(R.id.textView) }
    val textInfo: TextView by lazy { findViewById(R.id.textInfo) }
    val errorMessageView: TextView by lazy { findViewById(R.id.errorMessage) }
    val channelInfoBanner: LinearLayout by lazy { findViewById(R.id.channelInfoBanner) }
    val bannerLogo: ImageView by lazy { findViewById(R.id.bannerLogo) }
    val bannerNumber: TextView by lazy { findViewById(R.id.bannerNumber) }
    val bannerName: TextView by lazy { findViewById(R.id.bannerName) }
    val bannerCategory: TextView by lazy { findViewById(R.id.bannerCategory) }
    val bannerStatus: TextView by lazy { findViewById(R.id.bannerStatus) }
    val vodProgressContainer: LinearLayout by lazy { findViewById(R.id.vodProgressContainer) }
    val vodActionBadge: TextView by lazy { findViewById(R.id.vodActionBadge) }
    val vodChannelTitle: TextView by lazy { findViewById(R.id.vodChannelTitle) }
    val vodSpeedBadge: TextView by lazy { findViewById(R.id.vodSpeedBadge) }
    val vodCurrentTime: TextView by lazy { findViewById(R.id.vodCurrentTime) }
    val vodTotalTime: TextView by lazy { findViewById(R.id.vodTotalTime) }
    val vodProgressBar: ProgressBar by lazy { findViewById(R.id.vodProgressBar) }
    val vodPlayPauseBtn: Button by lazy { findViewById(R.id.vodPlayPauseBtn) }
    val customCategories: ArrayList<String> = ArrayList()
    var hideBannerJob: Job? = null
    var hideVodOverlayJob: Job? = null
    var vodSaveJob: Job? = null
    var vodPlaybackSpeed: Float = VodPlaybackHelper.DEFAULT_VOD_SPEED
    var hasAppliedVodResumeForCurrentPlay: Boolean = false
    @Volatile
    var resetChannelOrderOnNextRead: Boolean = false
    var backgroundExtractJob: Job? = null
    var readChannelListJob: Job? = null
    val okHttpClient: OkHttpClient = MyApplication.okHttpClient
    val json = Json {
        ignoreUnknownKeys = true
        allowComments = true
    }
    val preferences: SharedPreferences by lazy { getSharedPreferences("io.github.cs22study.newsfork620", MODE_PRIVATE) }

    @Volatile
    var isStarted: Boolean = true
    val audioManager: AudioManager by lazy { applicationContext.getSystemService(AUDIO_SERVICE) as AudioManager }
    var errorCount: Int = 0
    var doNotPlayOnStart: Boolean = false

    private val showChannelListLauncher = registerForActivityResult(StartActivityForResult()) { result: ActivityResult? ->
        val data = result?.data
        if (data != null && data.getBooleanExtra("hasEdits", false)) {
            var changed = false
            data.getStringArrayExtra("customCategories")?.let { cats ->
                customCategories.clear()
                customCategories.addAll(cats.filter { it.isNotBlank() }.distinct())
                changed = true
            }
            val modUids = data.getStringArrayExtra("modifiedUids")
            val modCats = data.getStringArrayExtra("modifiedCats")
            if (modUids != null && modCats != null) {
                for (i in modUids.indices) {
                    val uid = modUids[i]
                    val newCat = modCats.getOrNull(i) ?: continue
                    channel.firstOrNull { it.uid == uid }?.let { ch ->
                        ch.category = newCat
                        changed = true
                    }
                }
            }
            data.getStringArrayExtra("hiddenUids")?.forEach { uid ->
                channel.firstOrNull { it.uid == uid }?.let { ch ->
                    ch.isHidden = true
                    changed = true
                }
            }
            @Suppress("DEPRECATION")
            val addedBundles = data.getParcelableArrayListExtra<Bundle>("addedChannels")
            addedBundles?.forEach { b ->
                val cName = b.getString("customName").orEmpty()
                val cUrl = b.getString("customUrl").orEmpty()
                if (cUrl.isNotEmpty() || cName.isNotEmpty()) {
                    val ch = Channel(
                        "",
                        "",
                        defaultFormat,
                        defaultVolume.toFloat(),
                        "",
                        HashMap(),
                        false,
                        isFromConfig = false
                    ).apply {
                        name = cName
                        url = cUrl
                        format = b.getString("customFormat").orEmpty()
                        setVolume(b.getString("customVolume").orEmpty())
                        header = b.getString("customHeader").orEmpty()
                        logo = b.getString("customLogo").orEmpty()
                        category = b.getString("customCategory").orEmpty()
                        isHidden = b.getBoolean("isHidden", false)
                    }
                    channel.add(ch)
                    changed = true
                }
            }
            val reorderedUids = data.getStringArrayExtra("reorderedUids")
            if (reorderedUids != null && reorderedUids.isNotEmpty()) {
                ChannelOrderManager.assignUids(channel)
                val currentUid = channel.getOrNull(channelNum)?.uid
                channel = ChannelOrderManager.applyOrder(channel, reorderedUids.toList())
                if (currentUid != null) {
                    channelNum = channel.indexOfFirst { it.uid == currentUid }.coerceAtLeast(0)
                }
                changed = true
            }
            if (changed) {
                ChannelOrderManager.assignUids(channel)
                saveSettings()
            }
        }
        if (result?.resultCode == RESULT_OK && data != null && data.hasExtra("channelNum")) {
            val targetIdx = data.getIntExtra("channelNum", 0).coerceIn(0, (channel.size - 1).coerceAtLeast(0))
            switchChannel(targetIdx)
        } else {
            play(channelNum)
        }
    }

    private val showChannelInfoLauncher = registerForActivityResult(StartActivityForResult()) { result: ActivityResult? ->
        val data = result?.data
        if (result?.resultCode == RESULT_OK && data != null) {
            if (data.getBooleanExtra("delete", false)) {
                channel.removeAt(channelNum)
                resetChannelNum()
                play(channelNum)
                saveSettings()
                return@registerForActivityResult
            }

            if (data.getBooleanExtra("remove_cache", false)) {
                channel[channelNum].clearVideo()
            }

            // If url or format changes, clear video to extract again
            val urlOld = channel[channelNum].url
            var urlNew = data.getStringExtra("customUrl")?.takeIf { it.isNotEmpty() }
                ?: channel[channelNum].defaultUrl
            val formatOld = channel[channelNum].format
            var formatNew = data.getStringExtra("customFormat")?.takeIf { it.isNotEmpty() }
                ?: channel[channelNum].defaultFormat
            if (urlOld != urlNew || formatOld != formatNew) {
                channel[channelNum].clearVideo()
            }

            channel[channelNum].name = data.getStringExtra("customName").orEmpty()
            channel[channelNum].isHidden = data.getBooleanExtra("isHidden", false)
            channel[channelNum].url = data.getStringExtra("customUrl").orEmpty()
            channel[channelNum].format = data.getStringExtra("customFormat").orEmpty()
            channel[channelNum].setVolume(data.getStringExtra("customVolume").orEmpty())
            channel[channelNum].header = data.getStringExtra("customHeader").orEmpty()
            channel[channelNum].logo = data.getStringExtra("customLogo").orEmpty()
            channel[channelNum].category = data.getStringExtra("customCategory").orEmpty()
            play(channelNum)
            saveSettings()
        } else {
            play(channelNum)
        }
    }

    private val addNewChannelLauncher = registerForActivityResult(StartActivityForResult()) { result: ActivityResult? ->
        val data = result?.data
        if (result?.resultCode == RESULT_OK && data != null && !data.getBooleanExtra("delete", false)) {
            val customName = data.getStringExtra("customName").orEmpty()
            val customUrl = data.getStringExtra("customUrl").orEmpty()
            if (customUrl.isNotEmpty() || customName.isNotEmpty()) {
                val ch = Channel(
                    "",
                    "",
                    defaultFormat,
                    defaultVolume.toFloat(),
                    "",
                    HashMap(),
                    false,
                    isFromConfig = false
                ).apply {
                    name = customName
                    isHidden = data.getBooleanExtra("isHidden", false)
                    url = customUrl
                    format = data.getStringExtra("customFormat").orEmpty()
                    setVolume(data.getStringExtra("customVolume").orEmpty())
                    header = data.getStringExtra("customHeader").orEmpty()
                    logo = data.getStringExtra("customLogo").orEmpty()
                    category = data.getStringExtra("customCategory").orEmpty()
                }
                channel.add(ch)
                ChannelOrderManager.assignUids(channel)
                saveSettings()
                switchChannel(channel.size - 1)
            } else {
                play(channelNum)
            }
        } else {
            play(channelNum)
        }
    }

    private val showSettingsLauncher = registerForActivityResult(StartActivityForResult()) { result: ActivityResult? ->
        val data = result?.data
        if (result?.resultCode == RESULT_OK && data != null) {
            defaultFormat = data.getStringExtra("defaultFormat").orEmpty()
            defaultVolume = data.getStringExtra("defaultVolume").orEmpty()
            isShowErrorMessage = data.getBooleanExtra("isShowErrorMessage", false)
            enableBackgroundExtract = data.getBooleanExtra("enableBackgroundExtract", false)
            saveVideoUrl = data.getBooleanExtra("saveVideoUrl", false)
            invertChannelButtons = data.getBooleanExtra("invertChannelButtons", false)
            hideNavigationBar = data.getBooleanExtra("hideNavigationBar", false)
            hideStatusBar = data.getBooleanExtra("hideStatusBar", false)
            useExternalJS = data.getBooleanExtra("useExternalJS", false)
            onlineFeedUrl = data.getStringExtra("onlineFeedUrl").orEmpty().trim()
            autoSyncOnlineFeed = data.getBooleanExtra("autoSyncOnlineFeed", false)
            val noVideoCache = data.getBooleanExtra("remove_cache", false)
            saveSettings(noVideoCache)
            if (data.getBooleanExtra("ytDlpUpdated", false)) {
                // Kill process, so new version of yt-dlp can be loaded
                exitProcess(0)
            }
            MyApplication.cookieJar.loadFile(File(getExternalFilesDir(null), "cookies.txt"))
            ytDlp!!.useExternalJS = useExternalJS

            backgroundExtractJob?.cancel()
            readChannelListJob = lifecycleScope.launch(Dispatchers.IO) {
                while (true) {
                    readChannelList(noVideoCache)
                    delay(5000)
                }
            }
        } else {
            play(channelNum)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // 若 Fork620 專用偏好尚未有紀錄，自動無縫轉移原版偏好設定
        try {
            val legacyPrefs = getSharedPreferences("io.github.anenasa.news", MODE_PRIVATE)
            if (preferences.all.isEmpty() && legacyPrefs.all.isNotEmpty()) {
                preferences.edit(commit = true) {
                    legacyPrefs.all.forEach { (key, value) ->
                        when (value) {
                            is Boolean -> putBoolean(key, value)
                            is Int -> putInt(key, value)
                            is Long -> putLong(key, value)
                            is Float -> putFloat(key, value)
                            is String -> putString(key, value)
                            is Set<*> -> @Suppress("UNCHECKED_CAST") putStringSet(key, value as Set<String>)
                        }
                    }
                }
                Log.i(TAG, "已成功無縫轉移原版偏好設定至 Fork620！")
            }
        } catch (e: Exception) {
            Log.d(TAG, "Legacy preferences migration: ${e.message}")
        }

        channelNum = preferences.getInt("channelNum", 0)
        defaultFormat = preferences.getString("defaultFormat", "bv*[height<=1080]+ba/b")!!
        defaultVolume = preferences.getString("defaultVolume", "1.0")!!
        isShowErrorMessage = preferences.getBoolean("isShowErrorMessage", false)
        enableBackgroundExtract = preferences.getBoolean("enableBackgroundExtract", false)
        saveVideoUrl = preferences.getBoolean("saveVideoUrl", false)
        invertChannelButtons = preferences.getBoolean("invertChannelButtons", false)
        hideNavigationBar = preferences.getBoolean("hideNavigationBar", false)
        hideStatusBar = preferences.getBoolean("hideStatusBar", false)
        useExternalJS = preferences.getBoolean("useExternalJS", false)
        onlineFeedUrl = preferences.getString("onlineFeedUrl", "") ?: ""
        autoSyncOnlineFeed = preferences.getBoolean("autoSyncOnlineFeed", false)
        aspectRatioMode = preferences.getInt("aspectRatioMode", 0)
        vodPlaybackSpeed = VodPlaybackHelper.normalizeSpeed(
            preferences.getFloat("vodPlaybackSpeed", VodPlaybackHelper.DEFAULT_VOD_SPEED)
        )

        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                adjustVideoAspectRatio(
                    videoSize.width,
                    videoSize.height,
                    videoSize.pixelWidthHeightRatio,
                    videoSize.unappliedRotationDegrees
                )
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.e(TAG, "Player error", error)
                if (!channel.getOrNull(channelNum)?.video.isNullOrEmpty()) {
                    showErrorMessage(error.message)
                }
                if (errorCount > 0) {
                    // Force extract by removing video url
                    channel.getOrNull(channelNum)?.clearVideo()
                    errorCount = 0
                } else errorCount++
                play(channelNum)
            }

            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> {
                        textInfo.text = "緩衝中..."
                        if (channelInfoBanner.visibility == View.VISIBLE) {
                            bannerStatus.text = "緩衝中..."
                        }
                    }
                    Player.STATE_READY -> {
                        if (!isStarted) {
                            player.stop()
                        }
                        errorMessageView.text = ""
                        textInfo.text = ""
                        errorCount = 0
                        adjustVideoAspectRatio()
                        if (isCurrentPlaybackVod()) {
                            player.setPlaybackSpeed(vodPlaybackSpeed)
                            if (!hasAppliedVodResumeForCurrentPlay && channelNum in channel.indices) {
                                hasAppliedVodResumeForCurrentPlay = true
                                val savedPos = getSavedVodPosition(channel[channelNum].url)
                                if (VodPlaybackHelper.shouldResumeVod(savedPos, player.duration)) {
                                    player.seekTo(savedPos)
                                    showVodProgressOverlay("▶ 已續播上次進度", autoHideMs = 4000L)
                                }
                            }
                            startVodPositionSaver()
                        } else {
                            player.setPlaybackSpeed(VodPlaybackHelper.DEFAULT_VOD_SPEED)
                            vodSaveJob?.cancel()
                        }
                        if (channelNum in channel.indices && channelInfoBanner.visibility == View.VISIBLE) {
                            // 僅更新狀態文字，不重設原本 3 秒倒數計時
                            bannerStatus.text = if (isCurrentPlaybackVod()) {
                                "點播播放中 (${VodPlaybackHelper.formatSpeedLabel(vodPlaybackSpeed)})"
                            } else {
                                "直播播放中"
                            }
                        }
                    }
                    Player.STATE_ENDED -> {
                        if (channelNum in channel.indices && isCurrentPlaybackVod()) {
                            saveVodPosition(channel[channelNum].url, 0L)
                            markChannelWatched(channelNum)
                        }
                        channel[channelNum].clearVideo()
                        play(channelNum)
                    }
                }
            }
        })
        player.setVideoSurfaceView(playerView)

        val container = findViewById<FrameLayout>(R.id.container)
        container?.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                adjustVideoAspectRatio()
            }
        }

        MyApplication.cookieJar.loadFile(File(getExternalFilesDir(null), "cookies.txt"))
    }

    override fun onStart() {
        super.onStart()
        initWebServer()
        lifecycleScope.launch(Dispatchers.IO) { initializeYtDlp() }
        checkForAppUpdatesSilently()
        isStarted = true
        // Do not call play() more than once
        // play() will be called elsewhere
        if (doNotPlayOnStart) {
            doNotPlayOnStart = false
            return
        }
        if (channelListLoaded) {
            play(channelNum)
        }
    }

    private var hasCheckedUpdateOnStartup = false

    private fun checkForAppUpdatesSilently() {
        if (hasCheckedUpdateOnStartup) return
        hasCheckedUpdateOnStartup = true
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("https://raw.githubusercontent.com/cs22study/androidtv-news-fork620/main/VERSION")
                    .build()
                val versionNew: String?
                MyApplication.okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@launch
                    versionNew = response.body.string().trim()
                }
                val currentVersion = BuildConfig.VERSION_NAME.substringBefore("-")
                if (!versionNew.isNullOrEmpty() && versionNew != currentVersion) {
                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed) {
                            Toast.makeText(
                                this@MainActivity,
                                "📢 新聞直播 Fork620 發現新版本 v$versionNew！可至「系統設定」->「檢查更新」進行升級。",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Startup update check failed: ${e.message}")
            }
        }
    }

    override fun onResume() {
        super.onResume()
        var systemUiFlag = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        if (hideStatusBar) {
            systemUiFlag += View.SYSTEM_UI_FLAG_FULLSCREEN
        }
        if (hideNavigationBar) {
            systemUiFlag += View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        }
        if (systemUiFlag != View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY) {
            window.decorView.systemUiVisibility = systemUiFlag
        }
    }

    suspend fun initializeYtDlp() {
        if (ytDlp != null) {
            // Already initialized
            return
        }
        try {
            ytDlp = create(this, useExternalJS)
            readChannelListJob = lifecycleScope.launch(Dispatchers.IO) {
                while (true) {
                    readChannelList()
                    delay(5000)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, e.toString(), e)
            withContext(Dispatchers.Main) {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("yt-dlp 載入失敗")
                    .setMessage(e.message)
                    .setCancelable(false)
                    .setNegativeButton("確定") { _, _ -> finish() }
                    .show()
            }
        }
    }

    suspend fun readChannelList(noVideoCache: Boolean = false) {
        if (!isStarted) {
            return
        }
        channelListLoaded = false
        channel = ArrayList()
        try {
            val extDir = getExternalFilesDir(null)
            val configFile = if (extDir != null) File(extDir, "config.txt") else null
            val internalConfigFile = File(filesDir, "config.txt")

            var configString: String? = null
            if (configFile?.exists() == true && configFile.length() > 0) {
                configString = configFile.readText()
                try { configFile.copyTo(internalConfigFile, overwrite = true) } catch (_: Exception) {}
            } else if (internalConfigFile.exists() && internalConfigFile.length() > 0) {
                configString = internalConfigFile.readText()
                if (configFile != null) try { internalConfigFile.copyTo(configFile, overwrite = true) } catch (_: Exception) {}
            } else {
                val prefConfig = preferences.getString("config_txt_backup", null)
                if (!prefConfig.isNullOrEmpty()) {
                    configString = prefConfig
                    if (configFile != null) try { configFile.writeText(prefConfig) } catch (_: Exception) {}
                } else {
                    // 若為全新安裝，嘗試從原版 io.github.anenasa.news 匯入現有 config.txt
                    val legacyConfig = File(android.os.Environment.getExternalStorageDirectory(), "Android/data/io.github.anenasa.news/files/config.txt")
                    if (legacyConfig.exists() && legacyConfig.length() > 0) {
                        try {
                            configString = legacyConfig.readText()
                            if (configFile != null) legacyConfig.copyTo(configFile, overwrite = true)
                            legacyConfig.copyTo(internalConfigFile, overwrite = true)
                            Log.i(TAG, "已成功無縫轉移原版頻道設定 (config.txt) 至 Fork620！")
                        } catch (_: Exception) {}
                    }
                }
            }

            if (!configString.isNullOrEmpty()) {
                readChannelListFromString(configString)
            } else {
                val request = Request.Builder()
                    .url("https://anenasa.github.io/channel/config.txt")
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("下載失敗：$response")
                    }
                    val downloaded = response.body.string()
                    readChannelListFromString(downloaded)
                    if (configFile != null) try { configFile.writeText(downloaded) } catch (_: Exception) {}
                    try { internalConfigFile.writeText(downloaded) } catch (_: Exception) {}
                }
            }
            channelLengthOfConfig = channel.size

            var customChannelList: JsonObject? = null
            var newChannelArray: List<CustomChannel>? = null
            var savedOrder: List<String> = emptyList()
            val customFile = if (extDir != null) File(extDir, "custom.txt") else null
            val internalCustomFile = File(filesDir, "custom.txt")

            var customString: String? = null
            if (customFile?.exists() == true && customFile.length() > 0) {
                customString = customFile.readText()
                try { customFile.copyTo(internalCustomFile, overwrite = true) } catch (_: Exception) {}
            } else if (internalCustomFile.exists() && internalCustomFile.length() > 0) {
                customString = internalCustomFile.readText()
                if (customFile != null) try { internalCustomFile.copyTo(customFile, overwrite = true) } catch (_: Exception) {}
            } else {
                val extBak = if (extDir != null) File(extDir, "custom.txt.bak") else null
                val intBak = File(filesDir, "custom.txt.bak")
                if (extBak?.exists() == true && extBak.length() > 0) {
                    customString = extBak.readText()
                } else if (intBak.exists() && intBak.length() > 0) {
                    customString = intBak.readText()
                } else {
                    val legacyCustom = File(android.os.Environment.getExternalStorageDirectory(), "Android/data/io.github.anenasa.news/files/custom.txt")
                    if (legacyCustom.exists() && legacyCustom.length() > 0) {
                        try {
                            customString = legacyCustom.readText()
                            if (customFile != null) legacyCustom.copyTo(customFile, overwrite = true)
                            legacyCustom.copyTo(internalCustomFile, overwrite = true)
                            Log.i(TAG, "已成功無縫轉移原版自訂頻道 (custom.txt) 至 Fork620！")
                        } catch (_: Exception) {}
                    } else {
                        customString = preferences.getString("custom_channels_json_backup", null)
                    }
                }
                if (!customString.isNullOrEmpty() && customFile != null) {
                    try { customFile.writeText(customString) } catch (_: Exception) {}
                }
            }

            if (!customString.isNullOrEmpty()) {
                try {
                    val customJsonObject = json.parseToJsonElement(customString).jsonObject
                    customChannelList = customJsonObject["customChannelList"]?.jsonObject
                    customJsonObject["newChannelArray"]?.jsonArray?.let { arr ->
                        newChannelArray = json.decodeFromJsonElement<List<CustomChannel>>(arr)
                    }
                    if (!resetChannelOrderOnNextRead) {
                        customJsonObject["channelOrder"]?.jsonArray?.let { arr ->
                            savedOrder = arr.mapNotNull { el -> el.jsonPrimitive.content.takeIf { it.isNotEmpty() } }
                        }
                    }
                    customJsonObject["customCategories"]?.jsonArray?.let { arr ->
                        customCategories.clear()
                        arr.forEach { el ->
                            val c = el.jsonPrimitive.content.trim()
                            if (c.isNotEmpty() && customCategories.none { it.equals(c, ignoreCase = true) }) {
                                customCategories.add(c)
                            }
                        }
                    }
                    resetChannelOrderOnNextRead = false
                } catch (e: Exception) {
                    Log.e(TAG, "Parse custom.txt error", e)
                }
            }

            // Read custom settings for this channel
            for (ch in channel) {
                if (customChannelList?.containsKey(ch.name) == true) {
                    val customChannelObject = json.decodeFromJsonElement<CustomChannel>(customChannelList[ch.name]!!.jsonObject)
                    ch.url = customChannelObject.customUrl
                    ch.name = customChannelObject.customName
                    ch.format = customChannelObject.customFormat
                    ch.setVolume(customChannelObject.customVolume)
                    ch.header = customChannelObject.customHeader
                    ch.isHidden = customChannelObject.isHidden
                    ch.logo = customChannelObject.customLogo
                    ch.category = customChannelObject.customCategory
                    ch.isWatched = customChannelObject.isWatched
                    ch.lastWatchedAt = customChannelObject.lastWatchedAt
                    if (customChannelObject.source.isNotEmpty()) {
                        ch.source = customChannelObject.source
                    }
                    if (customChannelObject.uid.isNotEmpty()) {
                        ch.uid = customChannelObject.uid
                    }
                }
            }

            //Read custom channel set in app
            newChannelArray?.forEach {
                val ch = Channel(
                    "",
                    "",
                    defaultFormat,
                    defaultVolume.toFloat(),
                    "",
                    HashMap(),
                    false,
                    isFromConfig = false,
                    uid = it.uid
                ).apply {
                    url = it.customUrl
                    name = it.customName
                    format = it.customFormat
                    setVolume(it.customVolume)
                    header = it.customHeader
                    isHidden = it.isHidden
                    logo = it.customLogo
                    category = it.customCategory
                    isWatched = it.isWatched
                    lastWatchedAt = it.lastWatchedAt
                    source = it.source.ifBlank { "manual" }
                }
                channel.add(ch)
            }

            ChannelOrderManager.assignUids(channel)
            if (savedOrder.isNotEmpty()) {
                channel = ChannelOrderManager.applyOrder(channel, savedOrder)
            }

            if (saveVideoUrl && !noVideoCache) {
                for (ch in channel) {
                    ch.video = preferences.getString("${ch.url} ${ch.format}", "")!!
                    ch.time = preferences.getLong("${ch.url} ${ch.format} time", 0)
                }
            }

            channelListLoaded = true
            withContext(Dispatchers.Main) { errorMessageView.text = "" }

            if (channelNum >= channel.size) {
                resetChannelNum()
            }
            withContext(Dispatchers.Main) { play(channelNum) }

            if (autoSyncOnlineFeed && !hasAutoSyncedFeedOnStartup && OnlineFeedManager.isSafeFeedUrl(onlineFeedUrl)) {
                hasAutoSyncedFeedOnStartup = true
                lifecycleScope.launch(Dispatchers.IO) {
                    syncOnlineFeed(onlineFeedUrl, silent = true)
                }
            }

            if (enableBackgroundExtract) {
                backgroundExtractJob = lifecycleScope.launch(Dispatchers.IO) {
                    while (true) {
                        // Prevent NPE
                        val channelInThread = channel
                        for (i in channelInThread.indices) {
                            try {
                                if (!channelInThread[i].isHidden) {
                                    channelInThread[i].extract(ytDlp!!, okHttpClient, true)
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Background extract error", e)
                            }
                            yield()
                        }
                        delay(3600000)
                    }
                }
            }
            readChannelListJob?.cancel()
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                errorMessageView.text = String.format(
                    "頻道清單讀取失敗，按 OK 或螢幕進入設定\n%s",
                    e.message
                )
            }
            Log.e(TAG, e.toString(), e)
            channel = ArrayList()
        }
    }

    fun readChannelListFromString(content: String) {
        for (ch in json.decodeFromString<ChannelConfig>(content).channelList) {
            if (ch.list.isNotEmpty()) {
                val request = Request.Builder()
                    .url(ch.list)
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("下載失敗：$response")
                    }
                    readChannelListFromString(response.body.string())
                }
                continue
            }
            val url = ch.url
            val name = ch.name
            val format = ch.format ?: defaultFormat
            val volume = ch.volume ?: defaultVolume.toFloat()
            val header = ch.header
            val ytdlOptions = ch.ytdlOptions
            val isWebView = ch.isWebView
            val scriptOnFinish = ch.scriptOnFinish
            val logo = ch.logo
            val category = ch.category
            val channelObject = Channel(
                defaultUrl = url,
                defaultName = name,
                defaultFormat = format,
                defaultVolume = volume,
                defaultHeader = header,
                ydlOptions = ytdlOptions,
                isWebView = isWebView,
                scriptOnFinish = scriptOnFinish,
                defaultLogo = logo,
                defaultCategory = category,
                isFromConfig = true
            )
            channel.add(channelObject)
        }
    }

    fun toPrevChannel() {
        do {
            if (channelNum == 0) {
                channelNum = channel.size - 1
            } else {
                channelNum -= 1
            }
        } while (channel[channelNum].isHidden)
        switchChannel(channelNum)
    }

    fun toNextChannel() {
        do {
            if (channelNum == channel.size - 1) {
                channelNum = 0
            } else {
                channelNum += 1
            }
        } while (channel[channelNum].isHidden)
        switchChannel(channelNum)
    }

    fun switchChannel(num: Int) {
        persistCurrentVodPosition()
        player.stop()
        errorMessageView.text = ""
        channelNum = num
        play(num)
    }

    fun isCurrentPlaybackVod(): Boolean {
        return !player.isCurrentMediaItemLive &&
            player.isCurrentMediaItemSeekable &&
            player.duration > 0L
    }

    private fun vodPrefKey(url: String): String {
        return "vod_pos_${url.hashCode()}_${url.length}"
    }

    private fun getSavedVodPosition(url: String): Long {
        if (url.isBlank()) return 0L
        return preferences.getLong(vodPrefKey(url), 0L)
    }

    private fun saveVodPosition(url: String, posMs: Long) {
        if (url.isBlank()) return
        preferences.edit {
            if (posMs <= 0L) remove(vodPrefKey(url))
            else putLong(vodPrefKey(url), posMs)
        }
    }

    private fun markChannelWatched(index: Int) {
        val ch = channel.getOrNull(index) ?: return
        val wasWatched = ch.isWatched
        ch.isWatched = true
        ch.lastWatchedAt = System.currentTimeMillis()
        if (!wasWatched) {
            saveSettings()
        }
    }

    private fun persistCurrentVodPosition() {
        if (channelNum in channel.indices && isCurrentPlaybackVod()) {
            val pos = player.currentPosition
            val dur = player.duration
            if (pos >= 30_000L || (dur > 0L && pos * 100L >= dur * 80L)) {
                markChannelWatched(channelNum)
            }
            if (VodPlaybackHelper.shouldResumeVod(pos, dur)) {
                saveVodPosition(channel[channelNum].url, pos)
            } else if (dur > 0L && pos >= dur - VodPlaybackHelper.RESUME_END_MARGIN_MS) {
                saveVodPosition(channel[channelNum].url, 0L)
            }
        }
    }

    private fun startVodPositionSaver() {
        vodSaveJob?.cancel()
        vodSaveJob = lifecycleScope.launch {
            while (isStarted) {
                delay(5000)
                if (isCurrentPlaybackVod() && player.isPlaying) {
                    persistCurrentVodPosition()
                }
            }
        }
    }

    fun showVodProgressOverlay(actionLabel: String, autoHideMs: Long = 4000L) {
        if (!isCurrentPlaybackVod()) return
        channelInfoBanner.visibility = View.GONE
        hideBannerJob?.cancel()

        val pos = player.currentPosition.coerceAtLeast(0L)
        val dur = player.duration.coerceAtLeast(1L)
        val chName = channel.getOrNull(channelNum)?.name.orEmpty()

        vodProgressContainer.visibility = View.VISIBLE
        vodActionBadge.text = actionLabel
        vodChannelTitle.text = "$channelNum. $chName"
        vodSpeedBadge.text = "倍速: ${VodPlaybackHelper.formatSpeedLabel(vodPlaybackSpeed)}"
        vodCurrentTime.text = VodPlaybackHelper.formatTimeMs(pos)
        vodTotalTime.text = VodPlaybackHelper.formatTimeMs(dur)
        vodProgressBar.progress = VodPlaybackHelper.computeProgressPermille(pos, dur)
        vodPlayPauseBtn.text = if (player.isPlaying) "⏸ 暫停" else "▶ 繼續"

        hideVodOverlayJob?.cancel()
        val effectiveAutoHide = if (!player.isPlaying) 0L else autoHideMs
        if (effectiveAutoHide > 0) {
            hideVodOverlayJob = lifecycleScope.launch {
                delay(effectiveAutoHide)
                if (player.isPlaying) {
                    vodProgressContainer.visibility = View.GONE
                }
            }
        }
    }

    fun toggleVodPlayPause() {
        if (!isCurrentPlaybackVod()) return
        if (player.isPlaying) {
            persistCurrentVodPosition()
            player.pause()
            showVodProgressOverlay("⏸ 已暫停", autoHideMs = 0L)
        } else {
            player.play()
            showVodProgressOverlay("▶ 繼續播放", autoHideMs = 3500L)
        }
    }

    fun onVodPlayPauseClick(view: View) {
        toggleVodPlayPause()
    }

    fun onVodPlayPauseFromMenu(view: View) {
        supportFragmentManager.popBackStack()
        toggleVodPlayPause()
    }

    fun seekVodBy(deltaMs: Long) {
        if (!isCurrentPlaybackVod()) return
        val dur = player.duration
        val target = VodPlaybackHelper.computeSeekTarget(player.currentPosition, deltaMs, dur)
        player.seekTo(target)
        if (channelNum in channel.indices) {
            saveVodPosition(channel[channelNum].url, target)
        }
        val sec = kotlin.math.abs(deltaMs / 1000L)
        val badge = if (deltaMs >= 0L) "⏩ +${sec}秒" else "⏪ -${sec}秒"
        showVodProgressOverlay(badge, autoHideMs = 4000L)
    }

    fun applyVodPlaybackSpeed(speed: Float) {
        val normalized = VodPlaybackHelper.normalizeSpeed(speed)
        vodPlaybackSpeed = normalized
        preferences.edit(commit = true) {
            putFloat("vodPlaybackSpeed", normalized)
        }
        val label = VodPlaybackHelper.formatSpeedLabel(normalized)
        findViewById<Button>(R.id.btn_playback_speed)?.text = "⚡ 點播速度：$label"
        if (isCurrentPlaybackVod()) {
            player.setPlaybackSpeed(normalized)
            showVodProgressOverlay("⚡ 速度 $label", autoHideMs = 3500L)
        } else {
            Toast.makeText(this, "⚡ 點播播放速度已設為：$label（點播頻道生效）", Toast.LENGTH_SHORT).show()
        }
    }

    fun cyclePlaybackSpeed() {
        applyVodPlaybackSpeed(VodPlaybackHelper.nextSpeed(vodPlaybackSpeed))
    }

    fun showPlaybackSpeedDialog(view: View) {
        val labels = VodPlaybackHelper.VOD_SPEEDS.map { spd ->
            val l = VodPlaybackHelper.formatSpeedLabel(spd)
            if (spd == VodPlaybackHelper.DEFAULT_VOD_SPEED) "$l (預設)" else l
        }.toTypedArray()
        val checked = VodPlaybackHelper.VOD_SPEEDS.indexOfFirst {
            kotlin.math.abs(it - vodPlaybackSpeed) < 0.01f
        }.coerceAtLeast(2)

        AlertDialog.Builder(this)
            .setTitle("⚡ 選擇點播 (VOD) 播放速度")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                applyVodPlaybackSpeed(VodPlaybackHelper.VOD_SPEEDS[which])
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun showChannelBanner(num: Int, statusText: String, autoHideMs: Long = CHANNEL_BANNER_DURATION_MS) {
        val ch = channel.getOrNull(num) ?: return
        channelInfoBanner.visibility = View.VISIBLE
        bannerNumber.text = "CH $num"
        bannerName.text = ch.name
        val tags = ch.getCategoryTags()
        if (tags.isNotEmpty()) {
            bannerCategory.text = tags.joinToString(" · ")
            bannerCategory.visibility = View.VISIBLE
        } else {
            bannerCategory.visibility = View.GONE
        }
        bannerStatus.text = statusText
        ChannelLogoLoader.loadInto(this, bannerLogo, ch.logo, ch.name, ch.category)

        hideBannerJob?.cancel()
        if (autoHideMs > 0) {
            hideBannerJob = lifecycleScope.launch {
                delay(autoHideMs)
                channelInfoBanner.visibility = View.GONE
            }
        }
    }

    fun hideChannelBanner() {
        hideBannerJob?.cancel()
        channelInfoBanner.visibility = View.GONE
    }

    @OptIn(markerClass = [UnstableApi::class])
    fun play(num: Int) {
        if (num !in channel.indices) return
        hasAppliedVodResumeForCurrentPlay = false
        vodSaveJob?.cancel()
        hideVodOverlayJob?.cancel()
        vodProgressContainer.visibility = View.GONE
        textInfo.text = String.format(
            Locale.ROOT,
            "正在載入 %d %s",
            num,
            channel[num].name
        )
        showChannelBanner(num, "正在載入串流...", autoHideMs = CHANNEL_BANNER_DURATION_MS)

        if (channel[num].isWebView) {
            player.stop()
            errorMessageView.text = ""
            if (webViewHelper == null) {
                webViewHelper = WebViewHelper()
                webView = webViewHelper?.createWebView(this)
                findViewById<FrameLayout>(R.id.webViewContainer).addView(webView)
            }
            webViewHelper?.loadUrl(webView, channel[num].url, channel[num].scriptOnFinish, channel[num].okHttpHeaders)
            showChannelBanner(num, "網頁播放模式", autoHideMs = CHANNEL_BANNER_DURATION_MS)
            return
        }

        webViewHelper?.stop(webView)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                channel[num].extract(ytDlp!!, okHttpClient)
            } catch (e: Exception) {
                if (channelNum != num) return@launch
                Log.e(TAG, "Channel.parse error", e)
                withContext(Dispatchers.Main) { showErrorMessage(e.message) }
            }
            if (channelNum != num) return@launch

            val httpFactory: DataSource.Factory = DefaultHttpDataSource.Factory()
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(20000)
                .setAllowCrossProtocolRedirects(true)
                .setKeepPostFor302Redirects(true)
                .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .setDefaultRequestProperties(channel[num].okHttpHeaders.toMap())
            val factory = DefaultDataSource.Factory(this@MainActivity, httpFactory)
            val url = channel[num].video
            val split = url.indexOf('\n')
            val mediaSource: MediaSource = if (split == -1) {
                val mediaItem = MediaItem.fromUri(url)
                DefaultMediaSourceFactory(factory)
                    .createMediaSource(mediaItem)
            } else {
                val firstUrl = url.substring(0, split)
                val firstMediaItem = MediaItem.fromUri(firstUrl)
                val firstMediaSource = DefaultMediaSourceFactory(factory)
                    .createMediaSource(firstMediaItem)
                val secondUrl = url.substring(split + 1)
                val secondMediaItem = MediaItem.fromUri(secondUrl)
                val secondMediaSource = DefaultMediaSourceFactory(factory)
                    .createMediaSource(secondMediaItem)
                MergingMediaSource(true, true, firstMediaSource, secondMediaSource)
            }

            // player needs to run on main thread
            withContext(Dispatchers.Main) {
                if (num != channelNum) {
                    // Already switched to another channel, do not play this
                    return@withContext
                }
                player.setMediaSource(mediaSource)
                player.prepare()
                player.volume = channel[num].volume
                if (isStarted) {
                    player.play()
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && supportFragmentManager.fragments
                .isEmpty()
        ) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (!channelListLoaded) {
                        readChannelListJob?.let {
                            it.cancel()
                            showSettings(findViewById(R.id.container))
                        }
                    } else if (input.isEmpty() && isCurrentPlaybackVod() && vodProgressContainer.visibility == View.VISIBLE) {
                        toggleVodPlayPause()
                    } else if (input.isEmpty()) {
                        showMenu()
                    } else if (input.toInt() < channel.size) {
                        switchChannel(input.toInt())
                        clearInput()
                    } else {
                        clearInput()
                    }
                    return true
                }

                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                    if (isCurrentPlaybackVod()) {
                        toggleVodPlayPause()
                        return true
                    }
                }

                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    if (isCurrentPlaybackVod() && player.isPlaying) {
                        toggleVodPlayPause()
                        return true
                    }
                }

                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    if (isCurrentPlaybackVod() && !player.isPlaying) {
                        toggleVodPlayPause()
                        return true
                    }
                }

                KeyEvent.KEYCODE_BACK -> {
                    if (input.isNotEmpty()) {
                        clearInput()
                    } else if (handleBackDismissOverlays()) {
                        // 先收合頻道訊息列、點播進度列或緩衝提示，不直接跳出退出詢問
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle("退出")
                            .setMessage("是否要退出新聞直播？")
                            .setPositiveButton("確定") { _, _ -> finish() }
                            .setNegativeButton("取消", null)
                            .show()
                    }
                    return true
                }

                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    if (!channelListLoaded) return true
                    if (invertChannelButtons) {
                        toNextChannel()
                    } else {
                        toPrevChannel()
                    }
                    return true
                }

                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    if (!channelListLoaded) return true
                    if (invertChannelButtons) {
                        toPrevChannel()
                    } else {
                        toNextChannel()
                    }
                    return true
                }

                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (isCurrentPlaybackVod()) {
                        seekVodBy(-VodPlaybackHelper.SEEK_STEP_MS)
                    } else {
                        audioManager.adjustVolume(
                            AudioManager.ADJUST_LOWER,
                            AudioManager.FLAG_PLAY_SOUND
                        )
                    }
                    return true
                }

                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (isCurrentPlaybackVod()) {
                        seekVodBy(VodPlaybackHelper.SEEK_STEP_MS)
                    } else {
                        audioManager.adjustVolume(
                            AudioManager.ADJUST_RAISE,
                            AudioManager.FLAG_PLAY_SOUND
                        )
                    }
                    return true
                }

                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    if (isCurrentPlaybackVod()) {
                        seekVodBy(-VodPlaybackHelper.SEEK_STEP_MS)
                        return true
                    }
                }

                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    if (isCurrentPlaybackVod()) {
                        seekVodBy(VodPlaybackHelper.SEEK_STEP_MS)
                        return true
                    }
                }

                KeyEvent.KEYCODE_INFO -> {
                    if (!channelListLoaded) return true
                    showChannelInfo(findViewById(R.id.container))
                    return true
                }

                KeyEvent.KEYCODE_MENU -> {
                    if (!channelListLoaded) return true
                    showSettings(findViewById(R.id.container))
                    return true
                }

                KeyEvent.KEYCODE_0 -> {
                    appendInput(0)
                    return true
                }

                KeyEvent.KEYCODE_1 -> {
                    appendInput(1)
                    return true
                }

                KeyEvent.KEYCODE_2 -> {
                    appendInput(2)
                    return true
                }

                KeyEvent.KEYCODE_3 -> {
                    appendInput(3)
                    return true
                }

                KeyEvent.KEYCODE_4 -> {
                    appendInput(4)
                    return true
                }

                KeyEvent.KEYCODE_5 -> {
                    appendInput(5)
                    return true
                }

                KeyEvent.KEYCODE_6 -> {
                    appendInput(6)
                    return true
                }

                KeyEvent.KEYCODE_7 -> {
                    appendInput(7)
                    return true
                }

                KeyEvent.KEYCODE_8 -> {
                    appendInput(8)
                    return true
                }

                KeyEvent.KEYCODE_9 -> {
                    appendInput(9)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchGestureHandled = false
    private var touchStartedInVodOverlay = false

    private val touchGestureDetector: GestureDetector by lazy {
        val swipeThresholdPx = 36f * resources.displayMetrics.density
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (e1 == null || touchGestureHandled) return false
                val action = classifySwipeGesture(e2.x - e1.x, e2.y - e1.y, swipeThresholdPx)
                if (action == TouchGestureAction.NONE) return false
                touchGestureHandled = true
                executeTouchGestureAction(action)
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (touchGestureHandled) return false
                touchGestureHandled = true
                handleSingleTap(e.x)
                return true
            }
        })
    }

    internal fun handleBackDismissOverlays(): Boolean {
        var dismissed = false
        if (channelInfoBanner.visibility == View.VISIBLE) {
            hideChannelBanner()
            dismissed = true
        }
        if (vodProgressContainer.visibility == View.VISIBLE) {
            vodProgressContainer.visibility = View.GONE
            dismissed = true
        }
        if (textInfo.text.isNotEmpty()) {
            textInfo.text = ""
            dismissed = true
        }
        return dismissed
    }

    private fun handleSingleTap(tapX: Float) {
        if (!channelListLoaded) {
            readChannelListJob?.let {
                it.cancel()
                showSettings(findViewById(R.id.container))
            }
            return
        }
        val action = resolveTapZoneAction(tapX, playerView.width, invertChannelButtons)
        executeTouchGestureAction(action)
    }

    private fun executeTouchGestureAction(action: TouchGestureAction) {
        if (!channelListLoaded) return
        when (action) {
            TouchGestureAction.OPEN_MENU -> showMenu()
            TouchGestureAction.PREV_CHANNEL -> toPrevChannel()
            TouchGestureAction.NEXT_CHANNEL -> toNextChannel()
            TouchGestureAction.NONE -> Unit
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (supportFragmentManager.fragments.isNotEmpty()) {
            return super.dispatchTouchEvent(event)
        }

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touchDownX = event.x
            touchDownY = event.y
            touchGestureHandled = false
            touchStartedInVodOverlay = if (vodProgressContainer.visibility == View.VISIBLE) {
                val rect = Rect()
                vodProgressContainer.getGlobalVisibleRect(rect)
                rect.contains(event.rawX.toInt(), event.rawY.toInt())
            } else {
                false
            }
        }

        if (touchStartedInVodOverlay) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                touchStartedInVodOverlay = false
            }
            return super.dispatchTouchEvent(event)
        }

        touchGestureDetector.onTouchEvent(event)

        // 若使用者慢速滑動後放開手指（未達 onFling 速度門檻），仍依位移方向執行手勢
        if (event.actionMasked == MotionEvent.ACTION_UP && !touchGestureHandled) {
            val swipeThresholdPx = 36f * resources.displayMetrics.density
            val action = classifySwipeGesture(event.x - touchDownX, event.y - touchDownY, swipeThresholdPx)
            if (action != TouchGestureAction.NONE) {
                touchGestureHandled = true
                executeTouchGestureAction(action)
            } else if (!channelListLoaded) {
                touchGestureHandled = true
                handleSingleTap(event.x)
            }
        }
        return true
    }

    fun appendInput(num: Int) {
        input += num
        textView.text = input
    }

    fun clearInput() {
        input = ""
        textView.text = ""
    }

    fun showMenu() {
        val fragment = MenuFragment()
        supportFragmentManager
            .beginTransaction()
            .replace(R.id.container, fragment)
            .addToBackStack(fragment.javaClass.name)
            .commit()
    }

    fun showChannelList(view: View) {
        ChannelOrderManager.assignUids(channel)
        val nameArray = arrayOfNulls<String>(channel.size)
        val isHiddenArray = BooleanArray(channel.size)
        val isWatchedArray = BooleanArray(channel.size)
        val logoArray = arrayOfNulls<String>(channel.size)
        val categoryArray = arrayOfNulls<String>(channel.size)
        val uidArray = arrayOfNulls<String>(channel.size)
        for (i in channel.indices) {
            nameArray[i] = channel[i].name
            isHiddenArray[i] = channel[i].isHidden
            isWatchedArray[i] = channel[i].isWatched
            logoArray[i] = channel[i].logo
            categoryArray[i] = channel[i].effectiveCategory()
            uidArray[i] = channel[i].uid
        }
        val intent = Intent(this, ChannelListActivity::class.java).apply {
            putExtra("nameArray", nameArray)
            putExtra("isHiddenArray", isHiddenArray)
            putExtra("isWatchedArray", isWatchedArray)
            putExtra("logoArray", logoArray)
            putExtra("categoryArray", categoryArray)
            putExtra("uidArray", uidArray)
            putExtra("customCategories", customCategories.toTypedArray())
            putExtra("currentNum", channelNum)
        }
        showChannelListLauncher.launch(intent)
        supportFragmentManager.popBackStack()
        doNotPlayOnStart = true
    }

    fun showChannelInfo(view: View) {
        val intent = Intent(this, ChannelInfoActivity::class.java).apply {
            putExtra("isNewChannel", !channel[channelNum].isFromConfig)
            putExtra("index", channelNum)
            putExtra("defaultUrl", channel[channelNum].defaultUrl)
            putExtra("defaultName", channel[channelNum].defaultName)
            putExtra("defaultFormat", channel[channelNum].defaultFormat)
            putExtra("defaultVolume", channel[channelNum].defaultVolume)
            putExtra("defaultHeader", channel[channelNum].defaultHeader)
            putExtra("defaultLogo", channel[channelNum].defaultLogo)
            putExtra("defaultCategory", channel[channelNum].defaultCategory)
            putExtra("customUrl", channel[channelNum].customUrl)
            putExtra("customName", channel[channelNum].customName)
            putExtra("customFormat", channel[channelNum].customFormat)
            putExtra("customVolume", channel[channelNum].customVolume)
            putExtra("customHeader", channel[channelNum].customHeader)
            putExtra("customLogo", channel[channelNum].customLogo)
            putExtra("customCategory", channel[channelNum].customCategory)
            putExtra("isHidden", channel[channelNum].isHidden)
            putExtra("width", player.videoSize.width)
            putExtra("height", player.videoSize.height)
        }
        showChannelInfoLauncher.launch(intent)
        supportFragmentManager.popBackStack()
        doNotPlayOnStart = true
    }

    fun addNewChannel(view: View) {
        val intent = Intent(this, ChannelInfoActivity::class.java).apply {
            putExtra("isNewChannel", true)
            putExtra("index", channel.size)
            putExtra("defaultUrl", "")
            putExtra("defaultName", "")
            putExtra("defaultFormat", defaultFormat)
            putExtra("defaultVolume", defaultVolume.toFloat())
            putExtra("defaultHeader", "")
            putExtra("defaultLogo", "")
            putExtra("defaultCategory", "")
            putExtra("customUrl", "")
            putExtra("customName", "")
            putExtra("customFormat", "")
            putExtra("customVolume", "")
            putExtra("customHeader", "")
            putExtra("customLogo", "")
            putExtra("customCategory", "")
            putExtra("isHidden", false)
            putExtra("width", 0)
            putExtra("height", 0)
        }
        addNewChannelLauncher.launch(intent)
        supportFragmentManager.popBackStack()
        doNotPlayOnStart = true
    }

    fun showSettings(view: View) {
        val intent = Intent(this, SettingsActivity::class.java).apply {
            putExtra("defaultFormat", defaultFormat)
            putExtra("defaultVolume", defaultVolume)
            putExtra("isShowErrorMessage", isShowErrorMessage)
            putExtra("enableBackgroundExtract", enableBackgroundExtract)
            putExtra("saveVideoUrl", saveVideoUrl)
            putExtra("invertChannelButtons", invertChannelButtons)
            putExtra("hideNavigationBar", hideNavigationBar)
            putExtra("hideStatusBar", hideStatusBar)
            putExtra("useExternalJS", useExternalJS)
            putExtra("onlineFeedUrl", onlineFeedUrl)
            putExtra("autoSyncOnlineFeed", autoSyncOnlineFeed)
        }
        showSettingsLauncher.launch(intent)
        supportFragmentManager.popBackStack()
        doNotPlayOnStart = true
    }

    fun showWebAdmin(view: View) {
        initWebServer()
        val url = LocalWebServer.serverUrl
        val message = """
            請在同一個 Wi-Fi 區域網路下的手機或電腦瀏覽器輸入：

            $url

            後台功能特色：
            • 免遙控器輸入：手機瀏覽器直接貼上頻道網址與設定
            • 頻道清單維護：上傳或線上編輯 config.txt
            • 串流授權：貼上或上傳 cookies.txt
            • 虛擬觸控遙控器：手機隨時轉台、調音量與換台
            
            (服務已在背景運作，請直接以手機或電腦連線)
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("🌐 區網遠端配置後台")
            .setMessage(message)
            .setPositiveButton("確定 (保持後台運作)") { dialog, _ ->
                dialog.dismiss()
            }
            .setNeutralButton("重啟服務") { dialog, _ ->
                LocalWebServer.stop()
                initWebServer()
                showWebAdmin(view)
            }
            .show()
        supportFragmentManager.popBackStack()
    }

    fun initWebServer() {
        LocalWebServer.start(this, 8080, object : LocalWebServer.WebListener {
            override fun onConfigUpdated() {
                lifecycleScope.launch(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "已從 Web 後台更新頻道清單！", Toast.LENGTH_SHORT).show()
                    resetChannelOrderOnNextRead = true
                    readChannelListJob?.cancel()
                    readChannelListJob = lifecycleScope.launch(Dispatchers.IO) {
                        readChannelList()
                    }
                }
            }

            override fun onCookiesUpdated() {
                lifecycleScope.launch(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "已從 Web 後台更新 Cookies！", Toast.LENGTH_SHORT).show()
                    MyApplication.cookieJar.loadFile(File(getExternalFilesDir(null), "cookies.txt"))
                }
            }

            override fun onPlayChannel(index: Int) {
                lifecycleScope.launch(Dispatchers.Main) {
                    if (index in channel.indices) {
                        switchChannel(index)
                    }
                }
            }

            override fun onRemoteKey(keyCode: Int) {
                lifecycleScope.launch(Dispatchers.Main) {
                    dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                    dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                }
            }

            override fun onToggleAspectRatio() {
                lifecycleScope.launch(Dispatchers.Main) {
                    toggleAspectRatio()
                }
            }

            override fun onCyclePlaybackSpeed() {
                lifecycleScope.launch(Dispatchers.Main) {
                    cyclePlaybackSpeed()
                }
            }

            override fun onVodSeek(deltaMs: Long) {
                lifecycleScope.launch(Dispatchers.Main) {
                    if (isCurrentPlaybackVod()) {
                        seekVodBy(deltaMs)
                    } else {
                        Toast.makeText(this@MainActivity, "目前為即時直播串流，無法快進/倒退", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            override fun onTogglePlayPause() {
                lifecycleScope.launch(Dispatchers.Main) {
                    if (isCurrentPlaybackVod()) {
                        toggleVodPlayPause()
                    } else {
                        Toast.makeText(this@MainActivity, "目前為即時直播串流", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            override fun onChannelAdd(
                name: String,
                url: String,
                format: String,
                volume: String,
                header: String,
                isWebView: Boolean,
                logo: String,
                category: String
            ) {
                lifecycleScope.launch(Dispatchers.Main) {
                    val ch = Channel(
                        "",
                        "",
                        format.ifEmpty { defaultFormat },
                        volume.toFloatOrNull() ?: defaultVolume.toFloat(),
                        header,
                        HashMap(),
                        isWebView,
                        isFromConfig = false
                    ).apply {
                        this.name = name
                        this.url = url
                        this.format = format
                        if (volume.isNotEmpty()) this.setVolume(volume)
                        this.header = header
                        this.logo = logo
                        this.category = category
                    }
                    channel.add(ch)
                    ChannelOrderManager.assignUids(channel)
                    saveSettings()
                    switchChannel(channel.size - 1)
                    Toast.makeText(this@MainActivity, "已新增頻道：$name", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onChannelUpdate(
                index: Int,
                name: String,
                url: String,
                format: String,
                volume: String,
                header: String,
                isWebView: Boolean,
                logo: String,
                category: String,
                newIndex: Int?
            ): Boolean {
                if (index !in channel.indices) return false
                lifecycleScope.launch(Dispatchers.Main) {
                    if (index !in channel.indices) return@launch
                    val ch = channel[index]
                    val urlChanged = ch.url != url
                    val formatChanged = format.isNotEmpty() && ch.format != format
                    if (urlChanged || formatChanged) {
                        ch.clearVideo()
                    }
                    ch.name = name
                    ch.url = url
                    ch.format = format
                    ch.setVolume(volume)
                    ch.header = header
                    ch.logo = logo
                    ch.category = category
                    var targetIdx = index
                    if (newIndex != null && newIndex in channel.indices && newIndex != index) {
                        val updatedCurr = ChannelOrderManager.moveChannelToRank(channel, index, newIndex, channelNum)
                        if (updatedCurr != null) {
                            channelNum = updatedCurr
                        }
                        targetIdx = newIndex
                    }
                    saveSettings()
                    if (channelNum == targetIdx && (urlChanged || formatChanged)) {
                        play(targetIdx)
                    }
                    Toast.makeText(this@MainActivity, "已更新頻道：$name", Toast.LENGTH_SHORT).show()
                }
                return true
            }

            override fun onBatchUpdateChannels(updates: List<LocalWebServer.BatchChannelEdit>): Boolean {
                if (updates.isEmpty()) return false
                lifecycleScope.launch(Dispatchers.Main) {
                    ChannelOrderManager.assignUids(channel)
                    val currentUid = channel.getOrNull(channelNum)?.uid
                    val sorted = updates.sortedBy { it.rank }
                    val byIndex = channel.withIndex().associate { it.index to it.value }
                    val newList = ArrayList<Channel>(channel.size)
                    val usedIndices = HashSet<Int>()
                    for (item in sorted) {
                        val ch = byIndex[item.index] ?: continue
                        usedIndices.add(item.index)
                        if (item.name.isNotBlank()) ch.name = item.name
                        ch.logo = item.logo
                        ch.category = item.category
                        ch.isHidden = item.isHidden
                        newList.add(ch)
                    }
                    for (i in channel.indices) {
                        if (!usedIndices.contains(i)) {
                            newList.add(channel[i])
                        }
                    }
                    channel.clear()
                    channel.addAll(newList)
                    if (currentUid != null) {
                        channelNum = channel.indexOfFirst { it.uid == currentUid }.coerceAtLeast(0)
                    }
                    saveSettings()
                    Toast.makeText(this@MainActivity, "✅ 已批次更新 ${updates.size} 個頻道與排序！", Toast.LENGTH_SHORT).show()
                }
                return true
            }

            override fun onAutoCategorizeChannels(): Int {
                var count = 0
                for (ch in channel) {
                    if (ch.category.isBlank()) {
                        ch.category = ChannelOrderManager.inferCategory(ch.name, ch.url)
                        count++
                    }
                }
                lifecycleScope.launch(Dispatchers.Main) {
                    saveSettings()
                    Toast.makeText(this@MainActivity, "✨ 已智慧自動分類 $count 個頻道！", Toast.LENGTH_SHORT).show()
                }
                return count
            }

            override fun onManageCategory(action: String, name: String, newName: String): Boolean {
                val trimmed = name.trim()
                if (trimmed.isEmpty()) return false
                when (action) {
                    "add" -> {
                        val allExisting = ChannelOrderManager.buildCategoryTabs(
                            channel.map { it.effectiveCategory() },
                            customCategories
                        )
                        if (allExisting.any { it.equals(trimmed, ignoreCase = true) }) return false
                        customCategories.add(trimmed)
                    }
                    "rename" -> {
                        val target = newName.trim()
                        if (target.isEmpty()) return false
                        for (i in customCategories.indices) {
                            if (customCategories[i].equals(trimmed, ignoreCase = true)) {
                                customCategories[i] = target
                            }
                        }
                        if (customCategories.none { it.equals(target, ignoreCase = true) } &&
                            ChannelOrderManager.PRESET_CATEGORIES.none { it.equals(target, ignoreCase = true) }
                        ) {
                            customCategories.add(target)
                        }
                        for (ch in channel) {
                            val current = ch.category.ifBlank { ch.effectiveCategory() }
                            ch.category = ChannelOrderManager.renameCategoryInTags(current, trimmed, target)
                        }
                    }
                    "delete" -> {
                        customCategories.removeAll { it.equals(trimmed, ignoreCase = true) }
                        for (ch in channel) {
                            if (ch.category.isNotBlank()) {
                                ch.category = ChannelOrderManager.removeCategoryFromTags(ch.category, trimmed)
                            }
                        }
                    }
                    else -> return false
                }
                lifecycleScope.launch(Dispatchers.Main) {
                    saveSettings()
                    Toast.makeText(this@MainActivity, "🏷️ 分類群組已更新", Toast.LENGTH_SHORT).show()
                }
                return true
            }

            override fun getCustomCategories(): List<String> = customCategories.toList()

            override fun onToggleFavorite(index: Int): Boolean? {
                if (index !in channel.indices) return null
                val newState = channel[index].toggleFavoriteTag()
                lifecycleScope.launch(Dispatchers.Main) {
                    saveSettings()
                    val msg = if (newState) "已加入「自訂喜愛」" else "已從「自訂喜愛」移除"
                    Toast.makeText(this@MainActivity, "${channel[index].name} $msg", Toast.LENGTH_SHORT).show()
                }
                return newState
            }

            override fun onReorderChannels(orderIndices: List<Int>): Boolean {
                val updatedCurrent = ChannelOrderManager.reorderByIndices(channel, orderIndices, channelNum)
                    ?: return false
                channelNum = updatedCurrent
                lifecycleScope.launch(Dispatchers.Main) {
                    saveSettings()
                    Toast.makeText(this@MainActivity, "🔀 頻道順序已更新並同步！", Toast.LENGTH_SHORT).show()
                }
                return true
            }

            override fun onToggleHidden(index: Int) {
                lifecycleScope.launch(Dispatchers.Main) {
                    if (index in channel.indices) {
                        channel[index].isHidden = !channel[index].isHidden
                        saveSettings()
                        Toast.makeText(this@MainActivity, "頻道已${if (channel[index].isHidden) "隱藏" else "顯示"}", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            override fun onChannelsImported(channels: List<Channel>): Int {
                lifecycleScope.launch(Dispatchers.Main) {
                    channel.clear()
                    channel.addAll(channels)
                    ChannelOrderManager.assignUids(channel)
                    channelLengthOfConfig = 0
                    saveSettings()
                    if (channelNum >= channel.size) {
                        channelNum = 0
                    }
                    if (channel.isNotEmpty()) {
                        play(channelNum)
                    }
                    Toast.makeText(this@MainActivity, "成功匯入 ${channels.size} 個頻道並即時生效！", Toast.LENGTH_SHORT).show()
                }
                return channels.size
            }

            override fun getChannelList(): List<Channel> = channel

            override fun getCurrentChannelIndex(): Int = channelNum

            override fun getOnlineFeedConfig(): Pair<String, Boolean> = onlineFeedUrl to autoSyncOnlineFeed

            override fun onSaveOnlineFeedConfig(url: String, autoSync: Boolean): Boolean {
                val cleaned = url.trim()
                if (cleaned.isNotEmpty() && !OnlineFeedManager.isSafeFeedUrl(cleaned)) {
                    return false
                }
                runBlocking(Dispatchers.Main) {
                    onlineFeedUrl = cleaned
                    autoSyncOnlineFeed = autoSync
                    saveSettings()
                }
                return true
            }

            override fun onSyncOnlineFeed(urlOverride: String?): OnlineFeedManager.MergeResult? {
                return runBlocking(Dispatchers.IO) {
                    syncOnlineFeed(urlOverride, silent = false)
                }
            }

            override fun onToggleWatched(index: Int): Boolean? {
                if (index !in channel.indices) return null
                return runBlocking(Dispatchers.Main) {
                    val ch = channel[index]
                    ch.isWatched = !ch.isWatched
                    if (ch.isWatched) {
                        ch.lastWatchedAt = System.currentTimeMillis()
                    }
                    saveSettings()
                    ch.isWatched
                }
            }

            override fun onCleanupChannels(mode: String, indices: List<Int>): OnlineFeedManager.CleanupResult {
                return runBlocking(Dispatchers.Main) {
                    val res = OnlineFeedManager.applyCleanup(channel, mode, indices)
                    if (res.affectedCount > 0) {
                        saveSettings()
                        val msg = when (mode) {
                            "hide_duplicates" -> "🧹 已隱藏 ${res.affectedCount} 個重複網址頻道！"
                            "hide_watched" -> "🙈 已隱藏 ${res.affectedCount} 個已看過影片！"
                            else -> "✅ 已批次更新 ${res.affectedCount} 個頻道顯示狀態"
                        }
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                    res
                }
            }
        })
    }

    suspend fun syncOnlineFeed(urlOverride: String? = null, silent: Boolean = false): OnlineFeedManager.MergeResult? {
        val targetUrl = (urlOverride ?: onlineFeedUrl).trim()
        if (targetUrl.isBlank()) {
            if (!silent) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "請先設定線上收藏清單網址（Secret Gist / JSON / CSV）", Toast.LENGTH_LONG).show()
                }
            }
            return null
        }
        if (!OnlineFeedManager.isSafeFeedUrl(targetUrl)) {
            if (!silent) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "線上收藏網址格式不合法（僅支援 Gist ID 或 http/https）", Toast.LENGTH_LONG).show()
                }
            }
            return null
        }
        return try {
            val incoming = withContext(Dispatchers.IO) {
                OnlineFeedManager.fetchFeed(okHttpClient, targetUrl)
            }
            withContext(Dispatchers.Main) {
                val vol = defaultVolume.toFloatOrNull() ?: 1.0f
                val result = OnlineFeedManager.mergeOnlineChannels(
                    existing = channel,
                    incoming = incoming,
                    customCategories = customCategories,
                    defaultFormat = defaultFormat.ifBlank { "bv*+ba/b" },
                    defaultVolume = vol
                )
                ChannelOrderManager.assignUids(channel)
                if (result.addedCount > 0 || result.updatedMetaCount > 0 || result.newCategoriesAdded.isNotEmpty()) {
                    saveSettings()
                }
                if (!silent || result.addedCount > 0) {
                    val msg = buildString {
                        append("☁️ 線上同步完成：新增 ${result.addedCount} 台")
                        if (result.updatedMetaCount > 0) append("、更新 ${result.updatedMetaCount} 台")
                        if (result.skippedCount > 0) append("、略過重複 ${result.skippedCount} 台")
                    }
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                }
                result
            }
        } catch (e: Exception) {
            Log.e(TAG, "syncOnlineFeed failed", e)
            if (!silent) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "線上同步失敗：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            null
        }
    }

    fun syncOnlineFeedFromMenu(view: View) {
        supportFragmentManager.popBackStack()
        val inputEdit = EditText(this).apply {
            hint = "貼上 GitHub Secret Gist 網址、Gist ID 或 Raw JSON/CSV"
            setText(onlineFeedUrl)
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("☁️ 下載線上收藏頻道")
            .setMessage("填入 Chrome 擴充元件產生的 Secret Gist 網址（或 Gist ID / Raw JSON / CSV），只會安全附加新頻道，不會打亂前排自訂順序。")
            .setView(inputEdit)
            .setPositiveButton("立即下載同步") { _, _ ->
                val urlText = inputEdit.text.toString().trim()
                if (urlText.isNotEmpty() && !OnlineFeedManager.isSafeFeedUrl(urlText)) {
                    Toast.makeText(this, "網址格式不合法", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (urlText.isNotEmpty()) {
                    onlineFeedUrl = urlText
                    saveSettings()
                }
                Toast.makeText(this, "⏳ 正在連線下載線上收藏清單...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch(Dispatchers.IO) {
                    syncOnlineFeed(urlText, silent = false)
                }
            }
            .setNeutralButton("僅儲存網址") { _, _ ->
                val urlText = inputEdit.text.toString().trim()
                if (urlText.isNotEmpty() && !OnlineFeedManager.isSafeFeedUrl(urlText)) {
                    Toast.makeText(this, "網址格式不合法", Toast.LENGTH_SHORT).show()
                    return@setNeutralButton
                }
                onlineFeedUrl = urlText
                saveSettings()
                Toast.makeText(this, "✅ 已儲存線上收藏網址", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun showChannelNumEdit(view: View) {
        val editText = EditText(this)
        editText.inputType = InputType.TYPE_CLASS_NUMBER
        AlertDialog.Builder(this)
            .setTitle("輸入頻道號碼")
            .setView(editText)
            .setPositiveButton("確定") { _, _ ->
                if (editText.text.toString().toInt() < channel.size) {
                    switchChannel(editText.text.toString().toInt())
                }
            }
            .setNegativeButton("取消", null)
            .show()
        supportFragmentManager.popBackStack()
    }

    fun showAboutApp(view: View) {
        supportFragmentManager.popBackStack()
        val currentVersion = BuildConfig.VERSION_NAME.substringBefore("-")
        val message = """
            📺 新聞直播 Fork620
            • 目前版本：v${BuildConfig.VERSION_NAME}
            • 專屬識別碼：${BuildConfig.APPLICATION_ID}
            • 專案首頁：https://github.com/cs22study/androidtv-news-fork620

            🙏 特別致謝：
            • 致謝原作者 anenasa (github.com/anenasa/androidtv-news) 提供開源新聞直播基礎架構與台灣各大新聞/影視串流解析核心。
            • 致謝 TVBox 專案啟發區網 Web 遠端推播與管理介面設計。
            • 致謝開源專案與函式庫：yt-dlp (Unlicense)、Chaquopy (MIT)、ytdlp-ejs / QuickJS (MIT)、AndroidX Media3 ExoPlayer (Apache 2.0)、OkHttp (Apache 2.0)、Jsoup、Storage Chooser (MPL 2.0)、ACRA。
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("ℹ️ 關於 新聞直播 Fork620")
            .setMessage(message)
            .setPositiveButton("🔄 檢查更新") { _, _ ->
                checkForAppUpdatesInteractive(currentVersion)
            }
            .setNeutralButton("📥 手動更新") { _, _ ->
                showManualUpdateDialog()
            }
            .setNegativeButton("關閉", null)
            .show()
    }

    private fun checkForAppUpdatesInteractive(currentVersion: String) {
        Toast.makeText(this, "正在檢查 Fork620 最新版本...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("https://raw.githubusercontent.com/cs22study/androidtv-news-fork620/main/VERSION")
                    .build()
                val versionNew: String?
                MyApplication.okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    versionNew = response.body.string().trim()
                }
                withContext(Dispatchers.Main) {
                    if (!versionNew.isNullOrEmpty() && versionNew != currentVersion) {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("🎉 發現新版本 v$versionNew")
                            .setMessage("目前版本：v$currentVersion\n最新版本：v$versionNew\n\n是否立即前往 GitHub Releases 下載最新安裝檔？")
                            .setPositiveButton("立即前往下載") { _, _ ->
                                val intent = Intent(
                                    Intent.ACTION_VIEW,
                                    "https://github.com/cs22study/androidtv-news-fork620/releases".toUri()
                                )
                                startActivity(intent)
                            }
                            .setNegativeButton("稍後", null)
                            .show()
                    } else {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("✅ 已是最新版本")
                            .setMessage("目前已經是最新版 v$currentVersion！")
                            .setPositiveButton("確定", null)
                            .show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "檢查更新失敗：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showManualUpdateDialog() {
        val options = arrayOf(
            "🌐 前往 GitHub Releases 手動下載最新 APK",
            "🔧 立即手動更新 yt-dlp 串流解析核心",
            "⚙️ 開啟完整系統設定頁面"
        )
        AlertDialog.Builder(this)
            .setTitle("📥 手動更新項目")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val intent = Intent(
                            Intent.ACTION_VIEW,
                            "https://github.com/cs22study/androidtv-news-fork620/releases".toUri()
                        )
                        startActivity(intent)
                    }
                    1 -> {
                        Toast.makeText(this, "正在更新 yt-dlp，請稍候...", Toast.LENGTH_SHORT).show()
                        lifecycleScope.launch(Dispatchers.IO) {
                            try {
                                YtDlp.download(getExternalFilesDir(null))
                                withContext(Dispatchers.Main) {
                                    AlertDialog.Builder(this@MainActivity)
                                        .setTitle("✅ yt-dlp 更新完成")
                                        .setMessage("已下載最新 yt-dlp，將重新啟動 APP 以套用新版核心。")
                                        .setCancelable(false)
                                        .setPositiveButton("立即重啟") { _, _ -> exitProcess(0) }
                                        .show()
                                }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(this@MainActivity, "yt-dlp 更新失敗：${e.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                    2 -> showSettings(findViewById(R.id.container))
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun exitApp(view: View) {
        finishAffinity()
        exitProcess(0)
    }

    fun exitApp() {
        finishAffinity()
        exitProcess(0)
    }

    private var currentVideoWidth = 0
    private var currentVideoHeight = 0
    private var currentPixelRatio = 1.0f
    private var currentRotation = 0

    // 0 = 自動適應保持比例 (Fit, 預設防直屏短劇變形), 1 = 全螢幕拉伸 (Stretch), 2 = 裁切填滿 (Crop)
    var aspectRatioMode: Int = 0

    fun toggleAspectRatio(view: View) {
        toggleAspectRatio()
    }

    fun toggleAspectRatio() {
        aspectRatioMode = (aspectRatioMode + 1) % 3
        preferences.edit(commit = true) {
            putInt("aspectRatioMode", aspectRatioMode)
        }
        adjustVideoAspectRatio()
        val modeName = when (aspectRatioMode) {
            1 -> "全螢幕拉伸 (Stretch)"
            2 -> "裁切填滿 (Crop)"
            else -> "自動保持 (Fit 預設)"
        }
        Toast.makeText(this, "📐 畫面比例切換為：$modeName", Toast.LENGTH_SHORT).show()
        findViewById<Button>(R.id.btn_aspect_ratio)?.text = "📐 畫面比例：$modeName"
    }

    fun adjustVideoAspectRatio(
        width: Int = currentVideoWidth,
        height: Int = currentVideoHeight,
        pixelRatio: Float = currentPixelRatio,
        rotation: Int = currentRotation
    ) {
        currentVideoWidth = width
        currentVideoHeight = height
        currentPixelRatio = pixelRatio
        currentRotation = rotation

        if (width <= 0 || height <= 0) return

        val container = findViewById<FrameLayout>(R.id.container) ?: return
        val containerWidth = container.width
        val containerHeight = container.height

        if (containerWidth <= 0 || containerHeight <= 0) {
            container.post {
                adjustVideoAspectRatio(width, height, pixelRatio, rotation)
            }
            return
        }

        val isRotated = rotation == 90 || rotation == 270
        val effectiveWidth = if (isRotated) height else width
        val effectiveHeight = if (isRotated) width else height
        val effectiveRatio = (effectiveWidth.toFloat() * if (pixelRatio > 0f) pixelRatio else 1.0f) / effectiveHeight.toFloat()
        val containerRatio = containerWidth.toFloat() / containerHeight.toFloat()

        val targetWidth: Int
        val targetHeight: Int

        when (aspectRatioMode) {
            1 -> { // 全螢幕拉伸
                targetWidth = FrameLayout.LayoutParams.MATCH_PARENT
                targetHeight = FrameLayout.LayoutParams.MATCH_PARENT
            }
            2 -> { // 裁切填滿
                if (effectiveRatio > containerRatio) {
                    targetHeight = containerHeight
                    targetWidth = (containerHeight * effectiveRatio).toInt()
                } else {
                    targetWidth = containerWidth
                    targetHeight = (containerWidth / effectiveRatio).toInt()
                }
            }
            else -> { // 0: 保持比例 (Fit - 預設防拉伸)
                if (effectiveRatio > containerRatio) {
                    targetWidth = containerWidth
                    targetHeight = (containerWidth / effectiveRatio).toInt()
                } else {
                    // 直屏短劇 (9:16)：高度填滿，寬度等比例縮放居中
                    targetHeight = containerHeight
                    targetWidth = (containerHeight * effectiveRatio).toInt()
                }
            }
        }

        val params = playerView.layoutParams as? FrameLayout.LayoutParams
            ?: FrameLayout.LayoutParams(targetWidth, targetHeight)
        params.width = targetWidth
        params.height = targetHeight
        params.gravity = Gravity.CENTER
        playerView.layoutParams = params
        playerView.requestLayout()
    }

    fun saveSettings(noVideoCache: Boolean = false) {
        preferences.edit(commit = true) {
            putInt("channelNum", channelNum)
            putString("defaultFormat", defaultFormat)
            putString("defaultVolume", defaultVolume)
            putBoolean("isShowErrorMessage", isShowErrorMessage)
            putBoolean("enableBackgroundExtract", enableBackgroundExtract)
            putBoolean("saveVideoUrl", saveVideoUrl)
            putBoolean("invertChannelButtons", invertChannelButtons)
            putBoolean("hideNavigationBar", hideNavigationBar)
            putBoolean("hideStatusBar", hideStatusBar)
            putBoolean("useExternalJS", useExternalJS)
            putString("onlineFeedUrl", onlineFeedUrl)
            putBoolean("autoSyncOnlineFeed", autoSyncOnlineFeed)
            putInt("aspectRatioMode", aspectRatioMode)

            if (saveVideoUrl && !noVideoCache) {
                for (ch in channel) {
                    putString("${ch.url} ${ch.format}", ch.video)
                    putLong("${ch.url} ${ch.format} time", ch.time)
                }
            }
        }

        // Channel list not initialized, do not write empty list
        if (!channelListLoaded) return

        ChannelOrderManager.assignUids(channel)
        channelLengthOfConfig = channel.count { it.isFromConfig }

        fun toCustomChannel(ch: Channel) = CustomChannel(
            customUrl = ch.customUrl,
            customName = ch.customName,
            customFormat = ch.customFormat,
            customVolume = ch.customVolume,
            customHeader = ch.customHeader,
            isHidden = ch.isHidden,
            customLogo = ch.customLogo,
            customCategory = ch.customCategory,
            uid = ch.uid,
            isWatched = ch.isWatched,
            lastWatchedAt = ch.lastWatchedAt,
            source = ch.source
        )

        val jsonString = buildJsonObject {
            putJsonObject("customChannelList") {
                channel.filter { it.isFromConfig }.forEach { ch ->
                    put(ch.defaultName, json.encodeToJsonElement(toCustomChannel(ch)))
                }
            }
            putJsonArray("newChannelArray") {
                channel.filter { !it.isFromConfig }.forEach { ch ->
                    add(json.encodeToJsonElement(toCustomChannel(ch)))
                }
            }
            putJsonArray("channelOrder") {
                channel.forEach { ch ->
                    add(json.encodeToJsonElement(ch.uid))
                }
            }
            putJsonArray("customCategories") {
                customCategories.forEach { cat ->
                    add(json.encodeToJsonElement(cat))
                }
            }
        }.toString()

        // 1. 外部儲存區持久化與滾動備份 (.bak)
        try {
            val extDir = getExternalFilesDir(null)
            if (extDir != null) {
                val file = File(extDir, "custom.txt")
                if (file.exists() && file.length() > 0) {
                    file.copyTo(File(extDir, "custom.txt.bak"), overwrite = true)
                }
                file.writeText(jsonString)

                val extConfigFile = File(extDir, "config.txt")
                if (extConfigFile.exists() && extConfigFile.length() > 0) {
                    extConfigFile.copyTo(File(filesDir, "config.txt"), overwrite = true)
                    preferences.edit(commit = true) {
                        putString("config_txt_backup", extConfigFile.readText())
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Save external custom.txt error", e)
        }

        // 2. 內部私有儲存區持久化 (永不被外部快取清理，APK 更新絕對保留)
        try {
            val internalFile = File(filesDir, "custom.txt")
            if (internalFile.exists() && internalFile.length() > 0) {
                internalFile.copyTo(File(filesDir, "custom.txt.bak"), overwrite = true)
            }
            internalFile.writeText(jsonString)
        } catch (e: Exception) {
            Log.e(TAG, "Save internal custom.txt error", e)
        }

        // 3. SharedPreferences 系統層備份 (雙保險)
        try {
            preferences.edit(commit = true) {
                putString("custom_channels_json_backup", jsonString)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Save prefs backup error", e)
        }
    }

    fun resetChannelNum() {
        channelNum = 0
        while (channel[channelNum].isHidden) {
            channelNum++
        }
    }

    fun showErrorMessage(message: String?) {
        if (!isShowErrorMessage) return
        if (!player.isPlaying) {
            errorMessageView.text = message
        }
    }

    override fun onDestroy() {
        player.release()
        webView?.also {
            findViewById<FrameLayout>(R.id.webViewContainer).removeView(it)
            it.destroy()
        }
        LocalWebServer.stop()
        super.onDestroy()
    }

    override fun onStop() {
        persistCurrentVodPosition()
        vodSaveJob?.cancel()
        isStarted = false
        player.stop()
        webViewHelper?.stop(webView)
        saveSettings()
        super.onStop()
    }

    enum class TouchGestureAction {
        OPEN_MENU,
        PREV_CHANNEL,
        NEXT_CHANNEL,
        NONE
    }

    companion object {
        const val TAG = "MainActivity"
        const val CHANNEL_BANNER_DURATION_MS = 3000L

        /**
         * 依滑動位移判斷方向手勢：
         * - 向右滑：開啟左側功能選單
         * - 向左滑：順序增加換台
         * - 向上滑：順序減台數字
         * - 向下滑：順序增加台數字
         */
        fun classifySwipeGesture(dx: Float, dy: Float, thresholdPx: Float): TouchGestureAction {
            val absX = abs(dx)
            val absY = abs(dy)
            if (absX < thresholdPx && absY < thresholdPx) {
                return TouchGestureAction.NONE
            }
            return if (absX >= absY) {
                if (dx > 0f) TouchGestureAction.OPEN_MENU else TouchGestureAction.NEXT_CHANNEL
            } else {
                if (dy < 0f) TouchGestureAction.PREV_CHANNEL else TouchGestureAction.NEXT_CHANNEL
            }
        }

        /**
         * 保留原有單純點擊三等分區域相容行為：左區上一台／中區開選單／右區下一台。
         */
        fun resolveTapZoneAction(x: Float, width: Int, invertButtons: Boolean): TouchGestureAction {
            if (width <= 0) return TouchGestureAction.OPEN_MENU
            return when {
                x.toInt() < width / 3 -> {
                    if (invertButtons) TouchGestureAction.NEXT_CHANNEL else TouchGestureAction.PREV_CHANNEL
                }
                x.toInt() < width / 3 * 2 -> TouchGestureAction.OPEN_MENU
                else -> {
                    if (invertButtons) TouchGestureAction.PREV_CHANNEL else TouchGestureAction.NEXT_CHANNEL
                }
            }
        }
    }
}
