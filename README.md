# 新聞直播 Fork620

在 Android 系統電視與手機上透過網路觀看新聞直播（Hub-and-Spoke 專屬修改版，可與原版並存安裝）。

[![Build & Release Android APK](https://github.com/cs22study/androidtv-news-fork620/actions/workflows/build-apk.yml/badge.svg)](https://github.com/cs22study/androidtv-news-fork620/actions/workflows/build-apk.yml)

## 📱 多設備專屬 APK 下載 (v6.2.9 正式版)

👉 **[點此前往 GitHub Releases 下載各設備專用 APK](https://github.com/cs22study/androidtv-news-fork620/releases/tag/v6.2.9)**

| 適用設備 | 推薦下載檔案 | 下載連結 | 說明 |
| :--- | :--- | :--- | :--- |
| 🌟 **全設備通用 (首選推薦)** | 通用版 (Universal) | [androidtv-news-fork620-v6.2.9-universal-release.apk](https://github.com/cs22study/androidtv-news-fork620/releases/download/v6.2.9/androidtv-news-fork620-v6.2.9-universal-release.apk) | 內含 32/64 位元雙庫，相容度最高 |
| 📱 **純 32 位元舊款電視盒** | 32位元相容版 (armeabi-v7a) | [androidtv-news-fork620-v6.2.9-armeabi-v7a-release.apk](https://github.com/cs22study/androidtv-news-fork620/releases/download/v6.2.9/androidtv-news-fork620-v6.2.9-armeabi-v7a-release.apk) | 僅供純 32 位元架構設備使用 |
| 🚀 **OPPO R11s Plus / OPPO 新版手機 / 64位元電視** | 64位元高速版 (arm64-v8a) | [androidtv-news-fork620-v6.2.9-arm64-v8a-release.apk](https://github.com/cs22study/androidtv-news-fork620/releases/download/v6.2.9/androidtv-news-fork620-v6.2.9-arm64-v8a-release.apk) | OPPO R11s Plus 與現代 64 位元手機實測穩定運行 |
| 💻 **電腦 Android 模擬器 (雷電/夜神/BlueStacks)** | 通用版 (Universal) | [androidtv-news-fork620-v6.2.9-universal-release.apk](https://github.com/cs22study/androidtv-news-fork620/releases/download/v6.2.9/androidtv-news-fork620-v6.2.9-universal-release.apk) | 支援模擬器內部 ARM 二進制翻譯器 |

## ✨ fork620 新增亮點特色 (v6.2.4)

1. **🆔 專屬獨立 Application ID (`io.github.cs22study.newsfork620`) & 雙軌並存**：
   - 徹底解決原版與修改版在小米盒子及手機上「無法同時安裝」與「簽名衝突」問題。
   - 與原版「新聞直播」完全獨立隔離，雙 App 可同時安裝在同一台電視盒或手機上並存運行！
   - 原版新聞直播走原作者更新通道；Fork620 走專屬 GitHub Releases 更新通道，兩者互不干擾。
2. **🔄 原版頻道與偏好無縫自動繼承**：
   - 安裝 Fork620 後，系統自動檢查並繼承原版 `config.txt`、`custom.txt`、SharedPreferences 與搜尋歷史 CSV，辛苦建立的頻道一鍵自動保留！
3. **🎬 直屏短劇與 Shorts 自適應比例防變形 (Auto-Fit 9:16 / 16:9)**：
   - 解決直屏短劇在電視盒或橫屏設備上被強制橫向拉伸變形問題。
   - 監聽 ExoPlayer `onVideoSizeChanged` 動態計算影片真實比例，預設 Fit 模式完美置中顯示並搭配劇院級純黑側邊。
   - 支援三段比例（Fit 等比原寸 / Stretch 全螢幕填滿 / Crop 滿版裁切），可由左側選單、遙控器或 Web 後台一鍵即時切換。
4. **⚡ YouTube 流行音樂與點播影片 (VOD) 播放流暢度優化**：
   - 解決 YouTube 點播影片播放數秒後長久轉圈凍結卡頓。
   - 調校 ExoPlayer `DefaultLoadControl`（起播緩衝降為 1.0 秒以加速秒開，重新緩衝降為 2.5 秒，避免卡死）。
   - 優化 `MergingMediaSource` 開啟時間戳位移校準與修剪，解決影音軌分離流同步阻斷。
   - 優化 `DefaultHttpDataSource` 超時與 Chrome 模擬，預設畫質上限優化為 `bv*[height<=1080]+ba/b` 避免解碼崩潰。
5. **🎯 徹底修復「頻道總覽無法跳轉」問題 (小米盒子 S 3代實測)**：
   - 消除 `ListView` 子項目焦點衝突，導入實體遙控器 `DPAD_CENTER` / `ENTER` 按鍵攔截與獨立點擊監聽，選取頻道 100% 立即切台。
6. **📜 YouTube 搜尋歷史紀錄 (CSV 持久化儲存)**：
   - 只要搜尋過一次即自動記錄至 `youtube_search_history.csv`，內建「機場直播」、「流行音樂」、「穿越短劇」等熱門預設詞。
   - 電視搜尋視窗與 Web 後台皆支援點擊標籤一秒代入，免去遙控器痛苦注音/英文輸入。
7. **🚪 左側功能選單「退出 APP」**：
   - 側邊欄最下方加入專屬「🚪 退出 APP」功能鍵，點擊直接完全離開 APP，無需二次確認。
6. **💾 頻道資料四重持久化與 Web 一鍵匯出/匯入**：
   - 結合外部儲存、私有沙盒 (`filesDir`)、系統級偏好備份與滾動 `.bak` 備份，升級保證頻道零遺失。
   - Web 後台提供一鍵下載 `news_channels_backup.json` 與一鍵檔案/貼上還原。
5. **🔙 頻道設定頂部導航列**：
   - 提供「⮌ 返回」與「💾 完成」按鈕，完美支援滑鼠、觸控與遙控器。
2. **🔑 永久固化正式發行簽名金鑰 (平滑覆蓋升級)**：
   - 解決以往新舊版本因金鑰不一致導致的安裝失敗問題，建立永久固化簽名。
   - `versionCode` 升級至 `60210`，此版本安裝後未來所有新版本均可直接覆蓋安裝！
3. **🔄 自動與手動檢查更新通道 (Fork 專屬升級)**：
   - App 啟動時自動於後台輕量檢查最新版次，發現更新即顯示提示訊息。
   - 亦可隨時在「系統設定」->「檢查更新」手動檢查，並一鍵跳轉至 GitHub Releases 下載。
4. **🔍 YouTube 關鍵字搜尋一鍵導入**：
   - App 原生畫面與遠端 Web 管理後台均支援即時 YouTube 關鍵字檢索，一鍵自動填入名稱與串流網址。
5. **🌐 TVBox 風格區網遠端管理後台 (Local Web Admin)**：
   - 免電視端痛苦遙控輸入文字：手機或電腦瀏覽器輸入 `http://[電視IP]:8080` 即可設定。
   - 支援快速新增頻道、在線編輯 `config.txt`、導入 `cookies.txt` 與內建手機觸控虛擬遙控器。
6. **🎨 現代化左側選單美化 (UI Beautification)**：
   - 修正原作者字體過大問題（縮放至舒適黃金比例 `16sp`）。
   - 抽屜式深色磨砂壓克力玻璃風格邊欄，搭配高對比遙控焦點光暈。
4. **📺 強大串流解密核心**：
   - 使用 [yt-dlp](https://github.com/yt-dlp/yt-dlp) + QuickJS 破解 YouTube 簽名，無須安裝 YouTube 應用程式。
   - 內建台灣四大正版串流專屬爬蟲（四季線上 4gtv、民視新聞 FTV、Hami Video、Ofiii 歐飛）。

## 下載（原作者版本）

https://github.com/anenasa/androidtv-news/releases

新聞直播 6.2.0 版不再支援 Android 5.1 以下系統

## 特色

使用 [yt-dlp](https://github.com/yt-dlp/yt-dlp) 取得影片網址，無須安裝 Youtube 應用程式

使用遙控器轉台

可自訂頻道

## 用法

### 主畫面
1. 轉台：使用上/下鍵或頻道上/下鍵轉台
2. 選擇頻道：輸入數字後按 OK
3. 顯示選單：按 OK，選單中可選擇顯示頻道表、頻道資訊、新增頻道和設定

### 頻道資訊

可顯示頻道的一些資訊，也能修改頻道的名稱、網址、yt-dlp 格式、音量和 header，這裡的設定會覆蓋頻道清單檔案裡的設定。如果要回復到頻道清單檔案的設定，只要把要回復的屬性清空並儲存即可。

## 預設頻道

預設頻道條件：
1. 來源必須合法
2. 台灣能看得到
3. 無須登入

如果有頻道建議歡迎提出。

## 自訂頻道

以 json 格式自訂頻道，可在設定畫面匯入頻道清單或選擇網址，可參考[預設頻道檔案](https://anenasa.github.io/channel/config.txt)。

### 自訂頻道檔案格式

頻道檔案如下（最後一個頻道後面不能加逗點，其他頻道都要）：

    {
      "channelList": [
        頻道1,
        頻道2,
        ...
      ]
    }

頻道格式（最後一個選項後面不能加逗點，其他選項都要）：

    {
      "url": "頻道網址",
      "name": "頻道名稱",
      "ytdl-format": "yt-dlp 格式（可省略）",
      "volume": 音量（可省略）,
      "header": "name: value（可省略）",
      "ytdl-options": JSON 物件（可省略）
    }

yt-dlp 格式請參考[這裡](https://github.com/yt-dlp/yt-dlp/blob/master/README.md#format-selection)。預設格式為bv*+ba/b

如果要設定多個 header 可使用 \r\n 分隔（因為反斜線在 json 格式中是特殊字元，所以要用 \\\\r\\\\n 分隔）

ytdl-options 請參考[這裡](https://github.com/yt-dlp/yt-dlp/blob/master/yt_dlp/YoutubeDL.py#L230)。目前只支援字串的選項，如果你想使用的選項不支援歡迎回報。

如果要使用 [WebView 模式](https://github.com/anenasa/androidtv-news/discussions/11)：

    {
      "url": "頻道網址",
      "name": "頻道名稱",
      "isWebView": true,
      "scriptOnFinish": "網頁載入完成時要執行的 javascript（可省略）"
      "header": "name: value（可省略）"
    }

javascript 中可使用
1. `prompt('tap:x,y')` 模擬點按螢幕，x 是距離左邊的百分比，y 是距離頂部的百分比
2. `prompt('fullscreen:element')` 將特定元素全螢幕顯示

頻道也可以是網路上的頻道清單檔案：

    {
      "list": "頻道清單檔案網址"
    }

## Cookies
可在設定畫面匯入，請參考 https://github.com/yt-dlp/yt-dlp/wiki/FAQ#how-do-i-pass-cookies-to-yt-dlp

## 許可證
[GNU General Public License v3.0](https://github.com/anenasa/androidtv-news/blob/main/LICENSE)
