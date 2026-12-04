const Gist = window.Fork620Gist;

function showStatus(type, msg) {
  const el = document.getElementById('statusBox');
  el.className = 'status ' + type;
  el.textContent = msg;
}

function showFeedUrl(url) {
  if (!url) return;
  document.getElementById('feedUrlSection').style.display = 'block';
  document.getElementById('tvFeedUrl').value = url;
}

async function loadOptions() {
  document.getElementById('openManagerBtn')?.addEventListener('click', () => {
    chrome.tabs.create({ url: chrome.runtime.getURL('manager.html') });
  });
  document.getElementById('toggleTokenVisBtn')?.addEventListener('click', () => {
    const input = document.getElementById('githubToken');
    const btn = document.getElementById('toggleTokenVisBtn');
    if (input.type === 'password') {
      input.type = 'text';
      btn.textContent = '🙈 隱藏 Token';
    } else {
      input.type = 'password';
      btn.textContent = '👁️ 顯示 Token';
    }
  });
  const data = await chrome.storage.local.get(['githubToken', 'gistId', 'gistFilename', 'stableRawUrl']);
  if (data.githubToken) document.getElementById('githubToken').value = data.githubToken;
  if (data.gistId) document.getElementById('gistId').value = data.gistId;
  document.getElementById('gistFilename').value = data.gistFilename || Gist.DEFAULT_FILENAME;
  if (data.stableRawUrl) showFeedUrl(data.stableRawUrl);
}

document.getElementById('saveSettingsBtn').addEventListener('click', async () => {
  const token = document.getElementById('githubToken').value.trim();
  const rawGistInput = document.getElementById('gistId').value.trim();
  const gistId = Gist.extractGistId(rawGistInput) || rawGistInput;
  const gistFilename = document.getElementById('gistFilename').value.trim() || Gist.DEFAULT_FILENAME;

  if (!token || !gistId) {
    showStatus('err', '請填入 GitHub Token 與 Secret Gist ID！');
    return;
  }

  document.getElementById('gistId').value = gistId;
  await chrome.storage.local.set({ githubToken: token, gistId, gistFilename });

  try {
    const feed = await Gist.fetchGistFeed({ token, gistId, filename: gistFilename });
    if (feed.stableRawUrl) {
      await chrome.storage.local.set({ stableRawUrl: feed.stableRawUrl });
      showFeedUrl(feed.stableRawUrl);
    }
    showStatus('ok', '✅ 設定已儲存並驗證連線成功！目前雲端已有 ' + feed.channelList.length + ' 部影片。');
  } catch (err) {
    showStatus('err', '設定已儲存，但連線驗證失敗：' + err.message);
  }
});

document.getElementById('createGistBtn').addEventListener('click', async () => {
  const token = document.getElementById('githubToken').value.trim();
  const gistFilename = document.getElementById('gistFilename').value.trim() || Gist.DEFAULT_FILENAME;
  if (!token) {
    showStatus('err', '請先填入具備 gist 權限的 GitHub Token！');
    return;
  }

  showStatus('info', '正在建立 Secret Gist...');
  try {
    const created = await Gist.createSecretGist({ token, filename: gistFilename });
    document.getElementById('gistId').value = created.gistId;
    await chrome.storage.local.set({
      githubToken: token,
      gistId: created.gistId,
      gistFilename,
      stableRawUrl: created.stableRawUrl
    });
    showFeedUrl(created.stableRawUrl);
    showStatus('ok', '✅ 已成功建立私有 Secret Gist (ID: ' + created.gistId + ')！請複製下方電視端訂閱網址貼入 APP。');
  } catch (err) {
    showStatus('err', '❌ 建立失敗：' + err.message);
  }
});

document.getElementById('testConnBtn').addEventListener('click', async () => {
  const token = document.getElementById('githubToken').value.trim();
  const gistId = Gist.extractGistId(document.getElementById('gistId').value.trim());
  const gistFilename = document.getElementById('gistFilename').value.trim() || Gist.DEFAULT_FILENAME;
  if (!token || !gistId) {
    showStatus('err', '請先填入有效的 Token 與 Gist ID');
    return;
  }
  showStatus('info', '正在測試連線...');
  try {
    const feed = await Gist.fetchGistFeed({ token, gistId, filename: gistFilename });
    if (feed.stableRawUrl) {
      await chrome.storage.local.set({ stableRawUrl: feed.stableRawUrl });
      showFeedUrl(feed.stableRawUrl);
    }
    showStatus('ok', '✅ 連線成功！雲端目前共有 ' + feed.channelList.length + ' 筆頻道資料。');
  } catch (err) {
    showStatus('err', '❌ 測試失敗：' + err.message);
  }
});

document.getElementById('copyTvUrlBtn').addEventListener('click', async () => {
  const url = document.getElementById('tvFeedUrl').value;
  if (!url) return;
  await navigator.clipboard.writeText(url);
  showStatus('ok', '📋 已複製電視端訂閱網址！');
});

loadOptions();
