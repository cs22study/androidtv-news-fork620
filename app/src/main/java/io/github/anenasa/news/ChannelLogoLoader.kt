package io.github.anenasa.news

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import android.widget.ImageView
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * 頻道台標載入器：支援 URL (HTTP/HTTPS 含記憶體與磁碟快取)、本地檔案路徑、內建圖庫資源 (res:/local:) 及自動台標徽章生成。
 */
object ChannelLogoLoader {
    private const val TAG = "ChannelLogoLoader"
    private const val MAX_DECODE_DIM = 160
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(3)

    private val bitmapCache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val paletteColors = intArrayOf(
        Color.parseColor("#2563EB"),
        Color.parseColor("#0D9488"),
        Color.parseColor("#7C3AED"),
        Color.parseColor("#D97706"),
        Color.parseColor("#DC2626"),
        Color.parseColor("#0284C7"),
        Color.parseColor("#059669"),
        Color.parseColor("#4F46E5")
    )

    fun loadInto(
        context: Context,
        imageView: ImageView,
        logoSource: String,
        channelName: String,
        category: String = ""
    ) {
        val trimmed = logoSource.trim()
        val requestTag = "$trimmed|$channelName|$category"
        imageView.tag = requestTag

        // 先顯示預設/文字徽章作為即時佔位圖，避免空白閃爍
        setFallbackLogo(context, imageView, channelName, category)

        if (trimmed.isEmpty() || !ChannelOrderManager.isSafeLogoSource(trimmed)) {
            return
        }

        // 1. 內建圖庫資源 (res: / local: / @drawable/)
        val drawableRes = resolveBuiltInDrawable(context, trimmed)
        if (drawableRes != 0) {
            imageView.setImageResource(drawableRes)
            return
        }

        // 2. 記憶體快取命中
        bitmapCache.get(trimmed)?.let { cached ->
            imageView.setImageBitmap(cached)
            return
        }

        // 3. 本地檔案或遠端 URL 非同步載入
        val appCtx = context.applicationContext
        executor.execute {
            val bitmap = try {
                when {
                    trimmed.startsWith("http://", ignoreCase = true) ||
                        trimmed.startsWith("https://", ignoreCase = true) -> {
                        loadFromNetworkOrDiskCache(appCtx, trimmed)
                    }
                    trimmed.startsWith("file://", ignoreCase = true) -> {
                        val path = trimmed.removePrefix("file://")
                        decodeSampledFile(File(path))
                    }
                    trimmed.startsWith("/") -> {
                        decodeSampledFile(File(trimmed))
                    }
                    else -> null
                }
            } catch (e: Exception) {
                Log.w(TAG, "Load logo failed for $trimmed: ${e.message}")
                null
            }

            if (bitmap != null) {
                bitmapCache.put(trimmed, bitmap)
                mainHandler.post {
                    if (imageView.tag == requestTag) {
                        imageView.setImageBitmap(bitmap)
                    }
                }
            }
        }
    }

    private fun resolveBuiltInDrawable(context: Context, source: String): Int {
        val lower = source.lowercase()
        val key = when {
            lower.startsWith("res:") -> lower.removePrefix("res:")
            lower.startsWith("local:") -> lower.removePrefix("local:")
            lower.startsWith("@drawable/") -> lower.removePrefix("@drawable/")
            else -> return 0
        }.trim()

        return when (key) {
            "default", "tv", "logo_tv_default" -> R.drawable.logo_tv_default
            "news", "logo_news" -> R.drawable.logo_news
            "finance", "logo_finance" -> R.drawable.logo_finance
            "general", "logo_general" -> R.drawable.logo_general
            "livecam", "cam", "logo_livecam" -> R.drawable.logo_livecam
            "favorite", "fav", "star", "logo_favorite" -> R.drawable.logo_favorite
            else -> context.resources.getIdentifier(key, "drawable", context.packageName)
        }
    }

    private fun setFallbackLogo(
        context: Context,
        imageView: ImageView,
        channelName: String,
        category: String
    ) {
        val cleanName = channelName.trim()
        if (cleanName.isEmpty()) {
            imageView.setImageResource(R.drawable.logo_tv_default)
            return
        }
        val cacheKey = "monogram:$cleanName|$category"
        bitmapCache.get(cacheKey)?.let {
            imageView.setImageBitmap(it)
            return
        }
        val badge = createMonogramBitmap(cleanName, category)
        bitmapCache.put(cacheKey, badge)
        imageView.setImageBitmap(badge)
    }

    private fun createMonogramBitmap(channelName: String, category: String): Bitmap {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgColor = when {
            category.contains("財經") -> Color.parseColor("#B45309")
            category.contains("LiveCam", ignoreCase = true) || category.contains("路況") -> Color.parseColor("#047857")
            category.contains("喜愛") -> Color.parseColor("#BE123C")
            category.contains("綜合") -> Color.parseColor("#6D28D9")
            category.contains("新聞") -> Color.parseColor("#1D4ED8")
            else -> paletteColors[kotlin.math.abs(channelName.hashCode()) % paletteColors.size]
        }

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bgColor
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), 18f, 18f, bgPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(60, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawRoundRect(RectF(1f, 1f, size - 1f, size - 1f), 18f, 18f, borderPaint)

        val label = extractMonogramText(channelName)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = if (label.length > 1) 34f else 44f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val fm = textPaint.fontMetrics
        val centerY = size / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, size / 2f, centerY, textPaint)

        return bmp
    }

    private fun extractMonogramText(name: String): String {
        val stripped = name.replace(Regex("^[0-9.\\s]+"), "").trim()
        if (stripped.isEmpty()) return "TV"
        val first = stripped[0]
        return if (first.code in 0x20..0x7E && stripped.length >= 2 && stripped[1].isLetterOrDigit()) {
            stripped.substring(0, 2).uppercase()
        } else {
            first.toString().uppercase()
        }
    }

    private fun loadFromNetworkOrDiskCache(context: Context, url: String): Bitmap? {
        val logoDir = File(context.cacheDir, "logos")
        if (!logoDir.exists()) logoDir.mkdirs()
        val cacheFile = File(logoDir, sha256(url) + ".img")
        if (cacheFile.exists() && cacheFile.length() > 0) {
            decodeSampledFile(cacheFile)?.let { return it }
        }

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .build()
        MyApplication.okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val bytes = response.body.bytes()
            if (bytes.isEmpty() || bytes.size > 2 * 1024 * 1024) return null
            val bmp = decodeSampledBytes(bytes) ?: return null
            try {
                cacheFile.writeBytes(bytes)
            } catch (_: Exception) {
            }
            return bmp
        }
    }

    private fun decodeSampledFile(file: File): Bitmap? {
        if (!file.exists() || !file.isFile) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        opts.inSampleSize = calculateInSampleSize(opts.outWidth, opts.outHeight)
        opts.inJustDecodeBounds = false
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun decodeSampledBytes(bytes: ByteArray): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        opts.inSampleSize = calculateInSampleSize(opts.outWidth, opts.outHeight)
        opts.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun calculateInSampleSize(width: Int, height: Int): Int {
        var inSampleSize = 1
        if (height > MAX_DECODE_DIM || width > MAX_DECODE_DIM) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while ((halfHeight / inSampleSize) >= MAX_DECODE_DIM &&
                (halfWidth / inSampleSize) >= MAX_DECODE_DIM
            ) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}
