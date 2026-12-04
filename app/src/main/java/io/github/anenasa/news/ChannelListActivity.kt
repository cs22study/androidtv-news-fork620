package io.github.anenasa.news

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class ChannelListActivity : AppCompatActivity() {
    private data class ChannelEntry(
        var index: Int,
        val uid: String,
        var name: String,
        var logo: String,
        var category: String,
        var isWatched: Boolean = false
    )

    private val allVisibleChannels = ArrayList<ChannelEntry>()
    private val filteredChannels = ArrayList<ChannelEntry>()
    private val channelNumArray = ArrayList<Int>()
    private val customCategories = ArrayList<String>()
    private var categories: List<String> = listOf(ChannelOrderManager.CATEGORY_ALL)
    private var selectedCategoryIndex: Int = 0
    private var selectedPos: Int = 0
    private var currentNum: Int = 0
    private var didLongPressOk: Boolean = false

    // 追蹤在此頁面進行的分類修改、隱藏、排序變動或新增頻道，返回 MainActivity 時一併套用持久化
    private val modifiedCategoryByUid = HashMap<String, String>()
    private val hiddenUids = HashSet<String>()
    private var hasOrderChange = false
    private val reorderedVisibleUids = ArrayList<String>()
    private val addedNewChannels = ArrayList<Bundle>()

    private lateinit var btnBack: Button
    private lateinit var btnManageInList: Button
    private lateinit var btnAddInList: Button
    private lateinit var recyclerView: RecyclerView
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var adapter: ChannelAdapter
    private lateinit var categoryTabContainer: LinearLayout
    private lateinit var categoryScrollView: HorizontalScrollView
    private lateinit var tvTitle: TextView
    private lateinit var tvEmptyCategory: TextView

    private val addChannelFromListLauncher = registerForActivityResult(StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null && !data.getBooleanExtra("delete", false)) {
            val customName = data.getStringExtra("customName").orEmpty()
            val customUrl = data.getStringExtra("customUrl").orEmpty()
            if (customUrl.isNotEmpty() || customName.isNotEmpty()) {
                val bundle = Bundle().apply {
                    putString("customName", customName)
                    putString("customUrl", customUrl)
                    putString("customFormat", data.getStringExtra("customFormat").orEmpty())
                    putString("customVolume", data.getStringExtra("customVolume").orEmpty())
                    putString("customHeader", data.getStringExtra("customHeader").orEmpty())
                    putString("customLogo", data.getStringExtra("customLogo").orEmpty())
                    putString("customCategory", data.getStringExtra("customCategory").orEmpty())
                    putBoolean("isHidden", data.getBooleanExtra("isHidden", false))
                }
                addedNewChannels.add(bundle)

                val newIndex = (allVisibleChannels.maxOfOrNull { it.index } ?: -1) + 1
                val newUid = "pending_new_${addedNewChannels.size}"
                val newCat = data.getStringExtra("customCategory").orEmpty()
                    .ifBlank { ChannelOrderManager.inferCategory(customName, customUrl) }
                if (!data.getBooleanExtra("isHidden", false)) {
                    allVisibleChannels.add(
                        ChannelEntry(
                            index = newIndex,
                            uid = newUid,
                            name = customName.ifEmpty { customUrl },
                            logo = data.getStringExtra("customLogo").orEmpty(),
                            category = newCat
                        )
                    )
                }
                rebuildCategoriesAndRefresh()
                Toast.makeText(this, "已新增頻道「$customName」", Toast.LENGTH_SHORT).show()
            }
        }
    }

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
        val isWatchedArray: BooleanArray = intentExtras.getBooleanArray("isWatchedArray") ?: booleanArrayOf()
        val logoArray: Array<String> = intentExtras.getStringArray("logoArray") ?: emptyArray()
        val categoryArray: Array<String> = intentExtras.getStringArray("categoryArray") ?: emptyArray()
        val uidArray: Array<String> = intentExtras.getStringArray("uidArray") ?: emptyArray()
        val customCatArray: Array<String> = intentExtras.getStringArray("customCategories") ?: emptyArray()
        customCategories.clear()
        customCategories.addAll(customCatArray)
        currentNum = intentExtras.getInt("currentNum")

        allVisibleChannels.clear()
        for (i in channelArray.indices) {
            val isHidden = if (i < isHiddenArray.size) isHiddenArray[i] else false
            if (!isHidden) {
                val chName = channelArray[i]
                val logo = if (i < logoArray.size) logoArray[i] else ""
                val rawCat = if (i < categoryArray.size) categoryArray[i] else ""
                val effectiveCat = rawCat.ifBlank { ChannelOrderManager.inferCategory(chName) }
                val uid = if (i < uidArray.size) uidArray[i] else "idx:$i"
                val watched = if (i < isWatchedArray.size) isWatchedArray[i] else false
                allVisibleChannels.add(ChannelEntry(i, uid, chName, logo, effectiveCat, watched))
            }
        }

        categories = ChannelOrderManager.buildCategoryTabs(
            allVisibleChannels.map { it.category },
            customCategories
        )

        btnBack = findViewById(R.id.btnBack)
        btnBack.setOnClickListener {
            finishWithEdits(RESULT_CANCELED, -1)
        }
        btnManageInList = findViewById(R.id.btnManageInList)
        btnManageInList.setOnClickListener {
            val pos = if (selectedPos in filteredChannels.indices) selectedPos else 0
            filteredChannels.getOrNull(pos)?.let { showManageChannelDialog(it) }
                ?: showCategoryManagerDialog()
        }
        btnAddInList = findViewById(R.id.btnAddInList)
        btnAddInList.setOnClickListener {
            launchAddChannel()
        }

        tvTitle = findViewById(R.id.tvTitle)
        tvEmptyCategory = findViewById(R.id.tvEmptyCategory)
        categoryTabContainer = findViewById(R.id.categoryTabContainer)
        categoryScrollView = findViewById(R.id.categoryScrollView)
        recyclerView = findViewById(R.id.channelListView)

        layoutManager = LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false)
        adapter = ChannelAdapter()
        recyclerView.layoutManager = layoutManager
        recyclerView.adapter = adapter
        recyclerView.itemAnimator = null

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishWithEdits(RESULT_CANCELED, -1)
            }
        })

        renderCategoryTabs()
        applyCategoryFilter(0)
        recyclerView.requestFocus()
    }

    private fun launchAddChannel() {
        val currentCat = categories.getOrNull(selectedCategoryIndex).orEmpty()
        val prefillCat = if (currentCat.isNotEmpty() && currentCat != ChannelOrderManager.CATEGORY_ALL) currentCat else ""
        val intent = Intent(this, ChannelInfoActivity::class.java).apply {
            putExtra("isNewChannel", true)
            putExtra("index", allVisibleChannels.size)
            putExtra("defaultUrl", "")
            putExtra("defaultName", "")
            putExtra("defaultFormat", "bv*[height<=1080]+ba/b")
            putExtra("defaultVolume", 1.0f)
            putExtra("defaultHeader", "")
            putExtra("defaultLogo", "")
            putExtra("defaultCategory", prefillCat)
            putExtra("customUrl", "")
            putExtra("customName", "")
            putExtra("customFormat", "")
            putExtra("customVolume", "")
            putExtra("customHeader", "")
            putExtra("customLogo", "")
            putExtra("customCategory", prefillCat)
            putExtra("isHidden", false)
            putExtra("width", 0)
            putExtra("height", 0)
        }
        addChannelFromListLauncher.launch(intent)
    }

    private fun showManageChannelDialog(entry: ChannelEntry) {
        val actions = arrayOf(
            "🏷️ 設定此頻道分類標籤",
            "⭐ 加入 / 移除「自訂喜愛」",
            "👁️ 隱藏此頻道 (移出總表)",
            "⬆️ 上移一位 (調整順序)",
            "⬇️ 下移一位 (調整順序)",
            "🔝 置頂到第 0 台 (開機快播)",
            "🗂️ 新增 / 管理分類群組",
            "➕ 在目前分類新增頻道"
        )
        AlertDialog.Builder(this)
            .setTitle("⚙️ 管理頻道：${entry.index}. ${entry.name}")
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> showChannelCategoryEditDialog(entry)
                    1 -> toggleEntryFavorite(entry)
                    2 -> hideEntryFromList(entry)
                    3 -> moveEntryInAllVisible(entry, -1)
                    4 -> moveEntryInAllVisible(entry, 1)
                    5 -> moveEntryToTop(entry)
                    6 -> showCategoryManagerDialog()
                    7 -> launchAddChannel()
                }
            }
            .setNegativeButton("關閉", null)
            .show()
    }

    private fun hideEntryFromList(entry: ChannelEntry) {
        hiddenUids.add(entry.uid)
        allVisibleChannels.removeAll { it.uid == entry.uid }
        rebuildCategoriesAndRefresh()
        Toast.makeText(this, "已隱藏「${entry.name}」（可於 Web 後台恢復顯示）", Toast.LENGTH_SHORT).show()
    }

    private fun showChannelCategoryEditDialog(entry: ChannelEntry) {
        val allCats = ChannelOrderManager.buildCategoryTabs(
            allVisibleChannels.map { it.category },
            customCategories
        ).filter { it != ChannelOrderManager.CATEGORY_ALL }

        val currentTags = ChannelOrderManager.parseCategoryTags(entry.category)
        val checked = BooleanArray(allCats.size) { idx ->
            currentTags.any { it.equals(allCats[idx], ignoreCase = true) }
        }
        val customInput = EditText(this).apply {
            hint = "選填新分類標籤 (逗號分隔)"
            setSingleLine()
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 12, 36, 8)
            addView(customInput)
        }

        AlertDialog.Builder(this)
            .setTitle("🏷️ 設定「${entry.name}」分類")
            .setMultiChoiceItems(allCats.toTypedArray(), checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setView(box)
            .setPositiveButton("儲存") { _, _ ->
                val selected = ArrayList<String>()
                allCats.forEachIndexed { idx, label ->
                    if (checked[idx]) selected.add(label)
                }
                ChannelOrderManager.parseCategoryTags(customInput.text.toString()).forEach { extra ->
                    if (selected.none { it.equals(extra, ignoreCase = true) }) {
                        selected.add(extra)
                    }
                    if (customCategories.none { it.equals(extra, ignoreCase = true) } &&
                        ChannelOrderManager.PRESET_CATEGORIES.none { it.equals(extra, ignoreCase = true) }
                    ) {
                        customCategories.add(extra)
                    }
                }
                val newCat = selected.joinToString(",")
                entry.category = newCat
                modifiedCategoryByUid[entry.uid] = newCat
                rebuildCategoriesAndRefresh()
                Toast.makeText(this, "已更新分類！", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toggleEntryFavorite(entry: ChannelEntry) {
        val tags = ChannelOrderManager.parseCategoryTags(entry.category).toMutableList()
        val removed = tags.removeAll { it.equals(ChannelOrderManager.CATEGORY_FAVORITE, ignoreCase = true) }
        if (!removed) {
            tags.add(ChannelOrderManager.CATEGORY_FAVORITE)
        }
        val newCat = tags.joinToString(",")
        entry.category = newCat
        modifiedCategoryByUid[entry.uid] = newCat
        rebuildCategoriesAndRefresh()
        Toast.makeText(
            this,
            if (!removed) "已加入「自訂喜愛」" else "已從「自訂喜愛」移除",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun moveEntryInAllVisible(entry: ChannelEntry, delta: Int) {
        val fromIdx = allVisibleChannels.indexOfFirst { it.uid == entry.uid }
        val toIdx = fromIdx + delta
        if (fromIdx < 0 || toIdx !in allVisibleChannels.indices) return
        val item = allVisibleChannels.removeAt(fromIdx)
        allVisibleChannels.add(toIdx, item)
        syncOrderEdits()
        rebuildCategoriesAndRefresh()
        val newPosInFiltered = filteredChannels.indexOfFirst { it.uid == entry.uid }.coerceAtLeast(0)
        moveSelectionTo(newPosInFiltered)
    }

    private fun moveEntryToTop(entry: ChannelEntry) {
        val fromIdx = allVisibleChannels.indexOfFirst { it.uid == entry.uid }
        if (fromIdx <= 0) return
        val item = allVisibleChannels.removeAt(fromIdx)
        allVisibleChannels.add(0, item)
        syncOrderEdits()
        rebuildCategoriesAndRefresh()
        val newPosInFiltered = filteredChannels.indexOfFirst { it.uid == entry.uid }.coerceAtLeast(0)
        moveSelectionTo(newPosInFiltered)
        Toast.makeText(this, "已將「${entry.name}」置頂到第 0 台！", Toast.LENGTH_SHORT).show()
    }

    private fun syncOrderEdits() {
        hasOrderChange = true
        reorderedVisibleUids.clear()
        allVisibleChannels.forEachIndexed { idx, item ->
            item.index = idx
            reorderedVisibleUids.add(item.uid)
        }
    }

    private fun showCategoryManagerDialog() {
        val edit = EditText(this).apply {
            hint = "輸入新分類名稱 (例如：體育台、音樂台)"
            setSingleLine()
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 8)
            addView(edit)
        }
        AlertDialog.Builder(this)
            .setTitle("🗂️ 新增自訂頻道分類")
            .setView(container)
            .setPositiveButton("新增分類") { _, _ ->
                val catName = edit.text.toString().trim()
                if (catName.isNotEmpty() &&
                    categories.none { it.equals(catName, ignoreCase = true) }
                ) {
                    customCategories.add(catName)
                    rebuildCategoriesAndRefresh()
                    val newIdx = categories.indexOfFirst { it.equals(catName, ignoreCase = true) }
                    if (newIdx >= 0) applyCategoryFilter(newIdx)
                    Toast.makeText(this, "已新增分類「$catName」", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun rebuildCategoriesAndRefresh() {
        val prevCatName = categories.getOrNull(selectedCategoryIndex) ?: ChannelOrderManager.CATEGORY_ALL
        categories = ChannelOrderManager.buildCategoryTabs(
            allVisibleChannels.map { it.category },
            customCategories
        )
        renderCategoryTabs()
        val nextCatIdx = categories.indexOfFirst { it.equals(prevCatName, ignoreCase = true) }.coerceAtLeast(0)
        applyCategoryFilter(nextCatIdx)
    }

    private fun moveSelectionTo(pos: Int) {
        if (filteredChannels.isEmpty()) {
            selectedPos = -1
            return
        }
        val clamped = pos.coerceIn(0, filteredChannels.size - 1)
        val prevPos = selectedPos
        selectedPos = clamped
        if (prevPos in filteredChannels.indices && prevPos != clamped) {
            adapter.notifyItemChanged(prevPos)
        }
        adapter.notifyItemChanged(clamped)
        recyclerView.scrollToPosition(clamped)
        recyclerView.post {
            recyclerView.findViewHolderForAdapterPosition(clamped)?.itemView?.requestFocus()
        }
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
                setPadding(24, 10, 24, 10)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = 10
                }
                layoutParams = lp
                setOnClickListener {
                    applyCategoryFilter(idx)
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
            recyclerView.visibility = View.GONE
            selectedPos = -1
        } else {
            tvEmptyCategory.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
            val targetSelection = channelNumArray.indexOf(currentNum).coerceAtLeast(0)
            selectedPos = targetSelection
        }

        adapter.notifyDataSetChanged()
        if (filteredChannels.isNotEmpty() && selectedPos >= 0) {
            recyclerView.scrollToPosition(selectedPos)
        }
        updateCategoryTabStyles()
    }

    private fun switchCategoryByOffset(offset: Int) {
        if (categories.size <= 1) return
        applyCategoryFilter(selectedCategoryIndex + offset)
    }

    private fun selectChannel(channelNum: Int) {
        finishWithEdits(RESULT_OK, channelNum)
    }

    private fun finishWithEdits(resultCode: Int, channelNum: Int) {
        val hasEdits = modifiedCategoryByUid.isNotEmpty() ||
            hiddenUids.isNotEmpty() ||
            hasOrderChange ||
            addedNewChannels.isNotEmpty() ||
            customCategories.isNotEmpty()

        val returnIntent = Intent().apply {
            if (channelNum >= 0) {
                putExtra("channelNum", channelNum)
            }
            putExtra("hasEdits", hasEdits)
            if (modifiedCategoryByUid.isNotEmpty()) {
                putExtra("modifiedUids", modifiedCategoryByUid.keys.toTypedArray())
                putExtra("modifiedCats", modifiedCategoryByUid.values.toTypedArray())
            }
            if (hiddenUids.isNotEmpty()) {
                putExtra("hiddenUids", hiddenUids.toTypedArray())
            }
            if (hasOrderChange) {
                putExtra("reorderedUids", reorderedVisibleUids.toTypedArray())
            }
            if (addedNewChannels.isNotEmpty()) {
                putParcelableArrayListExtra("addedChannels", addedNewChannels)
            }
            putExtra("customCategories", customCategories.toTypedArray())
        }
        setResult(if (resultCode == RESULT_OK) RESULT_OK else RESULT_CANCELED, returnIntent)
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
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                    filteredChannels.getOrNull(selectedPos)?.let {
                        showManageChannelDialog(it)
                    } ?: showCategoryManagerDialog()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (event.repeatCount == 0) {
                        didLongPressOk = false
                    }
                    if (event.isLongPress && !didLongPressOk) {
                        didLongPressOk = true
                        filteredChannels.getOrNull(selectedPos)?.let {
                            showManageChannelDialog(it)
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    if (filteredChannels.isNotEmpty()) {
                        val firstVisible = layoutManager.findFirstVisibleItemPosition().coerceAtLeast(0)
                        val lastVisible = layoutManager.findLastVisibleItemPosition().coerceAtLeast(firstVisible)
                        val pageSize = (lastVisible - firstVisible).coerceAtLeast(1)
                        val targetPosition = if (event.keyCode == KeyEvent.KEYCODE_CHANNEL_UP) {
                            (selectedPos - pageSize).coerceAtLeast(0)
                        } else {
                            (selectedPos + pageSize).coerceAtMost(filteredChannels.size - 1)
                        }
                        moveSelectionTo(targetPosition)
                    }
                    return true
                }
            }
        } else if (event.action == KeyEvent.ACTION_UP) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (!didLongPressOk) {
                        if (btnBack.hasFocus()) {
                            finishWithEdits(RESULT_CANCELED, -1)
                            return true
                        }
                        val pos = selectedPos
                        if (pos in channelNumArray.indices) {
                            selectChannel(channelNumArray[pos])
                            return true
                        }
                    }
                    didLongPressOk = false
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private inner class ChannelViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val root: LinearLayout = itemView.findViewById(R.id.channelItemRoot)
        val focusArrow: TextView = itemView.findViewById(R.id.channelFocusArrow)
        val logoView: ImageView = itemView.findViewById(R.id.channelLogo)
        val titleView: TextView = itemView.findViewById(R.id.channelTitle)
        val categoryView: TextView = itemView.findViewById(R.id.channelCategoryBadge)
        val watchedTag: TextView = itemView.findViewById(R.id.channelWatchedTag)
        val playingTag: TextView = itemView.findViewById(R.id.channelPlayingTag)
    }

    private inner class ChannelAdapter : RecyclerView.Adapter<ChannelViewHolder>() {
        override fun getItemCount(): Int = filteredChannels.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.mylistview, parent, false)
            return ChannelViewHolder(view)
        }

        override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
            val entry = filteredChannels[position]
            val isHighlighted = (position == selectedPos)

            holder.root.setBackgroundResource(
                if (isHighlighted) R.drawable.channel_item_selected else R.drawable.channel_item_selector
            )
            holder.focusArrow.visibility = if (isHighlighted) View.VISIBLE else View.GONE
            holder.titleView.setTextColor(if (isHighlighted) Color.WHITE else Color.parseColor("#E2E8F0"))

            holder.titleView.text = "${entry.index}. ${entry.name}"
            val tags = ChannelOrderManager.parseCategoryTags(entry.category)
            if (tags.isNotEmpty()) {
                holder.categoryView.text = tags.joinToString(" · ")
                holder.categoryView.visibility = View.VISIBLE
            } else {
                holder.categoryView.visibility = View.GONE
            }

            val isPlaying = (entry.index == currentNum)
            holder.playingTag.visibility = if (isPlaying) View.VISIBLE else View.GONE
            holder.watchedTag.visibility = if (entry.isWatched && !isPlaying) View.VISIBLE else View.GONE

            ChannelLogoLoader.loadInto(
                this@ChannelListActivity,
                holder.logoView,
                entry.logo,
                entry.name,
                entry.category
            )

            holder.itemView.setOnClickListener {
                val adapterPos = holder.bindingAdapterPosition
                if (adapterPos in channelNumArray.indices) {
                    selectedPos = adapterPos
                    selectChannel(channelNumArray[adapterPos])
                }
            }
            holder.itemView.setOnLongClickListener {
                val adapterPos = holder.bindingAdapterPosition
                filteredChannels.getOrNull(adapterPos)?.let {
                    moveSelectionTo(adapterPos)
                    showManageChannelDialog(it)
                    true
                } ?: false
            }
        }
    }

    companion object {
        const val TAG = "ChannelListActivity"
    }
}
