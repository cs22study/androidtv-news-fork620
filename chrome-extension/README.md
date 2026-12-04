# 新聞直播 Fork620 - Chrome 擴充元件 (YouTube 收藏至 Secret Gist)

在電腦瀏覽器看 YouTube 遇到不錯的 **短劇、學習、生活、AI應用** 影片時，就算電視沒有開機，只要點擊擴充元件按鈕即可一鍵分類收藏到您的 **GitHub Secret Gist**，之後打開電視盒按「☁️ 下載線上收藏」即可匯入播放！

## 安裝方式（Chrome / Edge 開發人員模式）

1. 開啟 Chrome 瀏覽器，網址列輸入 `chrome://extensions/`。
2. 開啟右上角的 **「開發人員模式」**。
3. 點擊 **「載入未封裝項目」**，選擇本專案的 `chrome-extension` 資料夾。
4. 點擊擴充元件右上角 **「⚙️ Gist 設定」**：
   - 到 GitHub `Settings > Developer settings > Personal access tokens > Tokens (classic)` 產生僅勾選 **`gist`** 權限的 Token。
   - 貼上 Token 後點擊 **「✨ 一鍵建立 Secret Gist」**，系統會自動產生私有 Gist 並提供一組「電視端訂閱網址」。
5. 複製該訂閱網址貼到電視 APP（左側選單「☁️ 下載線上收藏」/ 系統設定 / Web 管理後台），以後隨時在電腦點一下擴充元件就能同步到電視！
6. 若要整理已收藏影片或比對重複網址，可點擊擴充元件右上角 **「📋 整理清單」** 開啟雲端收藏總管，一鍵標記重複項目、切換隱藏與修改分類，再寫回 Secret Gist。
