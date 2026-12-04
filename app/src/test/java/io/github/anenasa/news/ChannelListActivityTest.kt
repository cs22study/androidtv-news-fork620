package io.github.anenasa.news

import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land-xhdpi", application = android.app.Application::class)
class ChannelListActivityTest {

    private fun buildSampleIntent(): Intent {
        val names = Array(24) { i ->
            when {
                i < 14 -> "新聞台測試_$i"
                i < 16 -> "財經台測試_$i"
                i < 21 -> "綜合台測試_$i"
                else -> "LiveCam 景點_$i"
            }
        }
        val categories = Array(24) { i ->
            when {
                i < 14 -> "新聞台"
                i < 16 -> "財經台"
                i < 21 -> "綜合台"
                else -> "即時路況/景點 LiveCam"
            }
        }
        val watched = BooleanArray(24) { i -> i == 2 }
        return Intent().apply {
            putExtra("nameArray", names)
            putExtra("isHiddenArray", BooleanArray(24) { false })
            putExtra("isWatchedArray", watched)
            putExtra("logoArray", Array(24) { "" })
            putExtra("categoryArray", categories)
            putExtra("uidArray", Array(24) { "uid_$it" })
            putExtra("customCategories", emptyArray<String>())
            putExtra("currentNum", 0)
        }
    }

    private fun layoutAndIdle(activity: ChannelListActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        val decor = activity.window.decorView
        val wSpec = View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)
        decor.measure(wSpec, hSpec)
        decor.layout(0, 0, 1280, 720)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `channel list renders visible channel titles under category bar and switches categories`() {
        val controller = Robolectric.buildActivity(ChannelListActivity::class.java, buildSampleIntent())
            .create()
            .start()
            .resume()
            .visible()
        val activity = controller.get()
        layoutAndIdle(activity)

        val tvTitle = activity.findViewById<TextView>(R.id.tvTitle)
        assertEquals("📺 頻道總表 (共 24 台)", tvTitle.text.toString())

        val tabContainer = activity.findViewById<LinearLayout>(R.id.categoryTabContainer)
        assertTrue("Category tabs should render", tabContainer.childCount >= 5)

        val recyclerView = activity.findViewById<RecyclerView>(R.id.channelListView)
        assertEquals(View.VISIBLE, recyclerView.visibility)
        assertTrue("RecyclerView height must be positive, was ${recyclerView.height}", recyclerView.height > 300)
        assertTrue("RecyclerView must render visible rows, childCount=${recyclerView.childCount}", recyclerView.childCount > 0)

        val firstRow = recyclerView.getChildAt(0)
        val firstTitle = firstRow.findViewById<TextView>(R.id.channelTitle)
        assertTrue("Row height must be > 0, was ${firstRow.height}", firstRow.height > 0)
        assertTrue("Title width must be > 0, was ${firstTitle.width}", firstTitle.width > 0)
        assertTrue("Title height must be > 0, was ${firstTitle.height}", firstTitle.height > 0)
        assertEquals("0. 新聞台測試_0", firstTitle.text.toString())

        val thirdRow = recyclerView.getChildAt(2)
        val watchedBadge = thirdRow.findViewById<TextView>(R.id.channelWatchedTag)
        assertEquals(View.VISIBLE, watchedBadge.visibility)

        // Switch from 全部 -> 新聞台 -> 財經台 using DPAD_RIGHT
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        layoutAndIdle(activity)

        assertEquals("📺 財經台 (共 2 台)", tvTitle.text.toString())
        assertEquals(2, recyclerView.adapter?.itemCount)
        assertEquals(2, recyclerView.childCount)
        val financeFirstTitle = recyclerView.getChildAt(0).findViewById<TextView>(R.id.channelTitle)
        assertEquals("14. 財經台測試_14", financeFirstTitle.text.toString())
    }
}
