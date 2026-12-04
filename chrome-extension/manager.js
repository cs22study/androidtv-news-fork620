const Gist = window.Fork620Gist;

let cloudList = [];
let activeFilter = 'all';
let dirty = false;
let configCache = null;

function setStatus(type, msg) {
  const el = document.getElementById('statusBox');
  el.className = 'status ' + type;
  el.textContent = msg;
}

function updateStats() {
  const dupMap = Gist.findDuplicates(cloudList);
  const total = cloudList.length;
  const activeCnt = cloudList.filter(i => !i.isDeleted).length;
  const dupActiveCnt = Array.from(dupMap.keys()).filter(idx => !cloudList[idx].isDeleted).length;
  const deletedCnt = cloudList.filter(i => i.isDeleted).length;

  const row = document.getElementById('statsRow');
  row.textContent = '';
  const items = [
    ['雲端總項目', total, '#f1f5f9'],
    ['有效顯示中', activeCnt, '#34d399'],
    ['🔁 重複網址', dupActiveCnt, '#fbbf24'],
    ['🙈 已隱藏/停用', deletedCnt, '#94a3b8']
  ];
  items.forEach(([label, val, color]) => {
    const box = document.createElement('div');
    box.className = 'stat';
    const l = document.createElement('div');
    l.className = 'stat-lbl';
    l.textContent = label;
    const v = document.createElement('div');
    v.className = 'stat-val';
    v.style.color = color;
    v.textContent = String(val);
    box.appendChild(l);
    box.appendChild(v);
    row.appendChild(box);
  });
}

function renderList() {
  updateStats();
  const container = document.getElementById('listContainer');
  container.textContent = '';
  const dupMap = Gist.findDuplicates(cloudList);
  const q = (document.getElementById('searchInput').value || '').trim().toLowerCase();

  const rows = cloudList
    .map((item, idx) => ({ item, idx, dupPrimary: dupMap.has(idx) ? dupMap.get(idx) : -1 }))
    .filter(({ item, dupPrimary }) => {
      if (activeFilter === 'dup' && dupPrimary < 0) return false;
      if (activeFilter === 'deleted' && !item.isDeleted) return false;
      if (q) {
        const hay = ((item.name || '') + ' ' + (item.category || '') + ' ' + (item.url || '')).toLowerCase();
        if (!hay.includes(q)) return false;
      }
      return true;
    });

  if (rows.length === 0) {
    const empty = document.createElement('div');
    empty.style.cssText = 'text-align:center; padding:24px; color:#94a3b8;';
    empty.textContent = cloudList.length === 0 ? '雲端 Secret Gist 目前尚無任何收藏影片' : '目前篩選條件下無符合項目';
    container.appendChild(empty);
    return;
  }

  rows.forEach(({ item, idx, dupPrimary }) => {
    const row = document.createElement('div');
    row.className = 'item' + (item.isDeleted ? ' deleted' : '');

    const main = document.createElement('div');
    main.className = 'item-main';

    const img = document.createElement('img');
    img.src = item.logo || '';
    img.alt = '';
    main.appendChild(img);

    const info = document.createElement('div');
    info.className = 'item-info';

    const titleRow = document.createElement('div');
    titleRow.className = 'item-title';
    const titleSpan = document.createElement('span');
    titleSpan.textContent = idx + '. ' + (item.name || '(未命名)');
    titleRow.appendChild(titleSpan);

    Gist.parseCategoryTags(item.category || '').forEach(tag => {
      const b = document.createElement('span');
      b.className = 'badge';
      b.textContent = tag;
      titleRow.appendChild(b);
    });

    if (dupPrimary >= 0) {
      const d = document.createElement('span');
      d.className = 'badge dup';
      d.textContent = '🔁 與第 ' + dupPrimary + ' 筆重複';
      titleRow.appendChild(d);
    }
    if (item.isDeleted) {
      const del = document.createElement('span');
      del.className = 'badge del';
      del.textContent = '🙈 已隱藏';
      titleRow.appendChild(del);
    }

    const urlDiv = document.createElement('div');
    urlDiv.className = 'item-url';
    urlDiv.textContent = item.url || '';

    info.appendChild(titleRow);
    info.appendChild(urlDiv);
    main.appendChild(info);

    const actions = document.createElement('div');
    actions.className = 'actions';

    const editCatBtn = document.createElement('button');
    editCatBtn.type = 'button';
    editCatBtn.className = 'btn btn-sub';
    editCatBtn.textContent = '🏷️ 分類';
    editCatBtn.addEventListener('click', () => {
      const next = prompt('修改分類標籤（逗號分隔）：', item.category || '');
      if (next !== null) {
        cloudList[idx].category = Gist.parseCategoryTags(next).join(',');
        dirty = true;
        setStatus('info', '已修改分類（請記得點擊「☁️ 儲存變更寫回 Secret Gist」）');
        renderList();
      }
    });

    const toggleBtn = document.createElement('button');
    toggleBtn.type = 'button';
    toggleBtn.className = 'btn ' + (item.isDeleted ? 'btn-ok' : 'btn-sub');
    toggleBtn.textContent = item.isDeleted ? '👁️ 恢復顯示' : '🙈 隱藏';
    toggleBtn.addEventListener('click', () => {
      cloudList[idx].isDeleted = !cloudList[idx].isDeleted;
      dirty = true;
      setStatus('info', '已變更隱藏狀態（請記得點擊「☁️ 儲存變更寫回 Secret Gist」）');
      renderList();
    });

    actions.appendChild(editCatBtn);
    actions.appendChild(toggleBtn);
    row.appendChild(main);
    row.appendChild(actions);
    container.appendChild(row);
  });
}

async function loadCloudList() {
  configCache = await chrome.storage.local.get(['githubToken', 'gistId', 'gistFilename']);
  if (!configCache.githubToken || !configCache.gistId) {
    setStatus('err', '尚未設定 GitHub Token 或 Secret Gist ID，請先點右上角「⚙️ Gist 設定」完成設定。');
    document.getElementById('listContainer').textContent = '';
    return;
  }
  setStatus('info', '⏳ 正在讀取 Secret Gist 雲端清單...');
  try {
    const feed = await Gist.fetchGistFeed({
      token: configCache.githubToken,
      gistId: configCache.gistId,
      filename: configCache.gistFilename || Gist.DEFAULT_FILENAME
    });
    cloudList = feed.channelList || [];
    dirty = false;
    setStatus('ok', '✅ 已載入 ' + cloudList.length + ' 筆雲端收藏影片。');
    renderList();
  } catch (err) {
    setStatus('err', '讀取失敗：' + err.message);
  }
}

document.addEventListener('DOMContentLoaded', () => {
  document.getElementById('reloadBtn').addEventListener('click', loadCloudList);
  document.getElementById('openOptionsBtn').addEventListener('click', () => chrome.runtime.openOptionsPage());
  document.getElementById('searchInput').addEventListener('input', renderList);

  document.querySelectorAll('.pill').forEach(btn => {
    btn.addEventListener('click', () => {
      activeFilter = btn.getAttribute('data-filter') || 'all';
      document.querySelectorAll('.pill').forEach(p => p.classList.toggle('active', p === btn));
      renderList();
    });
  });

  document.getElementById('dedupBtn').addEventListener('click', () => {
    const res = Gist.removeDuplicates(cloudList);
    cloudList = res.updatedList;
    if (res.hiddenCount > 0) {
      dirty = true;
      setStatus('info', '🔁 已標記隱藏 ' + res.hiddenCount + ' 筆重複影片，請點擊「☁️ 儲存變更寫回 Secret Gist」套用。');
    } else {
      setStatus('ok', '目前沒有發現重複網址！');
    }
    renderList();
  });

  document.getElementById('saveCloudBtn').addEventListener('click', async () => {
    if (!configCache || !configCache.githubToken || !configCache.gistId) {
      setStatus('err', '尚未設定 Token / Gist ID');
      return;
    }
    try {
      setStatus('info', '⏳ 正在同步更新至 Secret Gist...');
      await Gist.saveGistFeed({
        token: configCache.githubToken,
        gistId: configCache.gistId,
        filename: configCache.gistFilename || Gist.DEFAULT_FILENAME,
        channelList: cloudList
      });
      dirty = false;
      setStatus('ok', '☁️ 已成功儲存至 Secret Gist！電視端開啟或同步時會套用最新清單。');
      renderList();
    } catch (err) {
      setStatus('err', '儲存失敗：' + err.message);
    }
  });

  loadCloudList();
});
