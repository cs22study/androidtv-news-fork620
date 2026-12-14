# 新聞直播 Fork620 - 多架構相容安裝檔與下載指引 (v6.2.9)

## 1. 設備相容性與專屬版本對照表

本專案支援全系列 Android 設備，涵蓋舊版 Android 7.1.1 手機、現代 Android 12~15 旗艦機、Google TV / 小米盒子電視盒，以及 PC 電腦模擬器。

**✨ 重要重大升級 (v6.2.4 ~ v6.2.9)**：本版本啟用專屬 Application ID（`io.github.cs22study.newsfork620`），與原作者版本完全隔離獨立；於 v6.2.7 加入 GitHub Secret Gist 線上收藏與 Chrome 擴充元件同步；於 v6.2.8 修復頻道總覽 `RecyclerView` 清單顯示並加入整理/查重後台；於 **v6.2.9 針對 OPPO R11s Plus 與新版手機全面優化左側全捲動功能表（單行縮放標題 + 捲動到底關閉 APP）、四向滑動手勢、3 秒訊息列與返回鍵收合、以及 18sp 一致化設定字體**！

請依據您的設備型號選擇下載最適版本：

| 設備類型 | 代表設備 | 系統版本 / 硬體架構 | 推薦下載檔案 | 下載連結 | 說明與優勢 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 🌟 **全設備通用 (首選推薦)** | 小米盒子 S、各廠牌手機、平板、電腦模擬器 | Android 6.0 ~ 15+ (雙架構) | **通用正式版 (Universal)** | [androidtv-news-fork620-v6.2.9-universal-release.apk](https://github.com/cs22study/androidtv-news-fork620/releases/download/v6.2.9/androidtv-news-fork620-v6.2.9-universal-release.apk) | 內含 32/64 位元完整庫，相容度 100%，不確定硬體選此版本 |
| 📱 **純 32 位元舊款電視盒 / 手機** | 僅支援 `armeabi-v7a` 之 32 位元電視盒 | 純 32-bit ARM (`armeabi-v7a`) | **32位元相容版 (armeabi-v7a)** | [androidtv-news-fork620-v6.2.9-armeabi-v7a-release.apk](https://github.com/cs22study/androidtv-news-fork620/releases/download/v6.2.9/androidtv-news-fork620-v6.2.9-armeabi-v7a-release.apk) | 僅供不支援 64 位元之純 32 位元系統使用（64 位元手機誤裝此版會與 Chaquopy 衝突閃退） |
| 🚀 **64 位元手機 / 電視盒** | **OPPO R11s Plus (Android 7.1.1)**、**OPPO 新版手機**、64 位元電視盒 | Android 7.1 ~ 15 (ARM64) | **64位元高速版 (arm64-v8a)** | [androidtv-news-fork620-v6.2.9-arm64-v8a-release.apk](https://github.com/cs22study/androidtv-news-fork620/releases/download/v6.2.9/androidtv-news-fork620-v6.2.9-arm64-v8a-release.apk) | OPPO R11s Plus 實機為 64 位元 Snapdragon 660（`arm64-v8a`），安裝此版或通用版方可穩定執行 |
| 💻 **電腦 Android 模擬器** | 雷電 / 夜神 / BlueStacks / MuMu | Windows PC (x86/x64) | **通用正式版 (Universal)** | [androidtv-news-fork620-v6.2.9-universal-release.apk](https://github.com/cs22study/androidtv-news-fork620/releases/download/v6.2.9/androidtv-news-fork620-v6.2.9-universal-release.apk) | 支援模擬器內部 ARM 二進制翻譯器，順暢運作 |

---

## 2. 原版與修改版雙軌並存架構與更新機制 (v6.2.4)

### 2.1 衝突原因剖析：
1. **原版與 Fork 版共用相同 Application ID (`io.github.anenasa.news`)**：
   - Android 系統視相同 Package Name 為同一應用。若電視盒上已裝原版（由原作者金鑰簽署），嘗試安裝修改版時，系統因簽名不匹配直接回傳 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，導致無法安裝。
2. **更新通道互串**：
   - 原版新聞直播 App 檢查原作者倉庫更新，若共用包名會造成版號混亂與更新失敗。

### 2.2 v6.2.4 雙軌並存解決方案：
1. **獨立 Application ID (`io.github.cs22study.newsfork620`)**：
   - 建立專屬 Package Name，Android 系統視為全新應用，**原版與修改版 100% 同時安裝並存**。
2. **專屬 APP 名稱「新聞直播 Fork620」**：
   - 桌面圖示名稱、左側選單與 Web 管理後台皆清楚標記為「新聞直播 Fork620」，視覺一目了然。
3. **專屬獨立更新通道**：
   - 啟動靜默更新檢查與設定手動檢查，全數指向 Fork620 官方倉庫 (`cs22study/androidtv-news-fork620`)。
4. **原版頻道無痛自動繼承**：
   - 首次啟動 Fork620 時，系統自動偵測並繼承原版在 `/sdcard/Android/data/io.github.anenasa.news/files/` 下的 `config.txt`、`custom.txt` 與搜尋歷史，辛苦建立的頻道一秒零痛轉移！

---

## 3. GitHub 發布頁面

* **GitHub Releases 最新版頁面**：  
  https://github.com/cs22study/androidtv-news-fork620/releases/tag/v6.2.9
* **所有發布版本列表**：  
  https://github.com/cs22study/androidtv-news-fork620/releases

---

## 4. v6.2.3 重大技術調校紀錄 (直屏防變形與 YouTube 緩衝卡頓解決方案)

### 4.1 直屏短劇橫向拉伸變形問題：
- **原因**：原有播放視圖 `playerView` 設置為 `match_parent` 滿版且無監聽影片實際維度，導致 9:16 直屏影片被拉伸為 16:9 扁平狀。
- **解決方案**：
  1. 在 `MainActivity.kt` 實作 ExoPlayer `onVideoSizeChanged`，綜合考量 `unappliedRotationDegrees`（90°/270° 旋轉角）與 `pixelWidthHeightRatio` 精確計算長寬比。
  2. 預設模式（Mode 0: 保持比例 Fit）動態調整 `SurfaceView` LayoutParams 居中縮放，兩側保留電影級深邃黑邊 (`#000000`)。
  3. 提供三段式比例切換（Fit 等比居中 / Stretch 強制全螢幕 / Crop 滿版裁切），支援左側選單、遙控器及 Web 後台一鍵循環切換。

### 4.2 YouTube 流行音樂與點播影片 (VOD) 播放數秒後卡頓問題：
- **原因**：
  1. YouTube 對非直播影片會進行動態頻寬節流 (Throttling)，若 ExoPlayer 的緩衝策略過於保守，在耗盡初段 buffer 後需漫長累積數秒資料才會重啟播放，造成轉圈卡死。
  2. 影音分軌 (DASH) 使用 `MergingMediaSource` 合併時未開啟時間戳校準，導致音訊與視訊軌道時間差拉大造成解碼器管線堵塞。
  3. 預設畫質拉取過高（4K/2K）超出低階電視盒 GPU 解碼能力。
- **解決方案**：
  1. 深度調校 `DefaultLoadControl`：起播緩衝由 2.5 秒降至 1.0 秒以加速即時秒開；二次起播緩衝降至 2.5 秒，最大緩衝設定 60 秒，並啟用時間優先緩衝策略 (`prioritizeTimeOverSizeThresholds = true`)。
  2. `MergingMediaSource` 啟用 `adjustPeriodTimeOffsets = true` 與 `clipDurations = true`，自動修整音視軌時間差，消除同步停滯。
  3. `DefaultHttpDataSource` 設定 15 秒連線與 20 秒讀取寬容逾時，支援跨協定重定向並加入現代 Chrome Desktop User-Agent 標頭。
  4. 預設 YouTube 畫質限制為 `bv*[height<=1080]+ba/b`，確保在 1080p 最佳畫質與極致流暢度之間取得完美平衡。

---

## 5. 2026-12-11 OPPO R11s Plus 實機測試與架構除錯工作紀錄 (v6.2.8)

- **測試裝置**：`CPH1721` (OPPO R11s Plus, Android `7.1.1`, Snapdragon 660, `ro.product.cpu.abilist = arm64-v8a,armeabi-v7a,armeabi`)
- **問題診斷與根因**：
  - 初期推送 `app-armeabi-v7a-release.apk` 時發生開啟瞬間閃退，實機 logcat 顯示 `Zygote: Process ... exited cleanly (1)`。
  - 透過 `run-as` 檢查內部目錄發現裝置雖然以 32 位元模式 (`primaryCpuAbi=armeabi-v7a`) 啟動，但 Chaquopy 依 `SUPPORTED_ABIS` 解壓了 `files/chaquopy/bootstrap-native/arm64-v8a/`，導致 32 位元 `libpython3.13.so` 無法載入 64 位元原生模組而立即中止。
- **解決與實機驗證**：
  - 確認 OPPO R11s Plus 屬於 64 位元 ARM64 架構，改以 USB (`adb install -r`) 推送 **`app-arm64-v8a-release.apk`** (`v6.2.8`, `versionCode=60280`)，並更新文件與 Release 設備對照表。
  - 實機驗證項目 **100% 通過**：
    - ✅ 啟動載入：`ActivityManager: Displayed ...MainActivity: +1s447ms`（背景程序正常運行，`primaryCpuAbi=arm64-v8a`）
    - ✅ 新聞直播：開啟頻道播放流暢正常
    - ✅ 退出功能：側邊選單退出 APP 功能正常運作
    - ✅ 自動化測試：`ChannelListActivityTest` (Robolectric 1280×720)、`OnlineFeedManagerTest`、`ChannelOrderManagerTest`、`VodPlaybackHelperTest` 共 25/25 通過，`node tests\test_local_web_server.js` 共 38/38 通過。

---

## 6. 2026-12-14 v6.2.9 OPPO R11s Plus 實機測試與手機體驗全面優化紀錄

- **實機環境**：`CPH1721` (OPPO R11s Plus, Android `7.1.1`, `arm64-v8a`)，透過 `adb install -r` 推送 `app-arm64-v8a-release.apk` (`v6.2.9`, `versionCode=60290`) 實測。
- **實機驗收項目 100% 通過**：
  - ✅ **左側功能表單行標題與全捲動適配**：`📺 新聞直播 Fork620` 單行呈現（`Fork620` 為程式名稱字體的 60%），目前頻道卡片、區網後台網址與最底部「🚪 關閉 APP」均納入 `ScrollView`，小尺寸及新版 OPPO 手機均可完整操作。
  - ✅ **3 秒訊息列與返回鍵分層收合**：進 APP 與切台橫幅改為 `3000ms` 自動收起；緩衝期間按返回鍵優先收合訊息列／緩衝提示，不誤觸退出 APP 詢問視窗。
  - ✅ **資訊／設定頁字體一致化**：`preference_layout.xml` 調整為 `18sp` / `13sp`，與頻道總表文字比例相當。
  - ✅ **四向觸控滑動手勢**：向右滑開啟左側選單、向左／向下滑順序加台、向上滑順序減台，並保留三區單擊相容。
  - ✅ **自動化測試**：Gradle `testDebugUnitTest` 共 **31/31** 通過（含 `MenuFragmentTest`、`MainActivityUxTest`）；`node tests\test_local_web_server.js` 共 **40/40** 通過。
