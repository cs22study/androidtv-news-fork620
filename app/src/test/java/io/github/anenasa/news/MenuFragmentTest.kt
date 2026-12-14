package io.github.anenasa.news

import android.os.Looper
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w640dp-h336dp-land-xxhdpi", application = android.app.Application::class)
class MenuFragmentTest {

    private fun mountAndLayout(widthPx: Int, heightPx: Int): Pair<AppCompatActivity, MenuFragment> {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java).create()
        val activity = controller.get()
        activity.setTheme(androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        val container = android.widget.FrameLayout(activity).apply { id = android.R.id.content }
        activity.setContentView(container)

        val fragment = MenuFragment()
        activity.supportFragmentManager
            .beginTransaction()
            .replace(android.R.id.content, fragment)
            .commitNow()

        controller.start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()

        val decor = activity.window.decorView
        val wSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        decor.measure(wSpec, hSpec)
        decor.layout(0, 0, widthPx, heightPx)
        shadowOf(Looper.getMainLooper()).idle()
        return activity to fragment
    }

    private fun isDescendantOf(child: View, ancestor: ViewGroup): Boolean {
        var current = child.parent
        while (current != null) {
            if (current === ancestor) return true
            current = current.parent
        }
        return false
    }

    @Test
    fun `oppo landscape layout keeps title single-line with 60pct Fork620 and gives ScrollView ample height`() {
        // 模擬 OPPO R11s Plus 橫屏扣除系統列之可用尺寸 (640dp x 336dp @ xxhdpi = 1920 x 1008 px)
        val (_, fragment) = mountAndLayout(1920, 1008)
        val root = fragment.requireView()

        // 1. 標題單行且 Fork620 約為程式名稱 60%
        val titleView = root.findViewById<TextView>(R.id.menu_title)
        assertEquals("📺 新聞直播 Fork620", titleView.text.toString())
        assertTrue("Title should fit in 1 line, was ${titleView.lineCount}", titleView.lineCount <= 1)
        val spanned = titleView.text as Spanned
        val spans = spanned.getSpans(0, spanned.length, RelativeSizeSpan::class.java)
        assertTrue("Fork620 suffix must apply RelativeSizeSpan(0.6f)", spans.any { kotlin.math.abs(it.sizeChange - 0.6f) < 0.01f })

        // 2. 模擬播放頻道卡片展開時，ScrollView 仍保留充裕可視高度，不會被擠壓至 0
        val currentCard = root.findViewById<View>(R.id.menuCurrentChannelCard)
        currentCard.visibility = View.VISIBLE
        val sidebar = root.findViewById<View>(R.id.sidebar_container)
        sidebar.measure(
            View.MeasureSpec.makeMeasureSpec(sidebar.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1008, View.MeasureSpec.EXACTLY)
        )
        sidebar.layout(0, 0, sidebar.width, 1008)

        val scrollView = root.findViewById<ScrollView>(R.id.menu_scroll_view)
        assertTrue("ScrollView height must remain generous (>= 600px on xxhdpi), was ${scrollView.height}", scrollView.height >= 600)

        // 3. 頻道總表按鈕必須在捲動區內且具備實際可視高度
        val channelListBtn = root.findViewById<Button>(R.id.channel_list)
        assertTrue("channel_list must be inside ScrollView", isDescendantOf(channelListBtn, scrollView))
        assertTrue("channel_list must have positive height", channelListBtn.height > 0)
        assertTrue("channel_list must appear within ScrollView viewport", channelListBtn.top < scrollView.height)

        // 4. 區網後台網址必須納入捲動軸內
        val webIpView = root.findViewById<TextView>(R.id.menu_web_ip)
        assertTrue("menu_web_ip must be inside ScrollView", isDescendantOf(webIpView, scrollView))

        // 5. 最下方必須為關閉 APP 功能按鈕
        val scrollContent = root.findViewById<LinearLayout>(R.id.menu_scroll_content)
        val exitBtn = root.findViewById<Button>(R.id.btn_exit_app)
        assertTrue("btn_exit_app must be inside ScrollView", isDescendantOf(exitBtn, scrollView))
        assertEquals("🚪 關閉 APP", exitBtn.text.toString())
        assertEquals(exitBtn, scrollContent.getChildAt(scrollContent.childCount - 1))

        // 捲動到最底部後，可視範圍應涵蓋 btn_exit_app
        val maxScroll = (scrollContent.height - scrollView.height).coerceAtLeast(0)
        assertTrue("ScrollView should be scrollable when all items are present", maxScroll > 0)
        scrollView.scrollTo(0, maxScroll)
        assertTrue(
            "Scrolling to bottom must reveal btn_exit_app",
            exitBtn.bottom <= scrollView.scrollY + scrollView.height + 2
        )
    }

    @Test
    @Config(sdk = [28], qualifiers = "w720dp-h300dp-land-xxhdpi")
    fun `compact newer oppo screen still renders channel list and allows scrolling to exit button`() {
        // 模擬新版 OPPO 手機較窄橫屏高度 (300dp @ xxhdpi = 900px)
        val (_, fragment) = mountAndLayout(2160, 900)
        val root = fragment.requireView()

        val currentCard = root.findViewById<View>(R.id.menuCurrentChannelCard)
        currentCard.visibility = View.VISIBLE
        val sidebar = root.findViewById<View>(R.id.sidebar_container)
        sidebar.measure(
            View.MeasureSpec.makeMeasureSpec(sidebar.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY)
        )
        sidebar.layout(0, 0, sidebar.width, 900)

        val scrollView = root.findViewById<ScrollView>(R.id.menu_scroll_view)
        val channelListBtn = root.findViewById<Button>(R.id.channel_list)
        assertTrue("ScrollView must not collapse on compact screens (height=${scrollView.height})", scrollView.height >= 500)
        assertTrue("channel_list must remain visible above fold", channelListBtn.top < scrollView.height)
    }
}
