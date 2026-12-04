/**
 * Shared YouTube URL normalizer & GitHub Secret Gist client (works in Chrome Extension & Node.js tests).
 */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) {
    module.exports = factory();
  } else {
    root.Fork620Gist = factory();
  }
})(typeof self !== 'undefined' ? self : this, function () {
  const DEFAULT_FILENAME = 'youtube_favorites.json';
  const PRESET_CATEGORIES = ['短劇', '學習', '生活', 'AI應用', '新聞台', '財經台', '流行音樂', '自訂喜愛'];

  function normalizeYouTubeUrl(rawUrl) {
    if (!rawUrl || typeof rawUrl !== 'string') return null;
    let parsed;
    try {
      parsed = new URL(rawUrl.trim());
    } catch (_) {
      return null;
    }
    const host = parsed.hostname.toLowerCase();
    const isYt =
      host === 'youtu.be' ||
      host === 'youtube.com' ||
      host.endsWith('.youtube.com') ||
      host === 'youtube-nocookie.com';
    if (!isYt) return null;

    let videoId = '';
    if (host === 'youtu.be') {
      videoId = parsed.pathname.replace(/^\/+/, '').split('/')[0] || '';
    } else if (parsed.pathname === '/watch') {
      videoId = parsed.searchParams.get('v') || '';
    } else if (parsed.pathname.startsWith('/shorts/')) {
      videoId = parsed.pathname.split('/')[2] || '';
    } else if (parsed.pathname.startsWith('/live/')) {
      videoId = parsed.pathname.split('/')[2] || '';
    } else if (parsed.pathname.startsWith('/embed/')) {
      videoId = parsed.pathname.split('/')[2] || '';
    }

    if (videoId && /^[A-Za-z0-9_-]{6,20}$/.test(videoId)) {
      return {
        videoId,
        cleanUrl: 'https://www.youtube.com/watch?v=' + videoId,
        thumbnailUrl: 'https://i.ytimg.com/vi/' + videoId + '/hqdefault.jpg'
      };
    }

    // Fallback for YouTube channel /handle/live pages
    if (parsed.pathname.includes('/@') || parsed.pathname.includes('/channel/')) {
      return {
        videoId: '',
        cleanUrl: parsed.origin + parsed.pathname,
        thumbnailUrl: ''
      };
    }

    return null;
  }

  function cleanYouTubeTitle(rawTitle) {
    if (!rawTitle || typeof rawTitle !== 'string') return '';
    return rawTitle
      .replace(/^\(\d+\)\s*/, '')
      .replace(/\s*-\s*YouTube$/i, '')
      .trim();
  }

  function extractGistId(input) {
    if (!input || typeof input !== 'string') return '';
    const trimmed = input.trim();
    if (/^[a-fA-F0-9]{20,40}$/.test(trimmed)) return trimmed;
    try {
      const u = new URL(trimmed);
      if (u.hostname === 'gist.github.com' || u.hostname === 'gist.githubusercontent.com') {
        const parts = u.pathname.split('/').filter(Boolean);
        for (const part of parts) {
          if (/^[a-fA-F0-9]{20,40}$/.test(part)) return part;
        }
      }
    } catch (_) {}
    return '';
  }

  function parseCategoryTags(raw) {
    if (!raw || typeof raw !== 'string') return [];
    const seen = new Set();
    const out = [];
    raw.split(/[,、;]/).forEach(part => {
      const t = part.trim();
      if (t && !seen.has(t.toLowerCase())) {
        seen.add(t.toLowerCase());
        out.push(t);
      }
    });
    return out;
  }

  function buildChannelEntry({ name, url, category, logo, format }) {
    const cleanName = String(name || '').trim();
    const cleanUrl = String(url || '').trim();
    const tags = parseCategoryTags(category || '');
    return {
      name: cleanName,
      url: cleanUrl,
      category: tags.join(','),
      logo: String(logo || '').trim(),
      'ytdl-format': String(format || 'bv*[height<=1080]+ba/b').trim(),
      isDeleted: false,
      addedAt: new Date().toISOString()
    };
  }

  function canonicalKey(url) {
    const yt = normalizeYouTubeUrl(url);
    if (yt && yt.videoId) return 'yt:' + yt.videoId;
    return String(url || '').trim();
  }

  function mergeIntoChannelList(existingList, newEntry) {
    const list = Array.isArray(existingList) ? existingList.map(item => ({ ...item })) : [];
    const newKey = canonicalKey(newEntry.url);
    const existingIdx = list.findIndex(item => canonicalKey(item.url) === newKey && !item.isDeleted);

    if (existingIdx >= 0) {
      const prev = list[existingIdx];
      const mergedTags = parseCategoryTags([prev.category, newEntry.category].filter(Boolean).join(','));
      const updated = {
        ...prev,
        name: newEntry.name || prev.name,
        category: mergedTags.join(','),
        logo: newEntry.logo || prev.logo || ''
      };
      list[existingIdx] = updated;
      return { updatedList: list, status: 'updated', index: existingIdx };
    }

    list.push(newEntry);
    return { updatedList: list, status: 'added', index: list.length - 1 };
  }

  function buildGistPayload(channelList, feedName) {
    return {
      feedName: feedName || '新聞直播 Fork620 YouTube 線上收藏清單',
      updatedAt: new Date().toISOString(),
      channelList: channelList
    };
  }

  function parseGistFileContent(rawText) {
    if (!rawText || !rawText.trim()) return [];
    const parsed = JSON.parse(rawText);
    if (Array.isArray(parsed)) return parsed;
    if (parsed && Array.isArray(parsed.channelList)) return parsed.channelList;
    return [];
  }

  function buildStableRawUrl(gistData, filename) {
    const targetName = filename || DEFAULT_FILENAME;
    const owner = gistData && gistData.owner && gistData.owner.login ? gistData.owner.login : '';
    const gistId = gistData && gistData.id ? gistData.id : '';
    if (owner && gistId) {
      return 'https://gist.githubusercontent.com/' + owner + '/' + gistId + '/raw/' + encodeURIComponent(targetName);
    }
    if (gistId) {
      return 'https://gist.github.com/' + gistId;
    }
    return '';
  }

  async function githubRequest(url, token, options = {}) {
    const headers = {
      Accept: 'application/vnd.github+json',
      Authorization: 'Bearer ' + token,
      'X-GitHub-Api-Version': '2022-11-28',
      ...(options.headers || {})
    };
    const resp = await fetch(url, { ...options, headers });
    const text = await resp.text();
    let json = null;
    try {
      json = text ? JSON.parse(text) : null;
    } catch (_) {}
    if (!resp.ok) {
      const msg = (json && json.message) ? json.message : ('HTTP ' + resp.status);
      throw new Error(msg);
    }
    return json;
  }

  async function fetchGistFeed({ token, gistId, filename }) {
    const targetName = filename || DEFAULT_FILENAME;
    const gist = await githubRequest('https://api.github.com/gists/' + encodeURIComponent(gistId), token);
    const files = gist.files || {};
    const fileObj = files[targetName] || Object.values(files)[0];
    let content = '';
    if (fileObj) {
      if (fileObj.truncated && fileObj.raw_url) {
        const r = await fetch(fileObj.raw_url);
        content = await r.text();
      } else {
        content = fileObj.content || '';
      }
    }
    return {
      gist,
      channelList: parseGistFileContent(content),
      stableRawUrl: buildStableRawUrl(gist, targetName)
    };
  }

  async function saveGistFeed({ token, gistId, filename, channelList }) {
    const targetName = filename || DEFAULT_FILENAME;
    const payload = buildGistPayload(channelList);
    const body = JSON.stringify({
      files: {
        [targetName]: {
          content: JSON.stringify(payload, null, 2)
        }
      }
    });
    const gist = await githubRequest('https://api.github.com/gists/' + encodeURIComponent(gistId), token, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body
    });
    return {
      gist,
      stableRawUrl: buildStableRawUrl(gist, targetName)
    };
  }

  async function createSecretGist({ token, filename }) {
    const targetName = filename || DEFAULT_FILENAME;
    const initial = buildGistPayload([]);
    const body = JSON.stringify({
      description: '新聞直播 Fork620 - YouTube 線上收藏清單 (Secret Gist)',
      public: false,
      files: {
        [targetName]: {
          content: JSON.stringify(initial, null, 2)
        }
      }
    });
    const gist = await githubRequest('https://api.github.com/gists', token, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body
    });
    return {
      gistId: gist.id,
      htmlUrl: gist.html_url,
      stableRawUrl: buildStableRawUrl(gist, targetName)
    };
  }

  function findDuplicates(channelList) {
    const list = Array.isArray(channelList) ? channelList : [];
    const primaryByKey = new Map();
    const firstAnyByKey = new Map();
    list.forEach((item, idx) => {
      const key = canonicalKey(item && item.url);
      if (!key) return;
      if (!firstAnyByKey.has(key)) firstAnyByKey.set(key, idx);
      if (!item.isDeleted && !primaryByKey.has(key)) primaryByKey.set(key, idx);
    });
    const dupMap = new Map();
    list.forEach((item, idx) => {
      const key = canonicalKey(item && item.url);
      if (!key) return;
      const primary = primaryByKey.has(key) ? primaryByKey.get(key) : firstAnyByKey.get(key);
      if (primary !== undefined && primary !== idx) {
        dupMap.set(idx, primary);
      }
    });
    return dupMap;
  }

  function removeDuplicates(channelList) {
    const list = Array.isArray(channelList) ? channelList.map(item => ({ ...item })) : [];
    const dupMap = findDuplicates(list);
    let hiddenCount = 0;
    dupMap.forEach((_primary, dupIdx) => {
      if (!list[dupIdx].isDeleted) {
        list[dupIdx].isDeleted = true;
        hiddenCount++;
      }
    });
    return { updatedList: list, hiddenCount };
  }

  return {
    DEFAULT_FILENAME,
    PRESET_CATEGORIES,
    normalizeYouTubeUrl,
    cleanYouTubeTitle,
    extractGistId,
    parseCategoryTags,
    buildChannelEntry,
    canonicalKey,
    mergeIntoChannelList,
    findDuplicates,
    removeDuplicates,
    buildGistPayload,
    parseGistFileContent,
    buildStableRawUrl,
    fetchGistFeed,
    saveGistFeed,
    createSecretGist
  };
});
