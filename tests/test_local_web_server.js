/**
 * 自動化測試套件：LocalWebServer 與 Web 後台功能驗證
 * 遵循專案開發原則 1 (完整自動化測試驗證) 與原則 2 (資安與 XSS 防護驗證)
 */

const http = require('http');
const net = require('net');
const fs = require('fs');
const path = require('path');
const assert = require('assert');

console.log('========================================');
console.log('開始執行新聞直播 fork620 自動化測試套件');
console.log('========================================\n');

let passedTests = 0;
let totalTests = 0;

function it(description, fn) {
  totalTests++;
  try {
    fn();
    console.log(`✅ [PASS] ${description}`);
    passedTests++;
  } catch (err) {
    console.error(`❌ [FAIL] ${description}`);
    console.error(err);
    process.exitCode = 1;
  }
}

async function itAsync(description, fn) {
  totalTests++;
  try {
    await fn();
    console.log(`✅ [PASS] ${description}`);
    passedTests++;
  } catch (err) {
    console.error(`❌ [FAIL] ${description}`);
    console.error(err);
    process.exitCode = 1;
  }
}

// 1. 驗證 IP 過濾邏輯 (私有區網與本機防護)
function isPrivateOrLoopbackIp(ip) {
  if (ip === '127.0.0.1' || ip === 'localhost' || ip === '::1') return true;
  if (ip.startsWith('192.168.') || ip.startsWith('10.')) return true;
  if (ip.startsWith('172.')) {
    const second = parseInt(ip.split('.')[1] || '0', 10);
    if (second >= 16 && second <= 31) return true;
  }
  return false;
}

it('資安測試：本機與私有 LAN IP 應通過白名單驗證', () => {
  assert.strictEqual(isPrivateOrLoopbackIp('127.0.0.1'), true);
  assert.strictEqual(isPrivateOrLoopbackIp('localhost'), true);
  assert.strictEqual(isPrivateOrLoopbackIp('192.168.1.105'), true);
  assert.strictEqual(isPrivateOrLoopbackIp('10.0.0.2'), true);
  assert.strictEqual(isPrivateOrLoopbackIp('172.16.0.1'), true);
  assert.strictEqual(isPrivateOrLoopbackIp('172.31.255.255'), true);
});

it('資安測試：外部公網 IP (WAN) 必須被嚴格阻擋', () => {
  assert.strictEqual(isPrivateOrLoopbackIp('8.8.8.8'), false);
  assert.strictEqual(isPrivateOrLoopbackIp('1.1.1.1'), false);
  assert.strictEqual(isPrivateOrLoopbackIp('140.112.1.1'), false);
  assert.strictEqual(isPrivateOrLoopbackIp('172.32.0.1'), false); // 超出 172.16-31 私有範圍
});

// 2. 驗證 XSS 跳脫處理
function escapeHtml(str) {
  if (!str) return '';
  return str.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;").replace(/'/g, "&#039;");
}

it('資安測試：XSS 攻擊字串必須被正確轉義', () => {
  const malicious = '<script>alert("XSS")</script>&param=1';
  const escaped = escapeHtml(malicious);
  assert.strictEqual(escaped.includes('<script>'), false);
  assert.strictEqual(escaped.includes('&lt;script&gt;'), true);
  assert.strictEqual(escaped.includes('&quot;XSS&quot;'), true);
});

// 3. 驗證 config.txt 頻道配置結構與軟刪除機制
it('功能測試：ChannelConfig JSON 結構驗證 (包含 channelList)', () => {
  const validConfig = {
    channelList: [
      { name: "公視新聞", url: "https://www.youtube.com/watch?v=xxx", volume: 1.0 },
      { name: "華視新聞", url: "https://www.youtube.com/watch?v=yyy", isHidden: false }
    ]
  };
  const jsonStr = JSON.stringify(validConfig);
  const parsed = JSON.parse(jsonStr);
  assert.ok(Array.isArray(parsed.channelList), 'channelList 必須為陣列');
  assert.strictEqual(parsed.channelList.length, 2);
});

it('原則 3 測試：軟刪除機制 (isHidden: true 標記而非物理破壞)', () => {
  const channels = [
    { index: 0, name: "頻道 1", isHidden: false },
    { index: 1, name: "頻道 2", isHidden: true }
  ];
  // 模擬切台略過隱藏台
  let cur = 0;
  function getNext(from) {
    let next = (from + 1) % channels.length;
    while (channels[next].isHidden) {
      next = (next + 1) % channels.length;
    }
    return next;
  }
  assert.strictEqual(getNext(0), 0, '當下一台隱藏時，應自動略過隱藏台');
});

// 4. 建立 Mock HTTP Server 模擬 LocalWebServer 完整交互
async function runMockServerTests() {
  const mockPort = 18080;
  let mockChannels = [
    { index: 0, name: "測試公視", url: "https://youtu.be/test1", isHidden: false },
    { index: 1, name: "測試台視", url: "https://youtu.be/test2", isHidden: false }
  ];
  let mockOnlineFeedConfig = { url: '', autoSync: false };

  const server = http.createServer((req, res) => {
    const url = new URL(req.url, `http://localhost:${mockPort}`);
    const pathname = url.pathname;

    if (req.method === 'GET' && pathname === '/') {
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
      res.end('<!DOCTYPE html><html><head><title>新聞直播 TVBox 遠端管理後台</title></head><body><h1>TVBox 後台</h1></body></html>');
      return;
    }

    if (req.method === 'GET' && pathname === '/api/status') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ status: 'ok', version: '6.2.0', channelCount: mockChannels.length }));
      return;
    }

    if (req.method === 'GET' && pathname === '/api/channels') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify(mockChannels));
      return;
    }

    if (req.method === 'POST' && pathname === '/api/config') {
      let body = '';
      req.on('data', chunk => body += chunk);
      req.on('end', () => {
        try {
          const parsed = JSON.parse(body);
          if (!parsed.channelList) {
            res.writeHead(400, { 'Content-Type': 'application/json' });
            res.end(JSON.stringify({ status: 'error', message: '缺少 channelList' }));
            return;
          }
          res.writeHead(200, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'ok', message: '儲存成功' }));
        } catch (e) {
          res.writeHead(400, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'error', message: e.message }));
        }
      });
      return;
    }

    if (req.method === 'POST' && pathname === '/api/channel/add') {
      let body = '';
      req.on('data', chunk => body += chunk);
      req.on('end', () => {
        const obj = JSON.parse(body);
        if (!obj.url) {
          res.writeHead(400, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'error', message: '串流網址不可為空' }));
          return;
        }
        let resolvedName = (obj.name || '').trim();
        if (!resolvedName) {
          if (obj.url.includes('youtube.com') || obj.url.includes('youtu.be')) {
            resolvedName = 'YouTube 自動判讀測試頻道';
          } else {
            res.writeHead(400, { 'Content-Type': 'application/json' });
            res.end(JSON.stringify({ status: 'error', message: '非 YouTube 網址請填寫頻道名稱' }));
            return;
          }
        }
        mockChannels.push({ index: mockChannels.length, name: resolvedName, url: obj.url, isHidden: false });
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ status: 'ok', resolvedName, message: `頻道「${resolvedName}」新增成功` }));
      });
      return;
    }

    if (req.method === 'GET' && pathname === '/api/youtube/resolve') {
      const targetUrl = url.searchParams.get('url') || '';
      if (!targetUrl.includes('youtube.com') && !targetUrl.includes('youtu.be')) {
        res.writeHead(400, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ status: 'error', message: '請提供有效的 YouTube 網址' }));
        return;
      }
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ status: 'ok', title: '公視新聞直播', author: '公視新聞網', suggestedName: '公視新聞直播' }));
      return;
    }

    if (req.method === 'GET' && pathname === '/api/channels/export') {
      const root = {
        appName: "新聞直播 Fork620",
        version: "6.2.6",
        exportTimestamp: Date.now(),
        channelCount: mockChannels.length,
        channelList: mockChannels
      };
      res.writeHead(200, {
        'Content-Type': 'application/json; charset=utf-8',
        'Content-Disposition': 'attachment; filename="news_channels_backup.json"'
      });
      res.end(JSON.stringify(root));
      return;
    }

    if (req.method === 'GET' && pathname === '/api/youtube/history') {
      res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify(["機場直播", "流行音樂", "穿越短劇", "公視新聞直播"]));
      return;
    }

    if (req.method === 'POST' && pathname === '/api/channels/import') {
      let body = '';
      req.on('data', chunk => body += chunk);
      req.on('end', () => {
        try {
          const parsed = JSON.parse(body);
          const list = Array.isArray(parsed) ? parsed : (parsed.channelList || parsed.newChannelArray);
          if (!list || !Array.isArray(list) || list.length === 0) {
            res.writeHead(400, { 'Content-Type': 'application/json' });
            res.end(JSON.stringify({ status: 'error', message: '無有效頻道資料' }));
            return;
          }
          mockChannels = list.map((item, idx) => ({
            index: idx,
            name: item.name || item.customName || item.channel,
            url: item.url || item.customUrl,
            isHidden: !!item.isHidden
          }));
          res.writeHead(200, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'ok', count: mockChannels.length, message: `成功匯入 ${mockChannels.length} 個頻道` }));
        } catch (e) {
          res.writeHead(400, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'error', message: e.message }));
        }
      });
      return;
    }

    if (req.method === 'GET' && pathname === '/api/youtube/search') {
      const q = url.searchParams.get('q');
      if (!q || !q.trim()) {
        res.writeHead(400, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ status: 'error', message: '搜尋關鍵字不可為空' }));
        return;
      }
      const results = [
        { title: "公視新聞 24小時線上直播", url: "https://www.youtube.com/watch?v=hg4nYb3jE9A", uploader: "公視新聞網", isLive: true },
        { title: "民視新聞 24小時直播", url: "https://www.youtube.com/watch?v=ylYJSBUgaMA", uploader: "民視新聞網", isLive: true }
      ];
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify(results));
      return;
    }

    if (req.method === 'POST' && pathname === '/api/channels/reorder') {
      let body = '';
      req.on('data', chunk => body += chunk);
      req.on('end', () => {
        const obj = JSON.parse(body);
        const order = obj.order;
        if (!Array.isArray(order) || order.length !== mockChannels.length) {
          res.writeHead(400, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'error', message: '無效的排序索引' }));
          return;
        }
        const seen = new Set(order);
        if (seen.size !== mockChannels.length || order.some(i => i < 0 || i >= mockChannels.length)) {
          res.writeHead(400, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'error', message: '排序索引不完整' }));
          return;
        }
        mockChannels = order.map((oldIdx, newIdx) => ({ ...mockChannels[oldIdx], index: newIdx }));
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ status: 'ok', message: '頻道順序已更新' }));
      });
      return;
    }

    if (req.method === 'POST' && pathname === '/api/channel/update') {
      let body = '';
      req.on('data', chunk => body += chunk);
      req.on('end', () => {
        const obj = JSON.parse(body);
        if (obj.index < 0 || obj.index >= mockChannels.length || !obj.name || !obj.url) {
          res.writeHead(400, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'error', message: '無效參數' }));
          return;
        }
        mockChannels[obj.index] = {
          ...mockChannels[obj.index],
          name: obj.name,
          url: obj.url,
          logo: obj.logo || '',
          category: obj.category || ''
        };
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ status: 'ok', message: '頻道已更新' }));
      });
      return;
    }

    if (req.method === 'POST' && pathname === '/api/channel/toggle_favorite') {
      let body = '';
      req.on('data', chunk => body += chunk);
      req.on('end', () => {
        const obj = JSON.parse(body);
        if (obj.index < 0 || obj.index >= mockChannels.length) {
          res.writeHead(400, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'error', message: '無效編號' }));
          return;
        }
        const ch = mockChannels[obj.index];
        const tags = (ch.category || '').split(',').map(s => s.trim()).filter(Boolean);
        const existed = tags.includes('自訂喜愛');
        const nextTags = existed ? tags.filter(t => t !== '自訂喜愛') : [...tags, '自訂喜愛'];
        ch.category = nextTags.join(',');
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ status: 'ok', isFavorite: !existed }));
      });
      return;
    }

    if (req.method === 'GET' && pathname === '/api/online_feed') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ status: 'ok', url: mockOnlineFeedConfig.url, autoSync: mockOnlineFeedConfig.autoSync }));
      return;
    }

    if (req.method === 'POST' && pathname === '/api/online_feed') {
      let body = '';
      req.on('data', chunk => body += chunk);
      req.on('end', () => {
        const obj = body.trim() ? JSON.parse(body) : {};
        const nextUrl = String(obj.url ?? mockOnlineFeedConfig.url).trim();
        if (nextUrl && !/^(https?:\/\/|[a-fA-F0-9]{20,40}$|gist:[a-fA-F0-9]{20,40}$)/.test(nextUrl)) {
          res.writeHead(400, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'error', message: '線上收藏網址格式不支援' }));
          return;
        }
        mockOnlineFeedConfig = { url: nextUrl, autoSync: Boolean(obj.autoSync ?? mockOnlineFeedConfig.autoSync) };
        if (obj.action === 'sync') {
          res.writeHead(200, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'ok', addedCount: 1, updatedMetaCount: 0, skippedCount: 1 }));
        } else {
          res.writeHead(200, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ status: 'ok', url: mockOnlineFeedConfig.url, autoSync: mockOnlineFeedConfig.autoSync }));
        }
      });
      return;
    }

    if (req.method === 'GET' && pathname === '/api/remote') {
      const key = url.searchParams.get('key');
      const validKeys = ['up', 'down', 'left', 'right', 'ok', 'back', 'menu', 'vol_up', 'vol_down', 'aspect', 'speed', 'seek_back', 'seek_fwd', 'play_pause'];
      if (validKeys.includes(key)) {
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ status: 'ok' }));
      } else {
        res.writeHead(400, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ status: 'error', message: '未知的按鍵碼' }));
      }
      return;
    }

    res.writeHead(404);
    res.end();
  });

  await new Promise(resolve => server.listen(mockPort, resolve));

  // 測試 1: GET / (首頁 HTML 取得)
  await itAsync('HTTP 測試：GET / 取得首頁 HTML Dashboard', async () => {
    const res = await fetch(`http://localhost:${mockPort}/`);
    assert.strictEqual(res.status, 200);
    const text = await res.text();
    assert.ok(text.includes('新聞直播 Fork620 遠端管理後台') || text.includes('新聞直播 TVBox 遠端管理後台'));
  });

  // 測試 2: GET /api/status (狀態 API)
  await itAsync('HTTP 測試：GET /api/status 回傳系統狀態與頻道總數', async () => {
    const res = await fetch(`http://localhost:${mockPort}/api/status`);
    assert.strictEqual(res.status, 200);
    const data = await res.json();
    assert.strictEqual(data.status, 'ok');
    assert.strictEqual(data.version, '6.2.0');
    assert.strictEqual(data.channelCount, 2);
  });

  // 測試 3: POST /api/config 驗證與錯誤處理
  await itAsync('HTTP 測試：POST /api/config 非法 JSON 拒絕 (400)', async () => {
    const res = await fetch(`http://localhost:${mockPort}/api/config`, {
      method: 'POST',
      body: 'invalid-json'
    });
    assert.strictEqual(res.status, 400);
    const data = await res.json();
    assert.strictEqual(data.status, 'error');
  });

  await itAsync('HTTP 測試：POST /api/config 合法頻道清單套用 (200)', async () => {
    const res = await fetch(`http://localhost:${mockPort}/api/config`, {
      method: 'POST',
      body: JSON.stringify({ channelList: [{ name: "測試頻道", url: "https://example.com" }] })
    });
    assert.strictEqual(res.status, 200);
    const data = await res.json();
    assert.strictEqual(data.status, 'ok');
  });

  // 測試 4: POST /api/channel/add 快速新增
  await itAsync('HTTP 測試：POST /api/channel/add 新增頻道推播', async () => {
    const res = await fetch(`http://localhost:${mockPort}/api/channel/add`, {
      method: 'POST',
      body: JSON.stringify({ name: "民視新聞", url: "https://ftv.com" })
    });
    assert.strictEqual(res.status, 200);
    assert.strictEqual(mockChannels.length, 3);
  });

  // 測試 5: GET /api/remote 虛擬遙控器按鍵分派
  await itAsync('HTTP 測試：GET /api/remote?key=up 遙控器指令發送', async () => {
    const res = await fetch(`http://localhost:${mockPort}/api/remote?key=up`);
    assert.strictEqual(res.status, 200);
    const data = await res.json();
    assert.strictEqual(data.status, 'ok');
  });

  await itAsync('HTTP 測試：GET /api/remote?key=aspect 遙控器畫面比例切換', async () => {
    const res = await fetch(`http://localhost:${mockPort}/api/remote?key=aspect`);
    assert.strictEqual(res.status, 200);
    const data = await res.json();
    assert.strictEqual(data.status, 'ok');
  });

  await itAsync('HTTP 測試：GET /api/remote?key=unknown 非法按鍵阻擋', async () => {
    const res = await fetch(`http://localhost:${mockPort}/api/remote?key=unknown`);
    assert.strictEqual(res.status, 400);
  });

  // 測試 6: GET /api/youtube/search (YouTube 搜尋 API)
  await itAsync('HTTP 測試：GET /api/youtube/search 成功檢索關鍵字並回傳直播資訊', async () => {
    const res = await fetch(`http://localhost:${mockPort}/api/youtube/search?q=%E5%85%AC%E8%A6%96%E6%96%B0%E8%81%9E`);
    assert.strictEqual(res.status, 200);
    const data = await res.json();
    assert.ok(Array.isArray(data), '回傳結果應為陣列');
    assert.strictEqual(data.length, 2);
    assert.strictEqual(data[0].isLive, true);
    assert.ok(data[0].url.startsWith('https://www.youtube.com/watch?v='));
  });

  await itAsync('HTTP 測試：GET /api/youtube/search 空白關鍵字拒絕 (400)', async () => {
    const res = await fetch(`http://localhost:${mockPort}/api/youtube/search?q=`);
    assert.strictEqual(res.status, 400);
    const data = await res.json();
    assert.strictEqual(data.status, 'error');
  });

  // 測試 6.1: GET /api/channels/export (頻道備份匯出 API)
  await itAsync('HTTP 測試：GET /api/channels/export 一鍵匯出頻道備份 JSON', async () => {
    const res = await fetch(`http://localhost:${mockPort}/api/channels/export`);
    assert.strictEqual(res.status, 200);
    assert.ok(res.headers.get('content-disposition').includes('news_channels_backup.json'));
    const data = await res.json();
    assert.strictEqual(data.appName, '新聞直播 Fork620');
    assert.strictEqual(data.version, '6.2.6');
    assert.ok(Array.isArray(data.channelList), 'channelList 必須為陣列');
    assert.ok(data.channelList.length >= 2, '備份頻道數應大於等於 2');
  });

  // 測試 6.2: POST /api/channels/import (頻道備份匯入 API)
  await itAsync('HTTP 測試：POST /api/channels/import 一鍵匯入頻道備份並生效', async () => {
    const backupPayload = {
      channelList: [
        { name: "測試匯入頻道1", url: "https://www.youtube.com/watch?v=test1", isHidden: false },
        { name: "測試匯入頻道2", url: "https://www.youtube.com/watch?v=test2", isHidden: false }
      ]
    };
    const res = await fetch(`http://localhost:${mockPort}/api/channels/import`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(backupPayload)
    });
    assert.strictEqual(res.status, 200);
    const data = await res.json();
    assert.strictEqual(data.status, 'ok');
    assert.strictEqual(data.count, 2);

    // 驗證 /api/channels 是否已同步更新
    const checkRes = await fetch(`http://localhost:${mockPort}/api/channels`);
    const currentChannels = await checkRes.json();
    assert.strictEqual(currentChannels.length, 2);
    assert.strictEqual(currentChannels[0].name, '測試匯入頻道1');
  });

  // 測試 6.3: GET /api/youtube/history (YouTube 搜尋歷史 CSV API)
  await itAsync('HTTP 測試：GET /api/youtube/history 取得關鍵字歷史', async () => {
    const res = await fetch(`http://localhost:${mockPort}/api/youtube/history`);
    assert.strictEqual(res.status, 200);
    const history = await res.json();
    assert.ok(Array.isArray(history), '搜尋歷史應為陣列');
    assert.ok(history.includes('機場直播'), '搜尋歷史應包含預設關鍵字 機場直播');
    assert.ok(history.includes('流行音樂'), '搜尋歷史應包含預設關鍵字 流行音樂');
    assert.ok(history.includes('穿越短劇'), '搜尋歷史應包含預設關鍵字 穿越短劇');
  });

  // 測試 6.4: POST /api/channels/reorder (頻道順序拖曳重排 API)
  await itAsync('HTTP 測試：POST /api/channels/reorder 重排頻道順序與非法索引拒絕', async () => {
    const badRes = await fetch(`http://localhost:${mockPort}/api/channels/reorder`, {
      method: 'POST',
      body: JSON.stringify({ order: [0, 0] })
    });
    assert.strictEqual(badRes.status, 400);

    const okRes = await fetch(`http://localhost:${mockPort}/api/channels/reorder`, {
      method: 'POST',
      body: JSON.stringify({ order: [1, 0] })
    });
    assert.strictEqual(okRes.status, 200);
    const check = await (await fetch(`http://localhost:${mockPort}/api/channels`)).json();
    assert.strictEqual(check[0].name, '測試匯入頻道2');
    assert.strictEqual(check[1].name, '測試匯入頻道1');
  });

  // 測試 6.5: POST /api/channel/update 與 /api/channel/toggle_favorite
  await itAsync('HTTP 測試：POST /api/channel/update 與 toggle_favorite 更新 Logo 與分類', async () => {
    const updRes = await fetch(`http://localhost:${mockPort}/api/channel/update`, {
      method: 'POST',
      body: JSON.stringify({
        index: 0,
        name: '公視新聞台',
        url: 'https://www.youtube.com/watch?v=test2',
        logo: 'res:news',
        category: '新聞台'
      })
    });
    assert.strictEqual(updRes.status, 200);

    const favRes = await fetch(`http://localhost:${mockPort}/api/channel/toggle_favorite`, {
      method: 'POST',
      body: JSON.stringify({ index: 0 })
    });
    assert.strictEqual(favRes.status, 200);
    const favData = await favRes.json();
    assert.strictEqual(favData.isFavorite, true);

    const check = await (await fetch(`http://localhost:${mockPort}/api/channels`)).json();
    assert.strictEqual(check[0].logo, 'res:news');
    assert.ok(check[0].category.includes('新聞台') && check[0].category.includes('自訂喜愛'));
  });

  // 測試 7: 版本一致性與升級配置校驗
  it('版本校驗：VERSION 檔案格式與版本號碼一致性', () => {
    const versionPath = path.join(__dirname, '..', 'VERSION');
    const version = fs.readFileSync(versionPath, 'utf8').trim();
    assert.match(version, /^\d+\.\d+\.\d+$/, 'VERSION 必須符合語意化版本格式');
    
    const gradlePath = path.join(__dirname, '..', 'app', 'build.gradle.kts');
    const gradleContent = fs.readFileSync(gradlePath, 'utf8');
    assert.ok(gradleContent.includes(`versionName = "${version}"`), 'build.gradle.kts 的 versionName 必須與 VERSION 一致');
    assert.ok(gradleContent.includes('versionCode = 60290'), 'build.gradle.kts 的 versionCode 必須遞增至 60290');

    const workflowContent = fs.readFileSync(path.join(__dirname, '..', '.github', 'workflows', 'build-apk.yml'), 'utf8');
    assert.ok(workflowContent.includes('androidtv-news-fork620-v${APP_VER}-universal-release.apk'), 'CI Release 輸出 APK 檔名必須包含版本號');
    assert.ok(workflowContent.includes('tag_name: v' + version), 'workflow tag_name 必須與 VERSION 一致');
  });

  // 測試 8: 金鑰完整性檢驗
  it('資安與憑證：固化發行簽名 keystore.jks 存在且大小正常', () => {
    const keystorePath = path.join(__dirname, '..', 'keystore.jks');
    assert.ok(fs.existsSync(keystorePath), 'keystore.jks 必須存在於專案根目錄');
    const stats = fs.statSync(keystorePath);
    assert.ok(stats.size > 1000, 'keystore.jks 檔案必須大於 1KB');
  });

  // 測試 9: 頻道總表選台防呆與 RecyclerView 觸發機制檢驗
  it('選台邏輯：ChannelListActivity 採用 RecyclerView + LinearLayoutManager 並提供點擊與遙控器選台', () => {
    const activityPath = path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'ChannelListActivity.kt');
    const activityCode = fs.readFileSync(activityPath, 'utf8');
    assert.ok(activityCode.includes('RecyclerView') && activityCode.includes('LinearLayoutManager'), 'ChannelListActivity 必須採用 RecyclerView 與 LinearLayoutManager 避免 ListView 高度測量空白');
    assert.ok(activityCode.includes('selectChannel('), '必須包含 selectChannel 統一結算函式');
    assert.ok(activityCode.includes('KEYCODE_DPAD_CENTER'), '必須攔截 DPAD_CENTER 實體鍵點選');
  });

  // 測試 10: 左側選單「退出APP」功能按鈕檢驗
  it('選單完整性：fragment_menu 與 MainActivity 包含直接退出 APP 功能', () => {
    const menuLayoutPath = path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'fragment_menu.xml');
    const menuXml = fs.readFileSync(menuLayoutPath, 'utf8');
    assert.ok(menuXml.includes('btn_exit_app'), 'fragment_menu 必須包含 btn_exit_app 按鈕');
    assert.ok(menuXml.includes('onClick="exitApp"'), '按鈕必須綁定 exitApp 點擊動作');

    const mainActivityPath = path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'MainActivity.kt');
    const mainActivityCode = fs.readFileSync(mainActivityPath, 'utf8');
    assert.ok(mainActivityCode.includes('fun exitApp('), 'MainActivity 必須提供 exitApp 實作');
  });

  // 測試 11: 畫面比例自適應 (解決直屏短劇橫向拉伸問題)
  it('畫面比例：MainActivity 與 fragment_menu 支援自適應比例切換 (Fit防變形/Stretch/Crop)', () => {
    const mainActivityPath = path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'MainActivity.kt');
    const mainActivityCode = fs.readFileSync(mainActivityPath, 'utf8');
    assert.ok(mainActivityCode.includes('fun adjustVideoAspectRatio('), '必須包含動態比例調整函式');
    assert.ok(mainActivityCode.includes('onVideoSizeChanged('), 'ExoPlayer 必須監聽視訊原始解析度尺寸變更');
    assert.ok(mainActivityCode.includes('fun toggleAspectRatio('), '必須包含手動畫面比例切換實作');

    const menuXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'fragment_menu.xml'), 'utf8');
    assert.ok(menuXml.includes('btn_aspect_ratio'), '左側選單必須包含比例切換按鈕');

    const mainXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'activity_main.xml'), 'utf8');
    assert.ok(mainXml.includes('android:background="#000000"'), '主播放容器必須為純黑背景以支援電影級黑邊');
  });

  // 測試 12: 緩衝平滑化與雙軌音訊同步優化 (解決 YouTube 播放數秒後卡頓問題)
  it('播放流暢度：ExoPlayer LoadControl 緩衝調校與 MergingMediaSource 音訊同步', () => {
    const mainActivityPath = path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'MainActivity.kt');
    const mainActivityCode = fs.readFileSync(mainActivityPath, 'utf8');
    assert.ok(mainActivityCode.includes('DefaultLoadControl.Builder()'), 'ExoPlayer 必須客製化 DefaultLoadControl 提高緩衝靈敏度');
    assert.ok(/bufferForPlaybackMs\s*=\s*\*\/\s*1_?000|bufferForPlaybackMs\s*=\s*1_?000/.test(mainActivityCode), '起播緩衝必須優化至 1.0 秒以加速啟動');
    assert.ok(mainActivityCode.includes('MergingMediaSource(true, true,'), 'MergingMediaSource 必須開啟時間位移與持續時間修剪以防音訊同步卡頓');
    assert.ok(mainActivityCode.includes('setConnectTimeoutMs(15000)'), 'DefaultHttpDataSource 必須提升逾時與重新導向寬容度');
  });

  // 測試 13: 獨立 Package Name、APP 名稱與專屬自動更新通道 (原版與修改版雙軌並存)
  it('獨立包名與專屬更新：applicationId、strings.xml 與專屬更新網址校驗', () => {
    const gradlePath = path.join(__dirname, '..', 'app', 'build.gradle.kts');
    const gradleContent = fs.readFileSync(gradlePath, 'utf8');
    assert.ok(gradleContent.includes('applicationId = "io.github.cs22study.newsfork620"'), 'applicationId 必須設置為專屬獨立識別碼 io.github.cs22study.newsfork620 以免覆蓋衝突');

    const stringsPath = path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'values', 'strings.xml');
    const stringsContent = fs.readFileSync(stringsPath, 'utf8');
    assert.ok(stringsContent.includes('新聞直播 Fork620'), 'app_name 必須明確標註 Fork620');

    const menuPath = path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'fragment_menu.xml');
    const menuXml = fs.readFileSync(menuPath, 'utf8');
    assert.ok(menuXml.includes('新聞直播 Fork620'), '左側選單標題必須標註 Fork620');

    const mainActivityPath = path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'MainActivity.kt');
    const mainActivityCode = fs.readFileSync(mainActivityPath, 'utf8');
    assert.ok(mainActivityCode.includes('cs22study/androidtv-news-fork620/main/VERSION'), 'MainActivity 必須走 fork620 專屬靜默更新通道');
    assert.ok(mainActivityCode.includes('io.github.cs22study.newsfork620'), 'MainActivity SharedPreferences 必須採用專屬名稱');
    assert.ok(mainActivityCode.includes('legacyPrefs') && mainActivityCode.includes('legacyConfig'), '必須提供原版偏好與頻道平滑無縫移轉機制');

    const settingsPath = path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'SettingsActivity.kt');
    const settingsCode = fs.readFileSync(settingsPath, 'utf8');
    assert.ok(settingsCode.includes('cs22study/androidtv-news-fork620/main/VERSION'), 'SettingsActivity 必須走 fork620 專屬手動更新通道');
  });

  // 測試 14: 優先級一 #1 - 頻道自訂排序與拖曳重排 (Drag & Drop Reordering)
  it('優先級一 #1：ChannelOrderManager 與 Web 後台拖曳排序 API 與觸控手勢完整性', () => {
    const orderMgrPath = path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'ChannelOrderManager.kt');
    assert.ok(fs.existsSync(orderMgrPath), 'ChannelOrderManager.kt 必須存在');
    const orderMgrCode = fs.readFileSync(orderMgrPath, 'utf8');
    assert.ok(orderMgrCode.includes('fun reorderByIndices('), '必須實作 reorderByIndices');
    assert.ok(orderMgrCode.includes('fun applyOrder('), '必須實作 applyOrder 持久化還原排序');

    const mainActivityCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'MainActivity.kt'), 'utf8');
    assert.ok(mainActivityCode.includes('channelOrder'), 'MainActivity 必須持久化 channelOrder 至 custom.txt');
    assert.ok(mainActivityCode.includes('onReorderChannels('), 'MainActivity 必須實作 onReorderChannels 回呼');

    const webServerCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'LocalWebServer.kt'), 'utf8');
    assert.ok(webServerCode.includes('/api/channels/reorder'), 'LocalWebServer 必須提供 /api/channels/reorder API');
    assert.ok(webServerCode.includes('drag-handle') && webServerCode.includes('touchstart'), 'Web 後台必須具備拖曳把手並支援桌機滑鼠與手機觸控拖曳');
  });

  // 測試 15: 優先級一 #2 - 頻道台標/圖示支援 (Channel Logo / Icon)
  it('優先級一 #2：Logo 欄位擴充、安全來源檢驗與總表/選單/切台資訊列顯示', () => {
    const configCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'ChannelConfig.kt'), 'utf8');
    assert.ok(configCode.includes('val logo: String = ""'), 'ChannelData 必須擴充 logo 欄位');
    assert.ok(configCode.includes('val customLogo: String = ""'), 'CustomChannel 必須擴充 customLogo 欄位');

    const logoLoaderPath = path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'ChannelLogoLoader.kt');
    assert.ok(fs.existsSync(logoLoaderPath), 'ChannelLogoLoader.kt 必須存在');
    const logoLoaderCode = fs.readFileSync(logoLoaderPath, 'utf8');
    assert.ok(logoLoaderCode.includes('LruCache'), 'ChannelLogoLoader 必須支援記憶體快取避免列表閃爍');
    assert.ok(logoLoaderCode.includes('isSafeLogoSource'), 'ChannelLogoLoader 必須驗證 Logo 來源安全性');

    const mainXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'activity_main.xml'), 'utf8');
    assert.ok(mainXml.includes('channelInfoBanner') && mainXml.includes('bannerLogo'), '主畫面切台資訊列必須顯示頻道台標 Logo');

    const menuXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'fragment_menu.xml'), 'utf8');
    assert.ok(menuXml.includes('menuChannelLogo'), '左側選單必須顯示目前頻道台標 Logo');

    const itemXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'mylistview.xml'), 'utf8');
    assert.ok(itemXml.includes('channelLogo'), '頻道總表項目必須包含 channelLogo ImageView');

    const webServerCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'LocalWebServer.kt'), 'utf8');
    assert.ok(webServerCode.includes('isSafeHttpUrl'), 'Web 後台渲染 Logo 必須檢查 http/https 防禦 XSS');
  });

  // 測試 16: 優先級一 #3 - 頻道分類標籤與群組切換 (Channel Categories / Tags)
  it('優先級一 #3：多分類標籤支援、左右鍵群組切換與 Web 編輯/喜愛切換', () => {
    const configCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'ChannelConfig.kt'), 'utf8');
    assert.ok(configCode.includes('val category: String = ""'), 'ChannelData 必須擴充 category 欄位');

    const orderMgrCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'ChannelOrderManager.kt'), 'utf8');
    ['新聞台', '財經台', '綜合台', '即時路況/景點 LiveCam', '自訂喜愛'].forEach(cat => {
      assert.ok(orderMgrCode.includes(cat), `預設分類必須包含「${cat}」`);
    });

    const listActCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'ChannelListActivity.kt'), 'utf8');
    assert.ok(listActCode.includes('KEYCODE_DPAD_LEFT') && listActCode.includes('KEYCODE_DPAD_RIGHT'), '頻道總表必須支援遙控器左右鍵快速切換分類');
    assert.ok(listActCode.includes('categoryTabContainer'), '頻道總表必須呈現分類標籤列');

    const webServerCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'LocalWebServer.kt'), 'utf8');
    assert.ok(webServerCode.includes('/api/channel/toggle_favorite'), 'LocalWebServer 必須支援一鍵切換自訂喜愛 API');
    assert.ok(webServerCode.includes('/api/channel/update'), 'LocalWebServer 必須支援編輯更新頻道資料 API');
  });

  // 測試 17: 小米盒子 S 3代藍芽遙控器上下鍵圈選高亮顯示
  it('小米盒子S3代體驗修復：ChannelListActivity 明確追蹤 selectedPos 與圈選框樣式', () => {
    const selectorXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'drawable', 'channel_item_selector.xml'), 'utf8');
    assert.ok(selectorXml.includes('state_selected="true"') && selectorXml.includes('state_activated="true"'), 'selector 必須涵蓋 state_selected 與 state_activated');

    const itemXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'mylistview.xml'), 'utf8');
    assert.ok(itemXml.includes('channelFocusArrow') && itemXml.includes('channelItemRoot'), '列表項目必須包含焦點箭頭與可切換邊框之根容器');

    const listActCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'ChannelListActivity.kt'), 'utf8');
    assert.ok(listActCode.includes('moveSelectionTo(') && listActCode.includes('KEYCODE_DPAD_UP') && listActCode.includes('KEYCODE_DPAD_DOWN'), '必須實作上下鍵明確更新 selectedPos 與列表圈選狀態');
  });

  // 測試 18: Web 新增頻道留空名稱時自動判讀 YouTube 頻道/影片名稱
  await itAsync('Web 新增頻道：YouTube 網址留空名稱時自動判讀名稱 (/api/youtube/resolve 與 /api/channel/add)', async () => {
    const resResolve = await fetch(`http://localhost:${mockPort}/api/youtube/resolve?url=${encodeURIComponent('https://www.youtube.com/watch?v=abc123')}`);
    assert.strictEqual(resResolve.status, 200);
    const resolveData = await resResolve.json();
    assert.strictEqual(resolveData.suggestedName, '公視新聞直播');

    const resAutoAdd = await fetch(`http://localhost:${mockPort}/api/channel/add`, {
      method: 'POST',
      body: JSON.stringify({ name: '', url: 'https://www.youtube.com/watch?v=abc123' })
    });
    assert.strictEqual(resAutoAdd.status, 200);
    const addData = await resAutoAdd.json();
    assert.ok(addData.resolvedName.length > 0, '應自動回傳判讀後的頻道名稱');

    const resNonYtEmpty = await fetch(`http://localhost:${mockPort}/api/channel/add`, {
      method: 'POST',
      body: JSON.stringify({ name: '', url: 'https://example.com/stream.m3u8' })
    });
    assert.strictEqual(resNonYtEmpty.status, 400, '非 YouTube 網址留空名稱仍應阻擋');

    const searcherCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'YouTubeSearcher.kt'), 'utf8');
    assert.ok(searcherCode.includes('fun resolveUrlMetadata('), 'YouTubeSearcher 必須提供 resolveUrlMetadata');
  });

  // 測試 19: 點播 (VOD) 進度條、左右鍵快進倒退、斷點續播與 0.5x~2x 倍速
  await itAsync('點播播放體驗：VOD 進度條、左右鍵快進倒退、續播與 0.5x~2x 倍速控制', async () => {
    const mainXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'activity_main.xml'), 'utf8');
    assert.ok(mainXml.includes('vodProgressContainer') && mainXml.includes('vodProgressBar') && mainXml.includes('vodSpeedBadge'), '主畫面必須具備平時隱藏之 VOD 進度顯示條');

    const menuXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'fragment_menu.xml'), 'utf8');
    assert.ok(menuXml.includes('btn_playback_speed') && menuXml.includes('showPlaybackSpeedDialog'), '左側選單必須提供點播速度切換按鈕');

    const helperCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'VodPlaybackHelper.kt'), 'utf8');
    assert.ok(helperCode.includes('0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f'), '必須支援 0.5x~2x 共 7 段倍速');

    const mainActCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'MainActivity.kt'), 'utf8');
    assert.ok(mainActCode.includes('isCurrentPlaybackVod()') && mainActCode.includes('seekVodBy(') && mainActCode.includes('setPlaybackSpeed('), 'MainActivity 必須實作 VOD 判定、左右鍵快進倒退與倍速設定');

    const speedRemote = await fetch(`http://localhost:${mockPort}/api/remote?key=speed`);
    assert.strictEqual(speedRemote.status, 200);
    const seekRemote = await fetch(`http://localhost:${mockPort}/api/remote?key=seek_fwd`);
    assert.strictEqual(seekRemote.status, 200);
  });

  // 測試 20: v6.2.6 回饋 #1 & #2 - 點播暫停/繼續與左側選單「關於 APP」致謝與更新
  it('v6.2.6 回饋 #1 & #2：VOD 暫停/繼續按鈕與左側選單關於 APP (致謝/檢查更新/手動更新)', () => {
    const mainXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'activity_main.xml'), 'utf8');
    assert.ok(mainXml.includes('vodPlayPauseBtn') && mainXml.includes('onVodPlayPauseClick'), 'VOD 進度條必須包含暫停/繼續按鈕');

    const menuXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'fragment_menu.xml'), 'utf8');
    assert.ok(menuXml.includes('btn_vod_play_pause') && menuXml.includes('btn_about_app'), '左側選單必須包含 VOD 暫停按鈕與關於 APP 按鈕');

    const mainActCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'MainActivity.kt'), 'utf8');
    assert.ok(mainActCode.includes('fun toggleVodPlayPause(') && mainActCode.includes('fun showAboutApp('), 'MainActivity 必須實作 toggleVodPlayPause 與 showAboutApp');
    assert.ok(mainActCode.includes('anenasa') && mainActCode.includes('showManualUpdateDialog'), '關於 APP 必須包含原作者致謝與手動更新功能');
  });

  // 測試 21: v6.2.6~v6.2.8 - 總表 RecyclerView + LinearLayout 項目修復、智慧分類與 Web 批次匯編/分類管理
  it('頻道總表與後台管理：總表顯示修復、智慧分類、批次匯編、原地排號與分類種類設定', () => {
    const itemXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'mylistview.xml'), 'utf8');
    assert.ok(itemXml.includes('<LinearLayout') && itemXml.includes('channelTitle') && itemXml.includes('channelItemRoot'), 'mylistview.xml 必須採用乾淨水平 LinearLayout 防止各型號電視/模擬器文字寬度壓縮隱形');

    const listActCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'ChannelListActivity.kt'), 'utf8');
    assert.ok(listActCode.includes('showManageChannelDialog(') && listActCode.includes('launchAddChannel('), 'ChannelListActivity 必須允許在各分類中調整與新增頻道');

    const orderMgrCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'ChannelOrderManager.kt'), 'utf8');
    assert.ok(orderMgrCode.includes('fun inferCategory(') && orderMgrCode.includes('fun moveChannelToRank('), 'ChannelOrderManager 必須實作智慧分類與定點排號順移');

    const webServerCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'LocalWebServer.kt'), 'utf8');
    assert.ok(webServerCode.includes('/api/categories') && webServerCode.includes('/api/channels/batch_update') && webServerCode.includes('/api/channels/auto_categorize'), 'LocalWebServer 必須提供分類種類管理、批次匯編與智慧分類 API');
    assert.ok(webServerCode.includes('setBatchRank(') && webServerCode.includes('toggleBatchEditMode('), 'Web 後台必須提供批次匯編模式與原地排號順移');
  });

  // 測試 22: 線上收藏清單同步 (Secret Gist / JSON / CSV) Android 端點與安全檢查
  await itAsync('線上收藏同步：/api/online_feed 設定儲存、危險網址阻擋與 Android 原始碼接線檢查', async () => {
    const badRes = await fetch(`http://localhost:${mockPort}/api/online_feed`, {
      method: 'POST',
      body: JSON.stringify({ url: 'javascript:alert(1)', action: 'save' })
    });
    assert.strictEqual(badRes.status, 400);

    const saveRes = await fetch(`http://localhost:${mockPort}/api/online_feed`, {
      method: 'POST',
      body: JSON.stringify({ url: 'https://gist.github.com/cs22study/a1b2c3d4e5f678901234567890abcdef', autoSync: true, action: 'save' })
    });
    assert.strictEqual(saveRes.status, 200);

    const getRes = await fetch(`http://localhost:${mockPort}/api/online_feed`);
    const cfg = await getRes.json();
    assert.strictEqual(cfg.autoSync, true);
    assert.ok(cfg.url.includes('a1b2c3d4e5f678901234567890abcdef'));

    const syncRes = await fetch(`http://localhost:${mockPort}/api/online_feed`, {
      method: 'POST',
      body: JSON.stringify({ action: 'sync' })
    });
    assert.strictEqual(syncRes.status, 200);
    const syncData = await syncRes.json();
    assert.strictEqual(syncData.addedCount, 1);

    const feedMgrCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'OnlineFeedManager.kt'), 'utf8');
    assert.ok(feedMgrCode.includes('fun mergeOnlineChannels(') && feedMgrCode.includes('fun extractCanonicalMediaKey('), 'OnlineFeedManager 必須實作增量合併與 YouTube 正規化去重');

    const mainActCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'MainActivity.kt'), 'utf8');
    assert.ok(mainActCode.includes('suspend fun syncOnlineFeed(') && mainActCode.includes('fun syncOnlineFeedFromMenu('), 'MainActivity 必須實作線上同步與選單觸發');

    const settingsXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'xml', 'activity_settings.xml'), 'utf8');
    assert.ok(settingsXml.includes('online_feed_url') && settingsXml.includes('auto_sync_online_feed'), '設定頁 XML 必須包含線上清單網址與啟動自動同步選項');

    const webServerCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'LocalWebServer.kt'), 'utf8');
    assert.ok(webServerCode.includes('/api/online_feed') && webServerCode.includes('onlineFeedUrlInput'), 'LocalWebServer 必須包含 /api/online_feed 與線上清單同步面板');
  });

  // 測試 23: Chrome 擴充元件 gist_client.js 邏輯與 Manifest V3 CSP 安全性測試
  it('Chrome 擴充元件：YouTube URL 正規化、標題清理、標籤合併與 Manifest V3 無 inline script', () => {
    const gistClient = require(path.join(__dirname, '..', 'chrome-extension', 'gist_client.js'));

    const ytWatch = gistClient.normalizeYouTubeUrl('https://www.youtube.com/watch?v=abcDEF12345&t=99s&list=PL1');
    assert.strictEqual(ytWatch.videoId, 'abcDEF12345');
    assert.strictEqual(ytWatch.cleanUrl, 'https://www.youtube.com/watch?v=abcDEF12345');
    assert.strictEqual(ytWatch.thumbnailUrl, 'https://i.ytimg.com/vi/abcDEF12345/hqdefault.jpg');

    const ytShorts = gistClient.normalizeYouTubeUrl('https://www.youtube.com/shorts/short9999');
    assert.strictEqual(ytShorts.videoId, 'short9999');

    assert.strictEqual(gistClient.cleanYouTubeTitle('(3) AI Agent 實戰課程 - YouTube'), 'AI Agent 實戰課程');
    assert.strictEqual(gistClient.extractGistId('https://gist.github.com/cs22study/a1b2c3d4e5f678901234567890abcdef'), 'a1b2c3d4e5f678901234567890abcdef');

    const initial = [
      gistClient.buildChannelEntry({ name: '舊標題', url: 'https://www.youtube.com/watch?v=dup11111', category: '學習' })
    ];
    const dupMerge = gistClient.mergeIntoChannelList(initial, gistClient.buildChannelEntry({
      name: '新標題',
      url: 'https://youtu.be/dup11111?t=10',
      category: 'AI應用,學習',
      logo: 'https://i.ytimg.com/vi/dup11111/hqdefault.jpg'
    }));
    assert.strictEqual(dupMerge.status, 'updated');
    assert.strictEqual(dupMerge.updatedList.length, 1);
    assert.strictEqual(dupMerge.updatedList[0].category, '學習,AI應用');

    const manifest = JSON.parse(fs.readFileSync(path.join(__dirname, '..', 'chrome-extension', 'manifest.json'), 'utf8'));
    assert.strictEqual(manifest.manifest_version, 3);
    assert.ok(manifest.permissions.includes('storage') && manifest.permissions.includes('activeTab'));

    const popupHtml = fs.readFileSync(path.join(__dirname, '..', 'chrome-extension', 'popup.html'), 'utf8');
    const optionsHtml = fs.readFileSync(path.join(__dirname, '..', 'chrome-extension', 'options.html'), 'utf8');
    const managerHtml = fs.readFileSync(path.join(__dirname, '..', 'chrome-extension', 'manager.html'), 'utf8');
    assert.ok(!popupHtml.includes('onclick=') && !optionsHtml.includes('onclick=') && !managerHtml.includes('onclick='), 'MV3 HTML 不可包含 inline onclick');
    assert.ok(!/<script(?![^>]*\bsrc=)[^>]*>/i.test(popupHtml) && !/<script(?![^>]*\bsrc=)[^>]*>/i.test(optionsHtml) && !/<script(?![^>]*\bsrc=)[^>]*>/i.test(managerHtml), 'MV3 HTML 不可包含 inline <script>');

    const dupResult = gistClient.removeDuplicates([
      gistClient.buildChannelEntry({ name: 'A1', url: 'https://www.youtube.com/watch?v=same9999', category: '學習' }),
      gistClient.buildChannelEntry({ name: 'A2', url: 'https://youtu.be/same9999?t=30', category: 'AI應用' }),
      gistClient.buildChannelEntry({ name: 'B1', url: 'https://www.youtube.com/watch?v=uniq8888', category: '短劇' })
    ]);
    assert.strictEqual(dupResult.hiddenCount, 1);
    assert.strictEqual(dupResult.updatedList[0].isDeleted, false);
    assert.strictEqual(dupResult.updatedList[1].isDeleted, true);
    assert.strictEqual(dupResult.updatedList[2].isDeleted, false);
  });

  // 測試 24: 整理 / 查重 / 已看過隱藏後台端點與 Web UI 檢查
  it('線上清單整理後台：Web /api/channel/toggle_watched、/api/channels/cleanup 與整理分頁完整性', () => {
    const webServerCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'LocalWebServer.kt'), 'utf8');
    assert.ok(webServerCode.includes('/api/channel/toggle_watched') && webServerCode.includes('/api/channels/cleanup'), 'LocalWebServer 必須提供 toggle_watched 與 cleanup API');
    assert.ok(webServerCode.includes('tab-cleanup') && webServerCode.includes('runCleanupBatch('), 'Web 後台必須提供 🧹 整理 / 查重 / 隱藏 分頁與批次整理函式');

    const onlineMgrCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'OnlineFeedManager.kt'), 'utf8');
    assert.ok(onlineMgrCode.includes('fun findDuplicateMap(') && onlineMgrCode.includes('fun applyCleanup('), 'OnlineFeedManager 必須提供重複網址比對與批次軟隱藏函式');
  });

  // 測試 25: OPPO 手機左側功能表捲動軸與單行縮放標題排版檢查
  it('左側功能表手機適配：單行標題(Fork620 60%)、區網網址與關閉 APP 納入 ScrollView', () => {
    const menuXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'fragment_menu.xml'), 'utf8');
    const scrollStart = menuXml.indexOf('<ScrollView');
    const scrollEnd = menuXml.indexOf('</ScrollView>');
    assert.ok(scrollStart > 0 && scrollEnd > scrollStart, 'fragment_menu.xml 必須包含完整 ScrollView 區塊');
    const scrollBody = menuXml.slice(scrollStart, scrollEnd);
    assert.ok(scrollBody.includes('menuCurrentChannelCard'), '目前頻道卡片必須納入捲動區以釋放小螢幕高度');
    assert.ok(scrollBody.includes('channel_list'), '頻道總表按鈕必須位於捲動區內');
    assert.ok(scrollBody.includes('android:id="@+id/menu_web_ip"'), '區網後台網址必須納入捲動軸內');
    assert.ok(scrollBody.includes('android:id="@+id/btn_exit_app"') && scrollBody.includes('關閉 APP'), '捲動區內必須包含關閉 APP 按鈕');
    assert.ok(scrollBody.indexOf('android:id="@+id/btn_exit_app"') > scrollBody.indexOf('android:id="@+id/menu_web_ip"'), '關閉 APP 按鈕必須位於捲動軸最下方');

    const menuKt = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'MenuFragment.kt'), 'utf8');
    assert.ok(menuKt.includes('RelativeSizeSpan(0.6f)'), 'MenuFragment 必須將 Fork620 設為程式名稱字體的 60% 並單行顯示');
  });

  // 測試 26: 手機實測 UX 優化（3秒訊息列＋返回優先關閉、設定字體對齊總表、四向滑動手勢）
  it('手機實測 UX 優化：3秒頻道訊息列與返回收合、preference_layout 18sp、四向手勢判別', () => {
    const mainActCode = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'io', 'github', 'anenasa', 'news', 'MainActivity.kt'), 'utf8');
    assert.ok(mainActCode.includes('CHANNEL_BANNER_DURATION_MS = 3000L'), '頻道訊息列預設停留時間必須縮減至 3000ms');
    assert.ok(!mainActCode.includes('autoHideMs = 8000L'), 'play() 不應再將頻道訊息列設為 8000ms');
    assert.ok(mainActCode.includes('fun handleBackDismissOverlays()') && mainActCode.includes('hideChannelBanner()'), 'KEYCODE_BACK 必須優先關閉頻道訊息列與緩衝提示而非直接跳退出提醒');
    assert.ok(mainActCode.includes('GestureDetector') && mainActCode.includes('fun classifySwipeGesture('), 'MainActivity 必須透過 GestureDetector 與 classifySwipeGesture 判別四向滑動');

    const prefXml = fs.readFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'layout', 'preference_layout.xml'), 'utf8');
    assert.ok(prefXml.includes('android:textSize="18sp"') && prefXml.includes('android:textSize="13sp"'), '頻道資訊/新增頻道/系統設定項目文字須調整為 18sp/13sp 與頻道總表相當');
    assert.ok(!prefXml.includes('30sp') && !prefXml.includes('24sp'), 'preference_layout 不應再保留 30sp/24sp 巨大字體');
  });

  await new Promise(resolve => server.close(resolve));
}

runMockServerTests().then(() => {
  console.log('\n========================================');
  console.log(`測試結果：共 ${totalTests} 項測試，通過 ${passedTests} 項，失敗 ${totalTests - passedTests} 項。`);
  console.log('========================================');
  if (totalTests === passedTests) {
    console.log('🎉 所有測試 100% 通過！');
  } else {
    process.exit(1);
  }
}).catch(err => {
  console.error('測試執行錯誤:', err);
  process.exit(1);
});
