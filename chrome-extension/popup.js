const Gist = window.Fork620Gist;

let currentThumb = '';
let cachedConfig = null;
let cachedRawUrl = '';

function setStatus(type, msg) {
  const box = document.getElementById('statusBox');
  box.className = 'status ' + type;
  box.textContent = msg;
}

function renderCategoryChips() {
  const container = document.getElementById('categoryChips');
  const input = document.getElementById('videoCategory');
  const selected = Gist.parseCategoryTags(input.value).map(t => t.toLowerCase());
  container.innerHTML = '';

  Gist.PRESET_CATEGORIES.forEach(cat => {
    const chip = document.createElement('span');
    chip.className = 'chip' + (selected.includes(cat.toLowerCase()) ? ' active' : '');
    chip.textContent = cat;
    chip.addEventListener('click', () => {
      const tags = Gist.parseCategoryTags(input.value);
      const idx = tags.findIndex(t => t.toLowerCase() === cat.toLowerCase());
      if (idx >= 0) tags.splice(idx, 1);
      else tags.push(cat);
      input.value = tags.join(',');
      renderCategoryChips();
    });
    container.appendChild(chip);
  });
}

async function initPopup() {
  renderCategoryChips();
  document.getElementById('videoCategory').addEventListener('input', renderCategoryChips);
  document.getElementById('openManagerBtn').addEventListener('click', () => {
    chrome.tabs.create({ url: chrome.runtime.getURL('manager.html') });
  });
  document.getElementById('openOptionsBtn').addEventListener('click', () => {
    chrome.runtime.openOptionsPage();
  });

  cachedConfig = await chrome.storage.local.get(['githubToken', 'gistId', 'gistFilename', 'stableRawUrl']);

  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  const rawUrl = (tab && tab.url) ? tab.url : '';
  const rawTitle = (tab && tab.title) ? tab.title : '';
  const yt = Gist.normalizeYouTubeUrl(rawUrl);

  const badge = document.getElementById('statusBadge');
  const urlPreview = document.getElementById('urlPreview');
  const thumbImg = document.getElementById('thumbImg');

  if (yt) {
    document.getElementById('videoName').value = Gist.cleanYouTubeTitle(rawTitle);
    document.getElementById('videoUrl').value = yt.cleanUrl;
    currentThumb = yt.thumbnailUrl;
    if (yt.thumbnailUrl) thumbImg.src = yt.thumbnailUrl;
    badge.textContent = 'YouTube 偵測成功';
    urlPreview.textContent = yt.cleanUrl;
  } else {
    document.getElementById('videoName').value = rawTitle;
    document.getElementById('videoUrl').value = rawUrl;
    badge.textContent = '非 YouTube 頁面 (可手動貼網址)';
    urlPreview.textContent = rawUrl || '無網址';
  }

  if (!cachedConfig.githubToken || !cachedConfig.gistId) {
    setStatus('info', '尚未設定 GitHub Token 與 Secret Gist ID，請先點擊右上角「⚙️ Gist 設定」完成一次性綁定。');
    document.getElementById('saveBtn').disabled = true;
    return;
  }

  if (cachedConfig.stableRawUrl) {
    cachedRawUrl = cachedConfig.stableRawUrl;
    document.getElementById('copyFeedBtn').style.display = 'block';
  }

  // 檢查是否已收藏於 Gist
  if (yt) {
    try {
      const feed = await Gist.fetchGistFeed({
        token: cachedConfig.githubToken,
        gistId: cachedConfig.gistId,
        filename: cachedConfig.gistFilename || Gist.DEFAULT_FILENAME
      });
      if (feed.stableRawUrl) {
        cachedRawUrl = feed.stableRawUrl;
        document.getElementById('copyFeedBtn').style.display = 'block';
      }
      const key = Gist.canonicalKey(yt.cleanUrl);
      const existing = feed.channelList.find(ch => Gist.canonicalKey(ch.url) === key && !ch.isDeleted);
      if (existing) {
        badge.textContent = '⭐ 已在收藏清單中';
        badge.className = 'badge saved';
        if (existing.category && !document.getElementById('videoCategory').value) {
          document.getElementById('videoCategory').value = existing.category;
          renderCategoryChips();
        }
      }
    } catch (e) {
      console.warn('Prefetch gist check failed:', e);
    }
  }
}

document.getElementById('saveBtn').addEventListener('click', async () => {
  const name = document.getElementById('videoName').value.trim();
  const rawInputUrl = document.getElementById('videoUrl').value.trim();
  const category = document.getElementById('videoCategory').value.trim();

  if (!name || !rawInputUrl) {
    setStatus('err', '請填寫影片名稱與網址！');
    return;
  }

  const yt = Gist.normalizeYouTubeUrl(rawInputUrl);
  const finalUrl = yt ? yt.cleanUrl : rawInputUrl;
  const logo = yt && yt.thumbnailUrl ? yt.thumbnailUrl : currentThumb;

  const btn = document.getElementById('saveBtn');
  btn.disabled = true;
  setStatus('info', '正在讀取 Secret Gist 並同步上傳...');

  try {
    const cfg = await chrome.storage.local.get(['githubToken', 'gistId', 'gistFilename']);
    const filename = cfg.gistFilename || Gist.DEFAULT_FILENAME;
    const feed = await Gist.fetchGistFeed({
      token: cfg.githubToken,
      gistId: cfg.gistId,
      filename
    });

    const entry = Gist.buildChannelEntry({
      name,
      url: finalUrl,
      category: category || '學習',
      logo
    });

    const merged = Gist.mergeIntoChannelList(feed.channelList, entry);
    const saved = await Gist.saveGistFeed({
      token: cfg.githubToken,
      gistId: cfg.gistId,
      filename,
      channelList: merged.updatedList
    });

    if (saved.stableRawUrl) {
      cachedRawUrl = saved.stableRawUrl;
      await chrome.storage.local.set({ stableRawUrl: saved.stableRawUrl });
      document.getElementById('copyFeedBtn').style.display = 'block';
    }

    const actionWord = merged.status === 'updated' ? '已更新現有收藏' : '已成功收藏';
    setStatus('ok', '✅ ' + actionWord + '「' + name + '」（目前雲端共 ' + merged.updatedList.length + ' 部）！打開電視盒按同步即可觀看。');
    const badge = document.getElementById('statusBadge');
    badge.textContent = '⭐ 已同步至雲端';
    badge.className = 'badge saved';
  } catch (err) {
    setStatus('err', '❌ 上傳失敗：' + err.message);
  } finally {
    btn.disabled = false;
  }
});

document.getElementById('copyFeedBtn').addEventListener('click', async () => {
  if (!cachedRawUrl) return;
  await navigator.clipboard.writeText(cachedRawUrl);
  setStatus('ok', '📋 已複製電視端訂閱網址！請貼到電視 APP「線上收藏清單網址」或 Web 後台。');
});

initPopup();
