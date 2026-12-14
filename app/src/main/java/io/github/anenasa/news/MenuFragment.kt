package io.github.anenasa.news

import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.Fragment

class MenuFragment : Fragment() {
    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_menu, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // 標題單行顯示：程式名稱字體稍小，Fork620 為程式名稱字體的 60%
        val titleView = view.findViewById<TextView>(R.id.menu_title)
        if (titleView != null) {
            val appName = "📺 新聞直播"
            val forkLabel = " Fork620"
            val spannable = SpannableString(appName + forkLabel)
            spannable.setSpan(
                RelativeSizeSpan(0.6f),
                appName.length,
                appName.length + forkLabel.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            titleView.text = spannable
        }

        val button = view.findViewById<Button>(R.id.channel_list)
        button?.requestFocus()

        // 點擊側邊欄外部半透明遮罩時關閉選單
        view.findViewById<View>(R.id.menu_root)?.setOnClickListener {
            parentFragmentManager.popBackStack()
        }

        // 側邊欄內部點擊不觸發遮罩關閉
        view.findViewById<View>(R.id.sidebar_container)?.setOnClickListener {
            // 吸收事件，不向下穿透
        }

        val mainAct = activity as? MainActivity

        // 顯示目前播放頻道與台標 Logo
        val currentCard = view.findViewById<View>(R.id.menuCurrentChannelCard)
        val currentIdx = mainAct?.channelNum ?: 0
        val currentCh = mainAct?.channel?.getOrNull(currentIdx)
        if (currentCh != null && currentCard != null) {
            currentCard.visibility = View.VISIBLE
            val logoView = view.findViewById<ImageView>(R.id.menuChannelLogo)
            val nameView = view.findViewById<TextView>(R.id.menuChannelName)
            val catView = view.findViewById<TextView>(R.id.menuChannelCategory)

            nameView?.text = "$currentIdx. ${currentCh.name}"
            val tags = currentCh.getCategoryTags()
            if (tags.isNotEmpty()) {
                catView?.text = "🏷️ ${tags.joinToString(" · ")}"
                catView?.visibility = View.VISIBLE
            } else {
                catView?.visibility = View.GONE
            }
            if (logoView != null) {
                ChannelLogoLoader.loadInto(
                    requireContext(),
                    logoView,
                    currentCh.logo,
                    currentCh.name,
                    currentCh.category
                )
            }
        }

        // 顯示目前畫面比例設定 (精簡標籤避免小螢幕換行)
        val aspectBtn = view.findViewById<Button>(R.id.btn_aspect_ratio)
        val modeText = when (mainAct?.aspectRatioMode) {
            1 -> "拉伸 (Stretch)"
            2 -> "裁切 (Crop)"
            else -> "保持 (Fit)"
        }
        aspectBtn?.text = "📐 畫面比例：$modeText"

        // 顯示目前點播播放速度與暫停/繼續按鈕
        val vodPlayPauseBtn = view.findViewById<Button>(R.id.btn_vod_play_pause)
        if (mainAct?.isCurrentPlaybackVod() == true) {
            vodPlayPauseBtn?.visibility = View.VISIBLE
            vodPlayPauseBtn?.text = if (mainAct.player.isPlaying) "⏸ 暫停點播" else "▶ 繼續點播"
        } else {
            vodPlayPauseBtn?.visibility = View.GONE
        }

        val speedBtn = view.findViewById<Button>(R.id.btn_playback_speed)
        val speedLabel = VodPlaybackHelper.formatSpeedLabel(
            mainAct?.vodPlaybackSpeed ?: VodPlaybackHelper.DEFAULT_VOD_SPEED
        )
        speedBtn?.text = "⚡ 點播速度：$speedLabel"

        // 顯示目前 LocalWebServer 運作位址
        val ipTextView = view.findViewById<TextView>(R.id.menu_web_ip)
        if (LocalWebServer.isRunning) {
            ipTextView?.text = "🌐 區網後台: ${LocalWebServer.serverUrl}"
        } else {
            ipTextView?.text = "🌐 遠端配置 (點擊上方按鈕啟動)"
        }
    }
}
