# 新聞直播 fork620 - 專案改善與後續工作建議 (TODO List)

本文件依據「新聞直播 fork620 APP」的 Hub-and-Spoke 系統架構與 5 大開發原則，整理本日完成之重大升級，並針對使用者體驗、串流穩定度、多端同步與介面美化提出具體可落地之改善項目。

---

## 📅 版本升級與實機測試工作紀錄 (v6.2.5 ~ v6.2.9)

- **2026-12-14 — v6.2.9 OPPO R11s Plus 實機驗收通過與操作手冊／圖解發布**：
  - 於 OPPO R11s Plus (`CPH1721`, `arm64-v8a`) 實機驗證通過 `v6.2.9` (`versionCode=60290`) 全部手機體驗升級：左側全捲動功能表、3 秒訊息列與返回鍵收合、18sp/13sp 設定字體與四向滑動手勢均運作順暢。
  - 產出新版 `v6.2.9` 操作手冊（`.docx` / `.pdf`）及 4 張圖解（`docs/guides/`），並同步更新專案技術文件。

- **2026-12-14 — OPPO R11s Plus 實機回饋三項 UX 編修 (`MainActivity.kt` / `preference_layout.xml`)**：
  - **訊息列 3 秒收起與返回鍵分層關閉**：將開台／切台下方頻道訊息列停留時間從 8 秒（加 READY 4 秒）縮減為 **3 秒 (`3000L`)**；按返回鍵時優先收合頻道訊息列、點播進度列或緩衝提示，不再直接跳出退出 APP 提醒。
  - **設定／頻道資訊字體與頻道總表對齊**：將共用之 `preference_layout.xml` 標題由 `30sp` 調為 **`18sp`**、副標由 `24sp` 調為 **`13sp`**，使手機版「頻道資訊」、「新增頻道」、「系統設定」文字大小與頻道總表相當。
  - **四向觸控滑動與點擊相容**：於 `MainActivity` 導入 `GestureDetector`＋位移判別（`向右滑` 開啟左側功能選單、`向左滑` 順序增加換台、`向上滑` 順序減台數字、`向下滑` 順序增加台數字），同時保留原本三等分點擊切換行為與點播進度列按鈕點擊保護。
- **2026-12-14 — OPPO 手機左側功能表適配編修 (`fragment_menu.xml` / `MenuFragment.kt`)**：
  - 針對 OPPO R11s Plus 與新版 OPPO 手機橫屏（含較大系統字體縮放）時，固定頂部標題／目前頻道卡片與固定底部區網網址佔滿垂直空間、導致中間「頻道總表」等項目無法顯示與捲動的問題進行版面重構。
  - 頂部標題 `📺 新聞直播 Fork620` 縮小為單行 `16sp`（`Fork620` 套用 `RelativeSizeSpan(0.6f)`，約為程式名稱的 60%）。
  - 將「目前頻道卡片」、「區網後台網址 (`menu_web_ip`)」及最底部的「🚪 關閉 APP (`btn_exit_app`)」全部納入 `ScrollView` 捲動軸內，並通過 `MenuFragmentTest` Robolectric 橫屏尺寸驗證。
- **2026-12-11 — v6.2.8 OPPO R11s Plus 實機測試通過 & 架構對照修正**：
  - 實機測試確認 **OPPO R11s Plus (`CPH1721`, Android 7.1.1)** 為 `arm64-v8a` 64 位元裝置；先前提報誤裝 `armeabi-v7a` Split APK 會觸發 Chaquopy `arm64-v8a` 原生模組與 32 位元執行檔錯配閃退，已於安裝對照表與 Release 說明修正為推薦 **`arm64-v8a`** 或 **`universal`**。
  - 實機安裝 `v6.2.8` (`versionCode=60280`, `arm64-v8a`) 後實測通過：**開啟 APP 啟動正常、觀看新聞直播順暢、退出 APP 功能正常**。
- **v6.2.8 — 頻道總覽 `RecyclerView` 修復與整理/查重後台**：
  - 將 `ChannelListActivity` 從 `ListView` 重構為 `RecyclerView` + `FrameLayout` + 水平 `LinearLayout`，徹底解決模擬器（BlueStacks）與電視盒只顯示分類數量、底下頻道列空白的問題，並通過 Robolectric 1280×720 排版驗證。
  - Web 後台新增「🧹 整理 / 查重 / 隱藏」分頁（`/api/channel/toggle_watched`、`/api/channels/cleanup`），支援自動比對重複 YouTube 網址、一鍵隱藏重複與已看過影片。
  - Chrome 擴充元件新增 [manager.html](file:///d:/志松資料/GAS程式AI運用小松資料區cs22study/新聞直播fork620/chrome-extension/manager.html) 雲端清單整理總管，並在 Gist 設定頁加入「👁️ 顯示 / 隱藏 Token」切換按鈕；自 v6.2.8 起所有 Release APK 檔名自動加上版本號。
- **v6.2.7 — GitHub Secret Gist 零成本線上收藏與 Chrome 擴充元件**：
  - 建立 Manifest V3 Chrome 擴充元件 (`chrome-extension/`) 與電視端 `OnlineFeedManager` 增量同步（支援 Secret Gist / JSON / CSV，不打亂前排順序）。
- **v6.2.5 ~ v6.2.6 — 核心操作、點播體驗與 Web 批次匯編**：
  - 實作頻道拖曳排序、台標 Logo、分類標籤與智慧自動分類、VOD 進度條／暫停繼續／0.5x~2.0x 倍速播放、左側選單「關於 APP」（致謝與更新入口）、以及 Web 批次匯編與定點排號重排。

---

## 📅 版本升級完成回顧 (v6.2.1 ~ v6.2.4)

1. **🆔 專屬獨立 Application ID 與雙軌並存架構 (v6.2.4 - 徹底解決原版衝突)**：
   - 啟用專屬 `applicationId = "io.github.cs22study.newsfork620"`，徹底消除與原作者版本的簽名衝突 (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`)。
   - 原版「新聞直播」與修改版「新聞直播 Fork620」可同時安裝在同一台電視盒、手機或模擬器上共存運行。
   - 建立專屬自動更新通道（對齊 `cs22study/androidtv-news-fork620` 倉庫），原版走原作者通道，彼此互不串擾。
   - 首次啟動自動轉移原版 `config.txt`、`custom.txt` 與搜尋歷史，辛苦建立的頻道 100% 零痛繼承。
2. **🎬 直屏短劇與 Shorts 自適應比例防變形 (v6.2.3 - 實機回饋深度優化)**：
   - 監聽 ExoPlayer `onVideoSizeChanged`，綜合考量旋轉度數與像素長寬比，預設 Mode 0 (Fit) 完美維持原生 9:16 直屏長寬比居中呈現，背景採用電影級深邃黑邊 (`#000000`)。
   - 支援三段比例模式（Fit 保持原比 / Stretch 強制全螢幕 / Crop 滿版裁切），支援左側選單按鈕、實體遙控器快捷鍵與 Web 虛擬遙控器一鍵切換並持久化記憶。
2. **⚡ YouTube 流行音樂與點播影片 (VOD) 緩衝卡頓徹底調校 (v6.2.3)**：
   - 客製化調校 ExoPlayer `DefaultLoadControl`（起播緩衝優化至 1.0 秒以加速啟動，重新緩衝優化至 2.5 秒，避免長時間轉圈等候）。
   - `MergingMediaSource` 啟用時間戳校準位移 (`adjustPeriodTimeOffsets=true`) 與持續時間修剪 (`clipDurations=true`)，消除音視軌分離流同步阻斷。
   - `DefaultHttpDataSource` 設定 15s 連線逾時與 Chrome Desktop 標頭，並將預設 YouTube 畫質限制為 `bv*[height<=1080]+ba/b`，避免電視盒拉取 4K 導致解碼卡頓。
3. **🎯 徹底修復頻道總覽選台無法切換 (v6.2.2 - 小米盒子 S 3代實測修復)**：
   - 排除 `ListView` 內部子視圖焦點攔截問題 (`itemsCanFocus = false`、`blocksDescendants`)，建立實體遙控器 `DPAD_CENTER` / `ENTER`、`OnItemClickListener` 與子項點擊三重安全觸發，徹底解決按 OK 無法跳台問題。
2. **📜 YouTube 搜尋歷史紀錄 (v6.2.2 - CSV 持久化儲存)**：
   - 自動將搜尋過的關鍵字儲存至 `youtube_search_history.csv`，內建「機場直播」、「流行音樂」、「穿越短劇」等熱門預設詞。
   - 電視端搜尋彈窗與 Web 後台皆支援一秒點擊標籤直接搜尋，省去遙控器繁瑣注音輸入。
3. **🚪 左側功能選單「退出 APP」 (v6.2.2)**：
   - 側邊欄最下方加入「🚪 退出 APP」功能鍵，點擊直接完全離開 APP，不再二次彈窗詢問。
4. **🌐 TVBox 風格區網遠端管理後台 (Local Web Admin)**：
   - 解決電視遙控器輸入文字痛苦難題，手機瀏覽器開啟 `http://[電視IP]:8080` 即刻管理。
   - 整合自給自足深色儀表板、頻道即時推播、config.txt 編輯器、Cookies 授權與虛擬遙控器。
5. **🎨 介面全域現代化美化**：
   - 左側抽屜選單字體由 `30sp` 調校至 `16sp`，引入壓克力磨砂邊欄與焦點光暈。
   - 頻道總表 (`ChannelListActivity`) 移除 `30sp` 巨大文字，改為舒適 `17sp` 搭配高對比圓角焦點卡片 (`channel_item_selector.xml`)。
   - 新增與設定頻道頁面全數增設頂部「⮌ 返回」與「💾 完成」按鈕，完美支援滑鼠與觸控操作。
6. **🔑 永久固化正式發行簽名金鑰 (覆蓋更新防護)**：
   - 生成持久 `keystore.jks` 納入版控，遞增 `versionCode 60220`，徹底解決 CI 動態金鑰導致之 `INSTALL_FAILED_UPDATE_INCOMPATIBLE` 安裝錯誤。
7. **🔄 自動與手動更新檢查機制**：
   - 啟動時非同步靜默檢查，設定頁面支援手動檢查更新並一鍵跳轉 GitHub Releases。
8. **💾 四重頻道清單持久化與 Web 一鍵匯出/匯入**：
   - 建立「外部目錄 + 內部私有目錄 + SharedPreferences + 滾動備份 (.bak)」四重防護，保證 APK 更新升級頻道零遺失。
   - Web 後台提供一鍵下載 `news_channels_backup.json` 與一鍵檔案/貼上匯入功能。

---

## 🚀 未來推進與改善建議清單 (TODO List)

### 優先級一：核心操作與頻道管理強化 (近期推薦 - 已完成實作)

- [x] **1. 頻道自訂排序與拖曳重排 (Drag & Drop Reordering)**
  - **說明**：在 Web 後台頻道列表加入拖曳把手（支援桌機滑鼠拖曳、手機觸控拖曳與 ▲/▼ 微調按鈕），可直接拖拉調整頻道先後順序，並透過 `custom.txt` 的 `channelOrder` 持久化同步更新電視端頻道號碼。
  - **好處**：電視盒使用者可隨心所欲將最常看的 3~5 台排在最前方（0~4 台），開機直接秒播。

- [x] **2. 頻道台標/圖示支援 (Channel Logo / Icon)**
  - **說明**：在 `config.txt`、`custom.txt` 與頻道物件中擴充 `logo` 欄位（支援 HTTP/HTTPS 圖片網址、本地檔案、`res:` 內建圖庫資源及自動生成文字徽章），並在頻道總表 (`ChannelListActivity`)、左側選單 (`MenuFragment`) 與切台資訊列 (`MainActivity` OSD Banner) 顯示頻道電視台 Logo。
  - **好處**：大幅提升電視觀看之視覺質感，老人家或小孩即使不讀文字也能一目了然電視台。

- [x] **3. 頻道分類標籤與群組切換 (Channel Categories / Tags)**
  - **說明**：擴充 `category` 多分類標籤欄位（內建 `新聞台`、`財經台`、`綜合台`、`即時路況/景點 LiveCam`、`自訂喜愛` 並支援自訂標籤與一鍵切換喜愛），在頻道總表與 Web 後台支援左右鍵 / 點擊快速切換分類過濾。
  - **好處**：當頻道數累積超過 30~50 台時，可透過左右鍵快速切換分類，避免在單一長列表中反覆翻頁。

---

### 優先級二：串流穩定度與播放體驗 (中期推薦)

- [ ] **4. 串流中斷自動重試與備用線路機制 (Auto-Reconnect & Fallback Streams)**
  - **說明**：部分網路直播（特別是 YouTube 24小時直播台或新聞台換時段）偶爾會發生緩衝中斷。加入指數退避（Exponential Backoff）自動重連機制（1s, 3s, 5s）。
  - **說明 2**：支援備用網址 `backupUrls: []`，若主串流連續失敗 3 次自動無縫切換至備用串流。
  - **好處**：看電視不中斷，免除手動重按切台的困擾。

- [ ] **5. 電子節目表 (EPG / Program Guide) 整合**
  - **說明**：串接台灣正版公視、東森、TVBS 等電視台之公開節目表 API，於切台時在畫面下方橫幅顯示「目前節目」與「下一節目」。
  - **好處**：觀看體驗完全比擬傳統第四台有線電視機上盒。

- [ ] **6. 睡眠定時關閉 / 閒置省電模式 (Sleep Timer)**
  - **說明**：在選單中加入「睡眠定時」（30 分鐘、60 分鐘、90 分鐘或夜間自動暫停）。
  - **好處**：睡前觀看新聞時，時間到達自動暫停播放，避免整夜播放浪費頻寬與電力。

---

### 優先級三：多端生態與零成本雲端同步 (遠期規劃)

- [x] **7. 零花費雲端同步與 Chrome 收藏擴充元件 (GitHub Secret Gist 方案)**
  - **說明**：遵循專案原則 4（零花費，僅用 GitHub Secret Gist API 與 Chrome 擴充元件）。
  - **實現方式**：
    - `chrome-extension/` 提供 Manifest V3 Chrome 擴充元件，瀏覽 YouTube 時一鍵抓取標題、正規化網址、縮圖 (`logo`) 與分類標籤（`短劇`、`學習`、`生活`、`AI應用` 等），透過 `gist` 權限 PAT 增量寫入 GitHub Secret Gist (`youtube_favorites.json`)，且電視不開機也能隨時收藏。
    - 電視端透過 `OnlineFeedManager`（設定頁、左側選單 `☁️ 下載線上收藏` 或 Web 後台 `/api/online_feed`）讀取 Gist API / JSON / CSV，安全增量附加新頻道至播放清單並自動註冊新分類，絕不打亂前排排序。
  - **好處**：多台電視盒可共用同一條 Secret Gist 收藏清單，電腦看到好影片隨時一鍵加入，電視開機自動或手動立即同步。

- [ ] **8. 手機端子母畫面 (Picture-in-Picture, PiP) 支援**
  - **說明**：在手機或平板上點按 Home 鍵返回桌面時，自動縮小為浮動小視窗繼續播放。
  - **好處**：使用者可以一邊回覆 LINE、看網頁，一邊收聽背景新聞直播。

- [ ] **9. 螢幕比例與填滿模式切換 (Aspect Ratio & Zoom Modes)**
  - **說明**：遙控器或介面支援切換「原始比例 (Fit)」、「等比填滿 (Fill/Crop)」、「16:9 延伸」。
  - **好處**：針對部分舊型 4:3 畫面或特殊直向直播串流提供最佳顯示效果。
