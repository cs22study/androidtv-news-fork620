package io.github.anenasa.news

import android.view.LayoutInflater
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w640dp-h360dp-land-xxhdpi", application = android.app.Application::class)
class MainActivityUxTest {

    @Test
    fun `channel banner default duration is 3 seconds`() {
        assertEquals(3000L, MainActivity.CHANNEL_BANNER_DURATION_MS)
    }

    @Test
    fun `swipe gesture maps up to prev, down and left to next, right to menu`() {
        val threshold = 100f

        // 向上滑 (dy < 0) -> 順序減台數字
        assertEquals(
            MainActivity.TouchGestureAction.PREV_CHANNEL,
            MainActivity.classifySwipeGesture(dx = 10f, dy = -160f, thresholdPx = threshold)
        )
        // 向下滑 (dy > 0) -> 順序增加台數字
        assertEquals(
            MainActivity.TouchGestureAction.NEXT_CHANNEL,
            MainActivity.classifySwipeGesture(dx = -15f, dy = 160f, thresholdPx = threshold)
        )
        // 向右滑 (dx > 0) -> 拉出左側功能選單
        assertEquals(
            MainActivity.TouchGestureAction.OPEN_MENU,
            MainActivity.classifySwipeGesture(dx = 180f, dy = 20f, thresholdPx = threshold)
        )
        // 向左滑 (dx < 0) -> 順序增加換台
        assertEquals(
            MainActivity.TouchGestureAction.NEXT_CHANNEL,
            MainActivity.classifySwipeGesture(dx = -180f, dy = -15f, thresholdPx = threshold)
        )
        // 位移小於門檻不觸發滑動
        assertEquals(
            MainActivity.TouchGestureAction.NONE,
            MainActivity.classifySwipeGesture(dx = 30f, dy = -40f, thresholdPx = threshold)
        )
    }

    @Test
    fun `tap zone preserves left prev, center menu, right next`() {
        assertEquals(
            MainActivity.TouchGestureAction.PREV_CHANNEL,
            MainActivity.resolveTapZoneAction(x = 100f, width = 1200, invertButtons = false)
        )
        assertEquals(
            MainActivity.TouchGestureAction.OPEN_MENU,
            MainActivity.resolveTapZoneAction(x = 600f, width = 1200, invertButtons = false)
        )
        assertEquals(
            MainActivity.TouchGestureAction.NEXT_CHANNEL,
            MainActivity.resolveTapZoneAction(x = 1050f, width = 1200, invertButtons = false)
        )
        assertEquals(
            MainActivity.TouchGestureAction.NEXT_CHANNEL,
            MainActivity.resolveTapZoneAction(x = 100f, width = 1200, invertButtons = true)
        )
    }

    @Test
    fun `preference_layout text sizes match channel list proportions`() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).create().get()
        val inflater = LayoutInflater.from(activity)
        val prefView = inflater.inflate(R.layout.preference_layout, null)
        val channelRow = inflater.inflate(R.layout.mylistview, null)

        val prefTitle = prefView.findViewById<TextView>(android.R.id.title)
        val prefSummary = prefView.findViewById<TextView>(android.R.id.summary)
        val channelTitle = channelRow.findViewById<TextView>(R.id.channelTitle)

        // preference_layout 標題與頻道總表頻道名稱同為 18sp，副標為 13sp
        assertEquals(channelTitle.textSize, prefTitle.textSize, 0.1f)
        val density = activity.resources.displayMetrics.scaledDensity
        assertEquals(18f, prefTitle.textSize / density, 0.1f)
        assertEquals(13f, prefSummary.textSize / density, 0.1f)
    }
}
