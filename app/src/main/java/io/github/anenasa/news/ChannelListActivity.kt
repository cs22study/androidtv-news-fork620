package io.github.anenasa.news

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

class ChannelListActivity : Activity() {
    private data class ChannelEntry(
        val index: Int,
        val name: String,
        val logo: String,
        val category: String
    )

    private val allVisibleChannels = ArrayList<ChannelEntry>()
    private val filteredChannels = ArrayList<ChannelEntry>()
    private val channelNumArray = ArrayList<Int>()
    private var categories: List<String> = listOf(ChannelOrderManager.CATEGORY_ALL)
    private var selectedCategoryIndex: Int = 0
    private var selectedPos: Int = 0
    private var currentNum: Int = 0

    private lateinit var btnBack: Button
    private lateinit var listView: ListView
    private lateinit var adapter: ChannelAdapter
    private lateinit var categoryTabContainer: LinearLayout
    private lateinit var categoryScrollView: HorizontalScrollView
    private lateinit var tvTitle: TextView
    private lateinit var tvEmptyCategory: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_channel_list)
        val intentExtras = intent.extras ?: run {
            Toast.makeText(this, "Error: intentExtras is null", Toast.LENGTH_SHORT).show()
            Log.e(TAG, "Error: intentExtras is null")
            finish()
            return
        }
        val channelArray: Array<String> = intentExtras.getStringArray("nameArray") ?: run {
            Toast.makeText(this, "Error: channelArray is null", Toast.LENGTH_SHORT).show()
            Log.e(TAG, "Error: channelArray is null")
            finish()
            return
        }
        val isHiddenArray: BooleanArray = intentExtras.getBooleanArray("isHiddenArray") ?: booleanArrayOf()
        val logoArray: Array<String> = intentExtras.getStringArray("logoArray") ?: emptyArray()
        val categoryArray: Array<String> = intentExtras.getStringArray("categoryArray") ?: emptyArray()
        currentNum = intentExtras.getInt("currentNum")

        allVisibleChannels.clear()
        for (i in channelArray.indices) {
            val isHidden = if (i < isHiddenArray.size) isHiddenArray[i] else false
            if (!isHidden) {
                val logo = if (i < logoArray.size) logoArray[i] else ""
                val category = if (i < categoryArray.size) categoryArray[i] else ""
                allVisibleChannels.add(ChannelEntry(i, channelArray[i], logo, category))
            }
        }

        categories = ChannelOrderManager.buildCategoryTabs(allVisibleChannels.map { it.category })

        btnBack = findViewById(R.id.btnBack)
        btnBack.setOnClickListener {
            finish()
        }
        tvTitle = findViewById(R.id.tvTitle)
        tvEmptyCategory = findViewById(R.id.tvEmptyCategory)
        categoryTabContainer = findViewById(R.id.categoryTabContainer)
        categoryScrollView = findViewById(R.id.categoryScrollView)
        listView = findViewById(R.id.channelListView)

        adapter = ChannelAdapter()
        listView.apply {
            itemsCanFocus = false
            setAdapter(adapter)
            setOnItemClickListener { _: AdapterView<*>?, _: View?, i: Int, _: Long ->
                if (i in channelNumArray.indices) {
                    moveSelectionTo(i)
                    selectChannel(channelNumArray[i])
                }
            }
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (position != selectedPos && position in filteredChannels.indices) {
                        selectedPos = position
                        setItemChecked(position, true)
                        this@ChannelListActivity.adapter.notifyDataSetChanged()
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        renderCategoryTabs()
        applyCategoryFilter(0)
        listView.requestFocus()
    }

    private fun moveSelectionTo(pos: Int) {
        if (filteredChannels.isEmpty()) {
            selectedPos = -1
            return
        }
        val clamped = pos.coerceIn(0, filteredChannels.size - 1)
        selectedPos = clamped
        listView.requestFocus()
        listView.setSelection(clamped)
        listView.setItemChecked(clamped, true)
        adapter.notifyDataSetChanged()
    }

    private fun renderCategoryTabs() {
        categoryTabContainer.removeAllViews()
        categories.forEachIndexed { idx, catName ->
            val count = if (catName == ChannelOrderManager.CATEGORY_ALL) {
                allVisibleChannels.size
            } else {
                allVisibleChannels.count { ChannelOrderManager.matchesCategory(it.category, catName) }
            }
            val pill = TextView(this).apply {
                text = "$catName ($count)"
                textSize = 14f
                isFocusable = false
                isClickable = true
                setPadding(26, 12, 26, 12)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = 12
                }
                layoutParams = lp
                setOnClickListener {
                    applyCategoryFilter(idx)
                    listView.requestFocus()
                }
            }
            categoryTabContainer.addView(pill)
        }
        updateCategoryTabStyles()
    }

    private fun updateCategoryTabStyles() {
        for (i in 0 until categoryTabContainer.childCount) {
            val child = categoryTabContainer.getChildAt(i) as? TextView ?: continue
            val isSelected = (i == selectedCategoryIndex)
            val bg = GradientDrawable().apply {
                cornerRadius = 28f
                if (isSelected) {
                    setColor(Color.parseColor("#2563EB"))
                    setStroke(2, Color.parseColor("#60A5FA"))
                } else {
                    setColor(Color.parseColor("#1E293B"))
                    setStroke(1, Color.parseColor("#334155"))
                }
            }
            child.background = bg
            child.setTextColor(if (isSelected) Color.WHITE else Color.parseColor("#CBD5E1"))
            child.setTypeface(null, if (isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)

            if (isSelected) {
                categoryScrollView.post {
                    val scrollX = (child.left - (categoryScrollView.width - child.width) / 2).coerceAtLeast(0)
                    categoryScrollView.smoothScrollTo(scrollX, 0)
                }
            }
        }
    }

    private fun applyCategoryFilter(catIndex: Int) {
        if (categories.isEmpty()) return
        selectedCategoryIndex = ((catIndex % categories.size) + categories.size) % categories.size
        val targetCat = categories[selectedCategoryIndex]

        filteredChannels.clear()
        channelNumArray.clear()
        for (entry in allVisibleChannels) {
            if (ChannelOrderManager.matchesCategory(entry.category, targetCat)) {
                filteredChannels.add(entry)
                channelNumArray.add(entry.index)
            }
        }

        val titlePrefix = if (targetCat == ChannelOrderManager.CATEGORY_ALL) {
            "📺 頻道總表"
        } else {
            "📺 $targetCat"
        }
        tvTitle.text = "$titlePrefix (共 ${filteredChannels.size} 台)"

        if (filteredChannels.isEmpty()) {
            tvEmptyCategory.visibility = View.VISIBLE
            listView.visibility = View.GONE
            selectedPos = -1
        } else {
            tvEmptyCategory.visibility = View.GONE
            listView.visibility = View.VISIBLE
            val targetSelection = channelNumArray.indexOf(currentNum).coerceAtLeast(0)
            moveSelectionTo(targetSelection)
        }

        adapter.notifyDataSetChanged()
        updateCategoryTabStyles()
    }

    private fun switchCategoryByOffset(offset: Int) {
        if (categories.size <= 1) return
        applyCategoryFilter(selectedCategoryIndex + offset)
        listView.requestFocus()
    }

    private fun selectChannel(channelNum: Int) {
        val returnIntent = Intent().apply {
            putExtra("channelNum", channelNum)
        }
        setResult(RESULT_OK, returnIntent)
        finish()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (filteredChannels.isNotEmpty()) {
                        val nextPos = if (selectedPos <= 0) filteredChannels.size - 1 else selectedPos - 1
                        moveSelectionTo(nextPos)
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (filteredChannels.isNotEmpty()) {
                        val nextPos = if (selectedPos >= filteredChannels.size - 1) 0 else selectedPos + 1
                        moveSelectionTo(nextPos)
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    switchCategoryByOffset(-1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    switchCategoryByOffset(1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (btnBack.hasFocus()) {
                        finish()
                        return true
                    }
                    val pos = if (selectedPos in channelNumArray.indices) selectedPos else listView.selectedItemPosition
                    if (pos != AdapterView.INVALID_POSITION && pos in channelNumArray.indices) {
                        selectChannel(channelNumArray[pos])
                        return true
                    }
                }
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    if (filteredChannels.isNotEmpty()) {
                        val firstVisible = listView.firstVisiblePosition
                        val lastVisible = listView.lastVisiblePosition
                        val pageSize = (lastVisible - firstVisible).coerceAtLeast(1)
                        val targetPosition = if (event.keyCode == KeyEvent.KEYCODE_CHANNEL_UP) {
                            (selectedPos - pageSize).coerceAtLeast(0)
                        } else { // KEYCODE_CHANNEL_DOWN
                            (selectedPos + pageSize).coerceAtMost(filteredChannels.size - 1)
                        }
                        moveSelectionTo(targetPosition)
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private inner class ChannelAdapter : BaseAdapter() {
        override fun getCount(): Int = filteredChannels.size
        override fun getItem(position: Int): Any = filteredChannels[position]
        override fun getItemId(position: Int): Long = filteredChannels[position].index.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(this@ChannelListActivity)
                .inflate(R.layout.mylistview, parent, false)
            val entry = filteredChannels[position]
            val isHighlighted = (position == selectedPos)

            val root = view.findViewById<LinearLayout>(R.id.channelItemRoot)
            val focusArrow = view.findViewById<TextView>(R.id.channelFocusArrow)
            val logoView = view.findViewById<ImageView>(R.id.channelLogo)
            val titleView = view.findViewById<TextView>(R.id.channelTitle)
            val categoryView = view.findViewById<TextView>(R.id.channelCategoryBadge)
            val playingTag = view.findViewById<TextView>(R.id.channelPlayingTag)

            root.setBackgroundResource(
                if (isHighlighted) R.drawable.channel_item_selected else R.drawable.channel_item_selector
            )
            focusArrow.visibility = if (isHighlighted) View.VISIBLE else View.GONE
            titleView.setTextColor(if (isHighlighted) Color.WHITE else Color.parseColor("#E2E8F0"))

            titleView.text = "${entry.index}. ${entry.name}"
            val tags = ChannelOrderManager.parseCategoryTags(entry.category)
            if (tags.isNotEmpty()) {
                categoryView.text = tags.joinToString(" · ")
                categoryView.visibility = View.VISIBLE
            } else {
                categoryView.visibility = View.GONE
            }
            playingTag.visibility = if (entry.index == currentNum) View.VISIBLE else View.GONE

            ChannelLogoLoader.loadInto(
                this@ChannelListActivity,
                logoView,
                entry.logo,
                entry.name,
                entry.category
            )
            return view
        }
    }

    companion object {
        const val TAG = "ChannelListActivity"
    }
}
