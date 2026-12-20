/* 听屿 · 软路由服务端 — 原生 ES2020 管理端与网页试听播放器 */
(() => {
  'use strict';

  const TOKEN_KEY = 'tingyu_server_token';
  const VOLUME_KEY = 'tingyu_volume';

  const PRESETS = {
    deepseek: { base_url: 'https://api.deepseek.com/v1', model: 'deepseek-chat' },
    qwen: { base_url: 'https://dashscope.aliyuncs.com/compatible-mode/v1', model: 'qwen-plus' },
    kimi: { base_url: 'https://api.moonshot.cn/v1', model: 'moonshot-v1-8k' },
    openai: { base_url: 'https://api.openai.com/v1', model: 'gpt-4o-mini' },
    ollama: { base_url: 'http://127.0.0.1:11434/v1', model: 'qwen2.5:7b' },
    custom: { base_url: '', model: '' },
  };

  const JOB_STATUS_LABEL = { queued: '排队中', running: '运行中', succeeded: '已完成', failed: '失败', cancelled: '已取消' };
  const JOB_TYPE_LABEL = { scan: '扫描来源', ai_enrich_batch: '批量 AI 补全', enrich_batch: '多源匹配曲库' };
  const TAB_TITLES = { overview: '概览', tracks: '曲库', albums: '专辑', artists: '艺术家', playlists: '歌单', sources: '来源', ai: 'AI 补全' };
  const PROVIDER_LABELS = { qqmusic: 'QQ 音乐', netease: '网易云音乐', kugou: '酷狗音乐', itunes: 'iTunes', lrclib: 'LRCLIB', ai: 'AI' };

  const ICON = {
    play: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M8 5v14l11-7z"/></svg>',
    pause: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M7 5h4v14H7zM13 5h4v14h-4z"/></svg>',
    prev: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M7 5h2v14H7zM19 5v14L9 12z"/></svg>',
    next: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M15 5h2v14h-2zM5 5l10 7-10 7z"/></svg>',
    heart: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"><path d="M12 20s-7-4.4-7-9.5A3.8 3.8 0 0 1 12 7a3.8 3.8 0 0 1 7 3.5C19 15.6 12 20 12 20z"/></svg>',
    heartFilled: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 20s-7-4.4-7-9.5A3.8 3.8 0 0 1 12 7a3.8 3.8 0 0 1 7 3.5C19 15.6 12 20 12 20z"/></svg>',
    plus: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M12 5v14M5 12h14"/></svg>',
    lyrics: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><path d="M5 7h14M5 12h10M5 17h7"/></svg>',
    spark: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M12 4l1.5 4.5L18 10l-4.5 1.5L12 16l-1.5-4.5L6 10l4.5-1.5L12 4z"/></svg>',
    match: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M9 18V6l9-2v10"/><circle cx="6" cy="18" r="2.4"/><circle cx="15" cy="16" r="2.4"/><path d="M19 3l.7 2.1L22 6l-2.3.9L19 9l-.7-2.1L16 6l2.3-.9L19 3z"/></svg>',
    trash: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M5 7h14M9 7V5h6v2M8 7l1 12h6l1-12"/></svg>',
    refresh: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M20 11a8 8 0 1 0-2.3 5.7"/><path d="M20 4v7h-7"/></svg>',
    close: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><path d="M6 6l12 12M18 6L6 18"/></svg>',
    folder: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round"><path d="M3 7a2 2 0 0 1 2-2h5l2 2h7a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7z"/></svg>',
    music: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M9 18V5l12-2v13"/><circle cx="6" cy="18" r="3"/><circle cx="18" cy="16" r="3"/></svg>',
    artist: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="8" r="4"/><path d="M4 20c0-4 3.6-6.5 8-6.5s8 2.5 8 6.5"/></svg>',
    edit: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M4 20h4l10.5-10.5-4-4L4 16v4z"/><path d="M13.5 6.5l4 4"/></svg>',
    search: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/></svg>',
    volume: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M4 9v6h4l5 4V5L8 9H4z"/><path d="M16.5 8.5a5 5 0 0 1 0 7"/><path d="M19 6a8 8 0 0 1 0 12"/></svg>',
    mute: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M4 9v6h4l5 4V5L8 9H4z"/><path d="M17 9l4 6M21 9l-4 6"/></svg>',
    more: '<svg viewBox="0 0 24 24" fill="currentColor"><circle cx="5" cy="12" r="1.8"/><circle cx="12" cy="12" r="1.8"/><circle cx="19" cy="12" r="1.8"/></svg>',
  };

  const $ = (sel, root = document) => root.querySelector(sel);
  const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));

  const ESC_MAP = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
  function esc(value) {
    return String(value == null ? '' : value).replace(/[&<>"']/g, (ch) => ESC_MAP[ch]);
  }
  function pad2(n) { return String(n).padStart(2, '0'); }
  function fmtTime(seconds) {
    const total = Math.max(0, Math.floor(Number(seconds) || 0));
    return `${Math.floor(total / 60)}:${pad2(total % 60)}`;
  }
  function fmtDuration(ms) {
    const total = Math.max(0, Math.round(Number(ms || 0) / 1000));
    const h = Math.floor(total / 3600);
    const m = Math.floor((total % 3600) / 60);
    const s = total % 60;
    return h > 0 ? `${h}:${pad2(m)}:${pad2(s)}` : `${m}:${pad2(s)}`;
  }
  function fmtDate(iso) {
    if (!iso) return '—';
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return '—';
    return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())} ${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
  }
  function debounce(fn, wait) {
    let timer = null;
    return (...args) => {
      clearTimeout(timer);
      timer = setTimeout(() => fn(...args), wait);
    };
  }
  function toast(message, kind = 'info') {
    const root = $('#toast-root');
    if (!root) return;
    const el = document.createElement('div');
    el.className = `toast ${kind || ''}`.trim();
    el.textContent = message;
    root.appendChild(el);
    setTimeout(() => {
      el.style.opacity = '0';
      el.style.transition = 'opacity 0.2s ease';
      setTimeout(() => el.remove(), 230);
    }, 3400);
  }

  class ApiError extends Error {
    constructor(status, code, message, payload) {
      super(message);
      this.status = status;
      this.code = code;
      this.payload = payload;
    }
  }

  const state = {
    token: localStorage.getItem(TOKEN_KEY) || '',
    version: '',
    info: null,
    tab: 'overview',
    loginVisible: true,
    loggingIn: false,
    pollTimer: null,
    prevActiveJobs: undefined,
    sources: [],
    jobs: [],
    trackQuery: { q: '', favorite: false, source_id: '', limit: 50, offset: 0, sort: 'title', order: 'asc' },
    tracks: null,
    albums: { items: [], total: 0, offset: 0, limit: 24, q: '' },
    albumDetail: null,
    artists: { items: [], total: 0, offset: 0, limit: 24, q: '' },
    artistDetail: null,
    playlists: null,
    playlistDetail: null,
    currentTrack: null,
    queue: [],
    queueIndex: -1,
    playedTrackId: null,
    seeking: false,
    lyrics: {
      open: false,
      track: null,
      text: '',
      parsed: [],
      timed: false,
      active: -1,
      tab: 'view',
      candidates: [],
      failedSources: [],
    },
    ai: null,
    aiBatchJobId: null,
    enrichBatchJobId: null,
    modal: null,
    qm: null,
  };

  const trackCache = new Map();
  function cacheTracks(list) {
    for (const track of list || []) {
      if (track && track.id) trackCache.set(track.id, track);
    }
  }
  function trackById(id) { return trackCache.get(id) || null; }

  const audio = new Audio();
  audio.preload = 'metadata';
  const savedVolume = Number(localStorage.getItem(VOLUME_KEY));
  audio.volume = Number.isFinite(savedVolume) && savedVolume >= 0 && savedVolume <= 1 ? savedVolume : 0.8;

  function apiUrl(path) { return '/api/v1' + path; }
  function streamUrl(id) { return `/api/v1/tracks/${encodeURIComponent(id)}/stream?token=${encodeURIComponent(state.token)}`; }
  function coverUrl(id, version) {
    let url = `/api/v1/tracks/${encodeURIComponent(id)}/cover?token=${encodeURIComponent(state.token)}`;
    if (version) url += `&v=${encodeURIComponent(version)}`;
    return url;
  }

  async function api(path, options = {}) {
    const headers = {};
    if (state.token) headers.Authorization = `Bearer ${state.token}`;
    const init = { method: options.method || 'GET', headers };
    if (options.body !== undefined) {
      headers['Content-Type'] = 'application/json';
      init.body = JSON.stringify(options.body);
    }
    let res;
    try {
      res = await fetch(apiUrl(path), init);
    } catch (err) {
      throw new ApiError(0, 'network_error', '无法连接服务端，请检查网络或服务状态', null);
    }
    const text = await res.text();
    let data = null;
    if (text) {
      try { data = JSON.parse(text); } catch (err) { data = text; }
    }
    if (!res.ok) {
      const errObj = data && typeof data === 'object' && data.error ? data.error : null;
      const message = errObj && errObj.message ? errObj.message : `请求失败（${res.status}）`;
      const code = errObj && errObj.code ? errObj.code : 'error';
      if (res.status === 401) handleSessionExpired();
      throw new ApiError(res.status, code, message, data);
    }
    return data;
  }

  function showLogin(message) {
    state.loginVisible = true;
    const screen = $('#login-screen');
    if (screen) screen.classList.remove('hidden');
    const err = $('#login-error');
    if (err) {
      if (message) {
        err.textContent = message;
        err.classList.remove('hidden');
      } else {
        err.textContent = '';
        err.classList.add('hidden');
      }
    }
    const input = $('#login-token');
    if (input) input.focus();
  }

  function hideLogin() {
    state.loginVisible = false;
    const screen = $('#login-screen');
    if (screen) screen.classList.add('hidden');
  }

  async function verifyAndEnter(token, fromForm) {
    let res;
    try {
      res = await fetch('/api/v1/info', { headers: { Authorization: `Bearer ${token}` } });
    } catch (err) {
      if (fromForm) showLogin('无法连接服务端，请检查网络或服务状态。');
      return false;
    }
    const text = await res.text();
    let data = null;
    if (text) { try { data = JSON.parse(text); } catch (err) { data = null; } }
    if (!res.ok) {
      let message = res.status === 401 ? '访问令牌无效，请重新输入。' : `无法连接服务端（${res.status}）。`;
      if (data && data.error && data.error.message) message = data.error.message;
      if (fromForm) showLogin(message);
      return false;
    }
    state.token = token;
    localStorage.setItem(TOKEN_KEY, token);
    state.info = data;
    state.version = (data && data.version) || 'dev';
    hideLogin();
    enterApp();
    return true;
  }

  function enterApp() {
    renderInfo();
    switchTab('overview');
    startPolling();
    refreshSources(true);
  }

  function handleSessionExpired() {
    if (state.loginVisible) return;
    logout('登录已失效，请重新输入访问令牌。');
  }

  function logout(message) {
    stopPolling();
    try { audio.pause(); } catch (err) { /* ignore */ }
    try {
      audio.removeAttribute('src');
      audio.load();
    } catch (err) { /* ignore */ }
    state.token = '';
    localStorage.removeItem(TOKEN_KEY);
    state.info = null;
    state.version = '';
    state.jobs = [];
    state.sources = [];
    state.tracks = null;
    state.playlists = null;
    state.playlistDetail = null;
    state.albumDetail = null;
    state.artistDetail = null;
    state.currentTrack = null;
    state.queue = [];
    state.queueIndex = -1;
    state.playedTrackId = null;
    state.ai = null;
    state.aiBatchJobId = null;
    state.enrichBatchJobId = null;
    state.prevActiveJobs = undefined;
    trackCache.clear();
    closeModal();
    closeLyricsDrawer();
    resetPlayerUI();
    showLogin(message || '');
  }

  /* ---------------- Info & jobs ---------------- */

  async function refreshInfo() {
    try {
      const info = await api('/info');
      state.info = info;
      state.version = info.version || state.version;
      renderInfo();
    } catch (err) {
      if (err.status !== 401) console.warn('info refresh failed', err);
    }
  }

  function renderInfo() {
    const info = state.info;
    if (!info) return;
    const counts = info.counts || {};
    const version = info.version || state.version || 'dev';
    const badge = $('#version-badge');
    if (badge) badge.textContent = `v${version}`;
    const statusText = $('#sidebar-status-text');
    if (statusText) statusText.textContent = `服务正常 · v${version}`;
    const statsEl = $('#overview-stats');
    if (statsEl) {
      const cards = [
        ['曲目', counts.tracks || 0, '首'],
        ['专辑', counts.albums || 0, '张'],
        ['艺术家', counts.artists || 0, '位'],
        ['歌单', counts.playlists || 0, '个'],
        ['来源', counts.sources || 0, '个'],
      ];
      statsEl.innerHTML = cards.map(([label, value, unit]) =>
        `<div class="stat-card"><div class="stat-label">${label}</div><div class="stat-value">${Number(value)}<small>${unit}</small></div></div>`
      ).join('');
    }
    const jobsSummary = $('#jobs-summary');
    if (jobsSummary) {
      jobsSummary.textContent = info.active_jobs > 0 ? `${info.active_jobs} 个任务进行中` : '暂无进行中的任务';
    }
  }

  function isJobActive(job) {
    return job && (job.status === 'queued' || job.status === 'running');
  }

  function renderJobCard(job) {
    const progress = job.progress || { done: 0, total: 0, current: '' };
    const total = Number(progress.total || 0);
    const done = Number(progress.done || 0);
    const active = isJobActive(job);
    const pct = total > 0 ? Math.min(100, Math.round((done / total) * 100)) : 0;
    const indeterminate = active && total <= 0;
    const fillClass = `progress-fill${indeterminate ? ' indeterminate' : ''}${job.status === 'succeeded' ? ' success' : ''}`;
    const fillStyle = indeterminate ? '' : `width:${pct}%`;
    const progressHTML = `<div class="job-progress-line"><div class="progress-track"><div class="${fillClass}" style="${fillStyle}"></div></div><div class="job-progress-text">${total > 0 ? `${done} / ${total}` : (active ? '处理中…' : '—')}</div></div>`;
    let resultHTML = '';
    if (job.result && job.type === 'scan' && Array.isArray(job.result.sources) && (job.status === 'succeeded' || job.status === 'failed' || job.status === 'cancelled')) {
      const lines = job.result.sources.map((s) => `${s.source_name || s.source_id}：${s.status || ''}${s.message ? `（${s.message}）` : ''}`);
      if (lines.length) {
        resultHTML = `<div class="job-result">${lines.map((line) => `<div class="job-result-line">${esc(line)}</div>`).join('')}</div>`;
      }
    } else if (job.result && job.type === 'ai_enrich_batch' && (job.status === 'succeeded' || job.status === 'failed' || job.status === 'cancelled')) {
      const r = job.result;
      const summary = r.message || `识别 ${r.recognized || 0} / ${r.total || 0} 首，写入 ${r.changed || 0} 首`;
      resultHTML = `<div class="job-result"><div class="job-result-line">${esc(summary)}</div></div>`;
    } else if (job.result && job.type === 'enrich_batch' && (job.status === 'succeeded' || job.status === 'failed' || job.status === 'cancelled')) {
      const r = job.result;
      const summary = r.message || `共处理 ${r.attempted ?? r.total ?? 0} 首，补全 ${r.changed || 0} 首（封面 ${r.covers || 0} / 歌词 ${r.lyrics || 0}）`;
      const detail = `尝试 ${r.attempted ?? 0} / ${r.total ?? 0} 首 · 跳过 ${r.skipped || 0} · 离线 ${r.offline || 0} · 失败 ${r.failed || 0}`;
      resultHTML = `<div class="job-result"><div class="job-result-line">${esc(summary)}</div><div class="job-result-line job-result-detail">${esc(detail)}</div></div>`;
    }
    const current = active && progress.current ? `<div class="job-current">当前：${esc(progress.current)}</div>` : '';
    const error = job.error ? `<div class="job-error">${esc(job.error.message || job.error.code)}</div>` : '';
    const cancel = active ? `<div class="job-actions"><button class="btn btn-sm btn-danger" type="button" data-action="cancel-job" data-job-id="${esc(job.id)}">取消任务</button></div>` : '';
    return `<div class="job-card" data-job-id="${esc(job.id)}">
      <div class="job-top">
        <span class="job-type">${esc(JOB_TYPE_LABEL[job.type] || job.type)}</span>
        <span class="badge ${esc(job.status)}">${esc(JOB_STATUS_LABEL[job.status] || job.status)}</span>
        <span class="job-id">${esc(job.id)}</span>
        <span class="job-time">${esc(fmtDate(job.created_at))}</span>
      </div>
      ${progressHTML}${current}${resultHTML}${error}${cancel}
    </div>`;
  }

  function renderJobs() {
    const el = $('#jobs-list');
    if (!el) return;
    if (!state.jobs.length) {
      el.innerHTML = `<div class="empty-state">${ICON.refresh}<div>还没有任务记录</div><div class="hint">点击「扫描全部来源」开始同步曲库</div></div>`;
      return;
    }
    el.innerHTML = state.jobs.map(renderJobCard).join('');
  }

  function renderEnrichBatch() {
    const el = $('#tracks-enrich-status');
    if (!el) return;
    let job = null;
    if (state.enrichBatchJobId) job = state.jobs.find((j) => j.id === state.enrichBatchJobId) || null;
    if (!job) job = state.jobs.find((j) => j.type === 'enrich_batch') || null;
    if (!job) { el.innerHTML = ''; return; }
    el.innerHTML = renderJobCard(job);
  }

  function renderAIBatch() {
    const el = $('#ai-batch-status');
    if (!el) return;
    let job = null;
    if (state.aiBatchJobId) job = state.jobs.find((j) => j.id === state.aiBatchJobId) || null;
    if (!job) job = state.jobs.find((j) => j.type === 'ai_enrich_batch') || null;
    if (!job) {
      el.innerHTML = `<div class="hint">暂无批量补全任务。启用并保存 AI 配置后即可启动。</div>`;
      return;
    }
    el.innerHTML = renderJobCard(job);
  }

  async function pollJobs() {
    if (!state.token) return;
    try {
      const data = await api('/jobs?limit=30');
      state.jobs = data.items || [];
      renderJobs();
      renderAIBatch();
      renderEnrichBatch();
      const active = state.jobs.filter(isJobActive).length;
      if (state.prevActiveJobs !== undefined && state.prevActiveJobs !== active) {
        await refreshInfo();
        renderJobs();
        if (state.prevActiveJobs > 0 && active === 0) {
          await onJobsSettled();
        }
      }
      state.prevActiveJobs = active;
    } catch (err) {
      /* polling failures are handled on the next tick; 401 is handled in api() */
    }
  }

  async function onJobsSettled() {
    if (state.tab === 'sources') await refreshSources(true);
    else if (state.tab === 'overview') { /* info already refreshed */ }
    else if (state.tab === 'tracks') await loadTracks();
    else if (state.tab === 'albums') { if (state.albumDetail) await openAlbum(state.albumDetail.album, true); else await loadAlbums(); }
    else if (state.tab === 'artists') { if (state.artistDetail) await openArtist(state.artistDetail.artist, true); else await loadArtists(); }
    else if (state.tab === 'playlists') { if (state.playlistDetail) await openPlaylist(state.playlistDetail.id); else await loadPlaylists(); }
  }

  function startPolling() {
    stopPolling();
    pollJobs();
    state.pollTimer = setInterval(pollJobs, 2000);
  }

  function stopPolling() {
    if (state.pollTimer) {
      clearInterval(state.pollTimer);
      state.pollTimer = null;
    }
  }

  /* ---------------- Tabs ---------------- */

  function resetAlbumsView() {
    state.albumDetail = null;
    const detail = $('#albums-detail');
    const browser = $('#albums-browser');
    if (detail) detail.classList.add('hidden');
    if (browser) browser.classList.remove('hidden');
  }
  function resetArtistsView() {
    state.artistDetail = null;
    const detail = $('#artists-detail');
    const browser = $('#artists-browser');
    if (detail) detail.classList.add('hidden');
    if (browser) browser.classList.remove('hidden');
  }
  function resetPlaylistsView() {
    state.playlistDetail = null;
    const detail = $('#playlists-detail');
    const browser = $('#playlists-browser');
    if (detail) detail.classList.add('hidden');
    if (browser) browser.classList.remove('hidden');
  }

  async function switchTab(tab) {
    if (!TAB_TITLES[tab]) return;
    state.tab = tab;
    $$('.nav-item').forEach((btn) => btn.classList.toggle('active', btn.dataset.tab === tab));
    $$('.view').forEach((view) => view.classList.toggle('hidden', view.id !== `view-${tab}`));
    const title = $('#page-title');
    if (title) title.textContent = TAB_TITLES[tab];
    document.body.classList.remove('sidebar-open');
    if (tab === 'overview') {
      renderInfo();
      renderJobs();
      await refreshInfo();
      await pollJobs();
    } else if (tab === 'tracks') {
      if (!state.sources.length) await refreshSources(true);
      renderEnrichBatch();
      await loadTracks();
    } else if (tab === 'albums') {
      resetAlbumsView();
      await loadAlbums();
    } else if (tab === 'artists') {
      resetArtistsView();
      await loadArtists();
    } else if (tab === 'playlists') {
      resetPlaylistsView();
      await loadPlaylists();
    } else if (tab === 'sources') {
      await refreshSources();
      await refreshInfo();
    } else if (tab === 'ai') {
      await loadAISettings();
      renderAIBatch();
    }
  }

  /* ---------------- Sources ---------------- */

  function kindLabel(kind) {
    if (kind === 'local') return '本地目录';
    if (kind === 'webdav') return 'WebDAV';
    if (kind === 'quark') return '夸克网盘';
    return kind || '来源';
  }
  function sourceName(id) {
    const src = state.sources.find((s) => s.id === id);
    return src ? src.name : id;
  }

  async function refreshSources(quiet = false) {
    try {
      const data = await api('/sources');
      state.sources = data.items || [];
      renderSources();
      renderTrackSourceFilter();
      return state.sources;
    } catch (err) {
      if (!quiet && err.status !== 401) toast(err.message, 'error');
      return state.sources;
    }
  }

  function renderTrackSourceFilter() {
    const select = $('#track-source-filter');
    if (!select) return;
    const current = state.trackQuery.source_id || '';
    const options = ['<option value="">全部来源</option>'].concat(
      state.sources.map((s) => `<option value="${esc(s.id)}">${esc(s.name || s.id)}</option>`)
    );
    select.innerHTML = options.join('');
    if (current && state.sources.some((s) => s.id === current)) select.value = current;
    else { select.value = ''; state.trackQuery.source_id = ''; }
  }

  function renderSources() {
    const el = $('#sources-list');
    if (!el) return;
    if (!state.sources.length) {
      el.innerHTML = `<div class="source-card"><div class="empty-state">${ICON.folder}<div>还没有音乐来源</div><div class="hint">添加本地目录、WebDAV 或登录夸克网盘开始建立曲库</div></div></div>`;
      return;
    }
    el.innerHTML = state.sources.map((src) => {
      const details = [];
      if (src.kind === 'local') {
        details.push(`<div><span class="label">目录</span>${esc(src.local_folder_path || '—')}</div>`);
      } else if (src.kind === 'webdav') {
        details.push(`<div><span class="label">地址</span>${esc(src.webdav_url || '—')}</div>`);
        details.push(`<div><span class="label">账号</span>${esc(src.webdav_username || '—')}${src.webdav_root_path ? ` · ${esc(src.webdav_root_path)}` : ''}</div>`);
      } else if (src.kind === 'quark') {
        details.push(`<div><span class="label">账号</span>${esc(src.quark_account_name || '—')}</div>`);
        details.push(`<div><span class="label">目录</span>${esc(src.quark_folder_path || src.quark_folder_fid || '—')}</div>`);
      }
      return `<div class="source-card">
        <div class="source-top">
          <span class="badge kind-${esc(src.kind)}">${esc(kindLabel(src.kind))}</span>
          <h3 title="${esc(src.name || src.id)}">${esc(src.name || src.id)}</h3>
        </div>
        <div class="source-detail">${details.join('')}</div>
        <div class="source-meta">
          <span><strong>${Number(src.track_count || 0)}</strong> 首曲目</span>
          <span>${esc(src.sync_status || '未同步')}</span>
          <span>最近同步 ${esc(fmtDate(src.last_synced_at))}</span>
        </div>
        <div class="source-action">
          <button class="btn btn-sm" type="button" data-action="scan-source" data-source-id="${esc(src.id)}">扫描</button>
          ${src.kind === 'quark' ? `<button class="btn btn-sm" type="button" data-action="relogin-quark" data-source-id="${esc(src.id)}">重新登录</button>` : ''}
          <button class="btn btn-sm btn-danger" type="button" data-action="delete-source" data-source-id="${esc(src.id)}" data-source-name="${esc(src.name || src.id)}">删除</button>
        </div>
      </div>`;
    }).join('');
  }

  function openLocalSourceModal() {
    const modal = openModal({
      title: '新增本地目录',
      body: `<div class="field"><label for="src-local-name">名称（可选）</label><input id="src-local-name" type="text" placeholder="本地音乐"></div>
        <div class="field"><label for="src-local-path">目录路径</label><input id="src-local-path" type="text" placeholder="/mnt/sda1/music"></div>
        <div class="hint">路径必须是服务端所在设备上的绝对目录。添加后不会自动扫描，需要手动触发。</div>`,
      footer: `<button class="btn" type="button" data-modal-close>取消</button><button class="btn btn-primary" type="button" id="src-local-submit">添加</button>`,
    });
    const submit = async () => {
      const name = modal.querySelector('#src-local-name').value.trim();
      const path = modal.querySelector('#src-local-path').value.trim();
      if (!path) { toast('请输入目录路径', 'error'); return; }
      const btn = modal.querySelector('#src-local-submit');
      btn.disabled = true;
      try {
        const src = await api('/sources/local', { method: 'POST', body: { name, path } });
        closeModal();
        toast(`已添加来源：${src.name}`, 'success');
        await refreshSources();
        await refreshInfo();
      } catch (err) {
        if (err.status !== 401) toast(err.message, 'error');
        btn.disabled = false;
      }
    };
    modal.querySelector('#src-local-submit').addEventListener('click', submit);
    modal.querySelectorAll('input').forEach((inp) => inp.addEventListener('keydown', (ev) => {
      if (ev.key === 'Enter') { ev.preventDefault(); submit(); }
    }));
    const first = modal.querySelector('input');
    if (first) first.focus();
  }

  function openWebDAVModal() {
    const modal = openModal({
      title: '新增 WebDAV 来源',
      body: `<div class="field"><label for="src-dav-name">名称（可选）</label><input id="src-dav-name" type="text" placeholder="坚果云"></div>
        <div class="field"><label for="src-dav-url">WebDAV URL</label><input id="src-dav-url" type="url" placeholder="https://dav.jianguoyun.com/dav/"></div>
        <div class="field"><label for="src-dav-user">用户名</label><input id="src-dav-user" type="text" placeholder="user@example.com" autocomplete="off"></div>
        <div class="field"><label for="src-dav-password">密码 / 应用密码</label><input id="src-dav-password" type="password" placeholder="应用密码" autocomplete="new-password"></div>
        <div class="field"><label for="src-dav-root">根路径（可选）</label><input id="src-dav-root" type="text" placeholder="/music"></div>
        <div class="hint">服务端会先验证连接，密码使用服务端密钥加密保存，不会回显。</div>`,
      footer: `<button class="btn" type="button" data-modal-close>取消</button><button class="btn btn-primary" type="button" id="src-dav-submit">验证并添加</button>`,
    });
    const submit = async () => {
      const name = modal.querySelector('#src-dav-name').value.trim();
      const url = modal.querySelector('#src-dav-url').value.trim();
      const username = modal.querySelector('#src-dav-user').value.trim();
      const password = modal.querySelector('#src-dav-password').value;
      const rootPath = modal.querySelector('#src-dav-root').value.trim();
      if (!url) { toast('请输入 WebDAV URL', 'error'); return; }
      if (!password) { toast('请输入密码', 'error'); return; }
      const btn = modal.querySelector('#src-dav-submit');
      btn.disabled = true;
      btn.textContent = '正在验证…';
      try {
        const body = { name, url, username, root_path: rootPath };
        body['password'] = password;
        const src = await api('/sources/webdav', { method: 'POST', body });
        closeModal();
        toast(`已添加 WebDAV 来源：${src.name}`, 'success');
        await refreshSources();
        await refreshInfo();
      } catch (err) {
        if (err.status !== 401) toast(err.message, 'error');
        btn.disabled = false;
        btn.textContent = '验证并添加';
      }
    };
    modal.querySelector('#src-dav-submit').addEventListener('click', submit);
    const first = modal.querySelector('input');
    if (first) first.focus();
  }

  function openDeleteSourceConfirm(source) {
    openConfirmDialog(
      '删除来源',
      `确定删除来源「${source.name || source.id}」吗？该来源下的曲目、凭据和歌单关联都会一并删除，且无法恢复。`,
      '删除来源',
      async () => {
        await api(`/sources/${encodeURIComponent(source.id)}`, { method: 'DELETE' });
        closeModal();
        toast('来源已删除', 'success');
        await refreshSources();
        await refreshInfo();
      }
    );
  }

  async function scanSource(sourceId) {
    try {
      await api(`/sources/${encodeURIComponent(sourceId)}/scan`, { method: 'POST', body: {} });
      toast('已开始扫描来源', 'success');
      await pollJobs();
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    }
  }

  async function scanAll() {
    const btn = $('#scan-all-btn');
    if (btn) btn.disabled = true;
    try {
      await api('/scan', { method: 'POST', body: {} });
      toast('已开始扫描全部来源', 'success');
      await pollJobs();
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    } finally {
      if (btn) btn.disabled = false;
    }
  }

  /* ---------------- Quark modal ---------------- */

  function cleanupQuarkTimers() {
    const qm = state.qm;
    if (!qm) return;
    if (qm.pollTimer) { clearInterval(qm.pollTimer); qm.pollTimer = null; }
    if (qm.countdownTimer) { clearInterval(qm.countdownTimer); qm.countdownTimer = null; }
  }

  function openQuarkModal(existing) {
    if ($('#modal-root').innerHTML) closeModal();
    cleanupQuarkTimers();
    state.qm = {
      existingId: existing ? existing.id : '',
      existingName: existing ? (existing.name || existing.id) : '',
      channel: 'qr',
      mode: 'login',
      qr: null,
      pollTimer: null,
      countdownTimer: null,
      error: '',
      status: '',
      folder: { sourceId: '', name: existing ? (existing.name || '夸克网盘') : '夸克网盘', accountName: '', stack: [{ fid: '0', name: '根目录' }], folders: [], loading: false, error: '', saving: false },
    };
    openModal({
      title: existing ? `重新登录：${existing.name || existing.id}` : '登录夸克网盘',
      size: 'modal-lg',
      body: '<div id="quark-body"></div>',
      onClose: cleanupQuarkTimers,
    });
    renderQuarkModal();
    startQuarkQR();
  }

  function renderQRSVG(content) {
    if (typeof qrcode !== 'function') return '<span>二维码组件未加载</span>';
    try {
      const qr = qrcode(0, 'M');
      qr.addData(content);
      qr.make();
      const count = qr.getModuleCount();
      const margin = 3;
      const size = count + margin * 2;
      let path = '';
      for (let row = 0; row < count; row++) {
        for (let col = 0; col < count; col++) {
          if (qr.isDark(row, col)) path += `M${col + margin},${row + margin}h1v1h-1z`;
        }
      }
      return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${size} ${size}" shape-rendering="crispEdges"><rect width="${size}" height="${size}" fill="#fff"/><path d="${path}" fill="#0E0E10"/></svg>`;
    } catch (err) {
      return '<span>二维码生成失败</span>';
    }
  }

  function renderQuarkModal() {
    const container = $('#quark-body');
    const qm = state.qm;
    if (!container || !qm) return;
    if (qm.mode === 'folders') {
      container.innerHTML = renderQuarkFolders(qm);
    } else {
      container.innerHTML = renderQuarkLogin(qm);
    }
    bindQuarkModal();
  }

  function renderQuarkLogin(qm) {
    const tabs = `<div class="segmented">
      <button type="button" class="${qm.channel === 'qr' ? 'active' : ''}" data-quark-channel="qr">扫码登录</button>
      <button type="button" class="${qm.channel === 'cookie' ? 'active' : ''}" data-quark-channel="cookie">Cookie 登录</button>
    </div>`;
    let body = '';
    if (qm.channel === 'qr') {
      if (qm.qr) {
        body = `<div class="qr-layout">
          <div class="qr-box" id="quark-qr-box">${renderQRSVG(qm.qr.qrContent)}</div>
          <div class="qr-side">
            <div class="qr-status" id="quark-qr-status">${esc(qm.qr.status || '请使用手机夸克 App 扫码登录')}</div>
            <div class="qr-countdown">二维码有效时间：<span id="quark-qr-remaining">${Number(qm.qr.remaining) || 0}s</span></div>
            <div class="hint">扫码并在手机上确认后，会自动进入目录选择。</div>
            <div class="form-actions"><button class="btn btn-sm" type="button" id="quark-qr-restart">重新生成二维码</button></div>
          </div>
        </div>`;
      } else {
        const statusText = qm.error || qm.status || '正在向夸克申请登录二维码…';
        body = `<div class="qr-layout">
          <div class="qr-box" id="quark-qr-box">${qm.error ? '二维码已失效' : '二维码生成中…'}</div>
          <div class="qr-side">
            <div class="qr-status">${esc(statusText)}</div>
            ${qm.error ? '<div class="form-actions"><button class="btn btn-sm" type="button" id="quark-qr-restart">重新生成二维码</button></div>' : ''}
          </div>
        </div>`;
      }
    } else {
      body = `<div class="field"><label for="quark-cookie">夸克 Cookie</label><textarea id="quark-cookie" placeholder="粘贴夸克 Cookie，例如：__pus=...; __puus=..." spellcheck="false">${esc(qm.cookie || '')}</textarea></div>
        <div class="hint">支持带 Cookie: 前缀；Cookie 只加密保存在服务端，不会回传浏览器。</div>
        <div class="form-actions">
          <button class="btn btn-primary btn-sm" type="button" id="quark-cookie-submit">${qm.existingId ? '验证并更新凭据' : '验证并继续'}</button>
          ${qm.existingId ? '' : '<span class="hint">验证成功后可选择夸克网盘目录。</span>'}
        </div>`;
    }
    const errorBox = qm.channel === 'qr' ? '' : (qm.error ? `<div class="login-error">${esc(qm.error)}</div>` : '');
    return `<div class="form">${tabs}${body}${errorBox}</div>`;
  }

  function renderQuarkFolders(qm) {
    const f = qm.folder;
    const crumb = f.stack.map((node, idx) => {
      const current = idx === f.stack.length - 1;
      return `${idx > 0 ? '<span class="sep">/</span>' : ''}<button type="button" class="${current ? 'current' : ''}" data-folder-crumb="${idx}">${esc(node.name)}</button>`;
    }).join('');
    const foldersHTML = f.loading
      ? '<div class="folder-empty">正在读取目录…</div>'
      : f.error
        ? `<div class="folder-empty">${esc(f.error)}</div>`
        : f.folders.length
          ? f.folders.map((folder) => `<button type="button" class="folder-item" data-folder-fid="${esc(folder.fid)}" data-folder-name="${esc(folder.name)}">${ICON.folder}<span>${esc(folder.name)}</span></button>`).join('')
          : '<div class="folder-empty">该目录下没有子文件夹</div>';
    const displayPath = f.stack.length > 1 ? `/${f.stack.slice(1).map((n) => n.name).join('/')}` : '/';
    return `<div class="form">
      <div class="hint">${qm.existingId ? '选择夸克网盘中的音乐根目录，将更新该来源的目录与凭据。' : `登录成功${f.accountName ? `（${esc(f.accountName)}）` : ''}，请选择夸克网盘中的音乐根目录。`}</div>
      <div class="folder-breadcrumb">${crumb}</div>
      <div class="folder-list">${foldersHTML}</div>
      <div class="field"><label for="quark-source-name">来源名称</label><input id="quark-source-name" type="text" value="${esc(f.name)}" placeholder="夸克网盘"></div>
      <div class="hint">当前选择目录：<span class="mono">${esc(displayPath)}</span></div>
      <div class="form-actions">
        <button type="button" class="btn btn-sm" id="quark-folder-refresh" ${f.loading ? 'disabled' : ''}>刷新目录</button>
        <button type="button" class="btn btn-primary btn-sm" id="quark-folder-confirm" ${f.loading || f.saving || f.error ? 'disabled' : ''}>${f.saving ? '保存中…' : '使用当前目录'}</button>
        <button type="button" class="btn btn-ghost btn-sm" data-modal-close>取消</button>
      </div>
    </div>`;
  }

  function bindQuarkModal() {
    const container = $('#quark-body');
    const qm = state.qm;
    if (!container || !qm) return;
    $$('[data-quark-channel]', container).forEach((btn) => {
      btn.addEventListener('click', () => switchQuarkChannel(btn.dataset.quarkChannel));
    });
    const restart = $('#quark-qr-restart', container);
    if (restart) restart.addEventListener('click', () => startQuarkQR());
    const cookieInput = $('#quark-cookie', container);
    if (cookieInput) cookieInput.addEventListener('input', () => { qm.cookie = cookieInput.value; });
    const cookieSubmit = $('#quark-cookie-submit', container);
    if (cookieSubmit) cookieSubmit.addEventListener('click', () => submitQuarkCookie());
    if (qm.mode === 'folders') {
      $$('[data-folder-crumb]', container).forEach((btn) => {
        btn.addEventListener('click', () => {
          const idx = Number(btn.dataset.folderCrumb);
          if (!Number.isInteger(idx) || idx < 0 || idx >= qm.folder.stack.length) return;
          qm.folder.stack = qm.folder.stack.slice(0, idx + 1);
          loadQuarkFolders();
        });
      });
      $$('[data-folder-fid]', container).forEach((btn) => {
        btn.addEventListener('click', () => {
          qm.folder.stack.push({ fid: btn.dataset.folderFid, name: btn.dataset.folderName || btn.dataset.folderFid });
          loadQuarkFolders();
        });
      });
      const refreshBtn = $('#quark-folder-refresh', container);
      if (refreshBtn) refreshBtn.addEventListener('click', () => loadQuarkFolders());
      const confirmBtn = $('#quark-folder-confirm', container);
      if (confirmBtn) confirmBtn.addEventListener('click', () => saveQuarkFolder());
    }
  }

  function switchQuarkChannel(channel) {
    const qm = state.qm;
    if (!qm) return;
    cleanupQuarkTimers();
    qm.channel = channel;
    qm.qr = null;
    qm.error = '';
    qm.status = '';
    renderQuarkModal();
    if (channel === 'qr') startQuarkQR();
  }

  async function startQuarkQR() {
    const qm = state.qm;
    if (!qm) return;
    cleanupQuarkTimers();
    qm.error = '';
    qm.qr = null;
    renderQuarkModal();
    try {
      const payload = qm.existingId ? { source_id: qm.existingId } : {};
      const data = await api('/sources/quark/qr/start', { method: 'POST', body: payload });
      if (state.qm !== qm || qm.mode !== 'login' || qm.channel !== 'qr') return;
      qm.qr = {
        sessionId: data.session_id,
        qrContent: data.qr_content,
        remaining: Math.max(0, Number(data.expires_in_seconds) || 180),
        status: '等待手机扫码…',
      };
      renderQuarkModal();
      qm.countdownTimer = setInterval(() => {
        if (state.qm !== qm || !qm.qr) { clearInterval(qm.countdownTimer); qm.countdownTimer = null; return; }
        if (qm.qr.remaining > 0) qm.qr.remaining -= 1;
        const remainEl = document.getElementById('quark-qr-remaining');
        if (remainEl) remainEl.textContent = `${qm.qr.remaining}s`;
      }, 1000);
      qm.pollTimer = setInterval(() => pollQuarkQR(qm), 2000);
    } catch (err) {
      if (state.qm === qm) {
        qm.error = err.message;
        qm.qr = null;
        renderQuarkModal();
      }
    }
  }

  async function pollQuarkQR(qm) {
    if (state.qm !== qm || !qm.qr || qm.polling) return;
    qm.polling = true;
    try {
      const data = await api(`/sources/quark/qr/${encodeURIComponent(qm.qr.sessionId)}`);
      if (state.qm !== qm || !qm.qr || qm.mode !== 'login') return;
      const statusEl = document.getElementById('quark-qr-status');
      if (statusEl && data.message) statusEl.textContent = data.message;
      if (data.phase === 'scanned') {
        cleanupQuarkTimers();
        const sourceId = data.source_id || qm.existingId;
        if (!sourceId) {
          qm.error = '服务端未返回夸克来源标识';
          renderQuarkModal();
          return;
        }
        toast('夸克扫码确认成功', 'success');
        enterQuarkFolders(sourceId, qm.existingName || '夸克网盘', '', qm.existingName || '夸克网盘');
      } else if (data.phase === 'expired' || data.phase === 'failed') {
        cleanupQuarkTimers();
        qm.error = data.message || (data.phase === 'expired' ? '二维码已过期，请重新生成' : '扫码失败，请重试');
        qm.qr = null;
        renderQuarkModal();
      }
    } catch (err) {
      if (err.status === 401) return;
      if (state.qm === qm) {
        cleanupQuarkTimers();
        qm.error = err.code === 'session_not_found' ? '登录会话已过期，请重新生成二维码' : err.message;
        qm.qr = null;
        renderQuarkModal();
      }
    } finally {
      qm.polling = false;
    }
  }

  async function submitQuarkCookie() {
    const qm = state.qm;
    if (!qm) return;
    const input = document.getElementById('quark-cookie');
    const cookie = (input ? input.value : '').trim();
    if (!cookie) { toast('请输入夸克 Cookie', 'error'); return; }
    qm.cookie = cookie;
    const btn = document.getElementById('quark-cookie-submit');
    if (btn) { btn.disabled = true; btn.textContent = '正在验证…'; }
    qm.error = '';
    try {
      const payload = { cookie };
      if (qm.existingId) payload.source_id = qm.existingId;
      const data = await api('/sources/quark/cookie', { method: 'POST', body: payload });
      if (state.qm !== qm) return;
      if (qm.existingId) {
        closeModal();
        toast(`夸克凭据已更新${data.account_name ? `：${data.account_name}` : ''}`, 'success');
        await refreshSources();
        await refreshInfo();
      } else {
        toast(`Cookie 验证成功${data.account_name ? `：${data.account_name}` : ''}`, 'success');
        enterQuarkFolders(data.source_id, '夸克网盘', data.account_name || '夸克用户', '夸克网盘');
      }
    } catch (err) {
      if (err.status !== 401 && state.qm === qm) {
        qm.error = err.message;
        renderQuarkModal();
      }
    }
  }

  function enterQuarkFolders(sourceId, defaultName, accountName, existingName) {
    const qm = state.qm;
    if (!qm) return;
    cleanupQuarkTimers();
    qm.mode = 'folders';
    qm.error = '';
    qm.folder = {
      sourceId,
      name: existingName && qm.existingId ? existingName : (defaultName || '夸克网盘'),
      accountName: accountName || '',
      stack: [{ fid: '0', name: '根目录' }],
      folders: [],
      loading: true,
      error: '',
      saving: false,
    };
    renderQuarkModal();
    loadQuarkFolders();
  }

  async function loadQuarkFolders() {
    const qm = state.qm;
    if (!qm || qm.mode !== 'folders') return;
    const folderState = qm.folder;
    const current = folderState.stack[folderState.stack.length - 1];
    folderState.loading = true;
    folderState.error = '';
    renderQuarkModal();
    try {
      const data = await api(`/sources/${encodeURIComponent(folderState.sourceId)}/quark/folders?parent_fid=${encodeURIComponent(current.fid)}`);
      if (state.qm !== qm || qm.folder !== folderState) return;
      folderState.folders = data.folders || [];
      folderState.loading = false;
      renderQuarkModal();
    } catch (err) {
      if (err.status === 401 || state.qm !== qm) return;
      folderState.loading = false;
      folderState.folders = [];
      folderState.error = err.code === 'session_not_found' ? '登录会话已过期，请重新登录' : err.message;
      renderQuarkModal();
    }
  }

  async function saveQuarkFolder() {
    const qm = state.qm;
    if (!qm || qm.mode !== 'folders') return;
    const f = qm.folder;
    if (f.saving) return;
    const nameInput = document.getElementById('quark-source-name');
    const name = (nameInput ? nameInput.value : f.name).trim();
    const current = f.stack[f.stack.length - 1];
    const folderPath = f.stack.length > 1 ? `/${f.stack.slice(1).map((n) => n.name).join('/')}` : '/';
    const body = { folder_fid: current.fid, folder_path: folderPath };
    if (name) body.name = name;
    f.saving = true;
    renderQuarkModal();
    try {
      const src = await api(`/sources/${encodeURIComponent(f.sourceId)}/quark/folders`, { method: 'PUT', body });
      closeModal();
      toast(`已保存夸克来源：${src.name}`, 'success');
      await refreshSources();
      await refreshInfo();
    } catch (err) {
      if (err.status === 401) return;
      f.saving = false;
      f.error = err.message;
      renderQuarkModal();
    }
  }

  /* ---------------- Modal helpers ---------------- */

  function openModal({ title, body = '', size = '', footer = '', onClose = null }) {
    if ($('#modal-root').innerHTML) closeModal();
    state.modal = { onClose };
    const root = $('#modal-root');
    root.innerHTML = `<div class="modal-overlay">
      <div class="modal ${size}" role="dialog" aria-modal="true">
        <div class="modal-head">
          <h2>${esc(title)}</h2>
          <button class="icon-btn" type="button" data-modal-close aria-label="关闭">${ICON.close}</button>
        </div>
        <div class="modal-body">${body}</div>
        ${footer ? `<div class="modal-foot">${footer}</div>` : ''}
      </div>
    </div>`;
    return root.querySelector('.modal');
  }

  function closeModal() {
    const root = $('#modal-root');
    if (!root.innerHTML) { state.modal = null; state.qm = null; return; }
    const current = state.modal;
    state.modal = null;
    root.innerHTML = '';
    if (current && typeof current.onClose === 'function') {
      try { current.onClose(); } catch (err) { /* ignore */ }
    }
    state.qm = null;
  }

  function openConfirmDialog(title, message, confirmText, onConfirm) {
    const modal = openModal({
      title,
      body: `<p class="hint" style="font-size:13px;line-height:1.7;color:var(--text-secondary)">${esc(message)}</p>`,
      footer: `<button class="btn" type="button" data-modal-close>取消</button><button class="btn btn-danger" type="button" id="confirm-ok">${esc(confirmText || '确认')}</button>`,
    });
    const okBtn = modal.querySelector('#confirm-ok');
    okBtn.addEventListener('click', async () => {
      okBtn.disabled = true;
      try {
        await onConfirm();
      } catch (err) {
        if (err.status !== 401) toast(err.message, 'error');
        okBtn.disabled = false;
      }
    });
  }

  /* ---------------- Tracks ---------------- */

  function formatTrackMeta(track) {
    const parts = [];
    if (track.file_format) parts.push(String(track.file_format).toUpperCase());
    if (track.bitrate) parts.push(`${track.bitrate}kbps`);
    const src = state.sources.find((s) => s.id === track.source_id);
    if (src) parts.push(src.name || src.id);
    return parts.join(' · ');
  }

  function renderTrackRows(tracks, listName, options = {}) {
    cacheTracks(tracks);
    if (!tracks || !tracks.length) {
      return `<div class="empty-state">${ICON.music}<div>${esc(options.empty || '还没有曲目')}</div></div>`;
    }
    const currentId = state.currentTrack && state.currentTrack.id;
    const removable = options.removable === true;
    return tracks.map((track, index) => {
      const active = !!currentId && track.id === currentId;
      const playing = active && !audio.paused;
      const coverVersion = track.cover_art_path || track.cover_art_url || '';
      const hasCover = !!(track.cover_art_path || track.cover_art_url);
      return `<div class="track-row${active ? ' is-current' : ''}" data-track-id="${esc(track.id)}" data-index="${index}" data-list="${listName}">
        <button class="track-play" type="button" data-action="play-track" title="播放" aria-label="播放">${playing ? ICON.pause : ICON.play}</button>
        <div class="track-main">
          <div class="track-cover">${hasCover ? `<img data-cover="1" src="${esc(coverUrl(track.id, coverVersion))}" alt="" loading="lazy">` : ICON.music}</div>
          <div class="track-text">
            <div class="track-title">${esc(track.title || '未知标题')}</div>
            <div class="track-sub">${esc(track.artist || '未知艺术家')} · ${esc(track.album || '未知专辑')}</div>
          </div>
        </div>
        <div class="track-tags">${esc(formatTrackMeta(track))}</div>
        <div class="track-duration">${track.duration_ms ? fmtDuration(track.duration_ms) : '--:--'}</div>
        <div class="track-actions">
          <button class="icon-btn${track.is_favorite ? ' fav-on' : ''}" type="button" data-action="toggle-favorite" title="${track.is_favorite ? '取消收藏' : '收藏'}">${track.is_favorite ? ICON.heartFilled : ICON.heart}</button>
          ${removable ? '' : `<button class="icon-btn track-secondary" type="button" data-action="add-to-playlist" title="加入歌单">${ICON.plus}</button>`}
          ${removable ? '' : `<button class="icon-btn track-secondary" type="button" data-action="multi-enrich-track" title="多源匹配歌曲信息（免 AI）">${ICON.match}</button>`}
          ${removable ? '' : `<button class="icon-btn track-secondary" type="button" data-action="edit-track-meta" title="编辑歌曲信息">${ICON.edit}</button>`}
          ${removable ? '' : `<button class="icon-btn track-secondary" type="button" data-action="enrich-track" title="AI 补全">${ICON.spark}</button>`}
          <button class="icon-btn track-secondary" type="button" data-action="open-lyrics" title="歌词">${ICON.lyrics}</button>
          ${removable ? `<button class="icon-btn track-secondary" type="button" data-action="remove-playlist-track" data-position="${index}" title="移出歌单">${ICON.trash}</button>` : ''}
          <button class="icon-btn track-more-btn" type="button" data-action="track-more" title="更多操作" aria-label="更多操作">${ICON.more}</button>
        </div>
      </div>`;
    }).join('');
  }

  function renderPager(el, total, offset, limit, onChange, unit = '首') {
    if (!el) return;
    if (!total || total <= limit) {
      el.innerHTML = total ? `<span>共 ${total} ${unit} · 第 1 页</span>` : '';
      return;
    }
    const page = Math.floor(offset / limit) + 1;
    const pages = Math.max(1, Math.ceil(total / limit));
    el.innerHTML = `<button class="btn btn-sm" type="button" data-pager="prev" ${offset <= 0 ? 'disabled' : ''}>上一页</button>
      <span>第 ${page} / ${pages} 页 · 共 ${total} ${unit}</span>
      <button class="btn btn-sm" type="button" data-pager="next" ${offset + limit >= total ? 'disabled' : ''}>下一页</button>`;
    $$('[data-pager]', el).forEach((btn) => btn.addEventListener('click', () => {
      if (btn.disabled) return;
      const next = btn.dataset.pager === 'prev' ? Math.max(0, offset - limit) : offset + limit;
      onChange(next);
    }));
  }

  async function loadTracks() {
    const listEl = $('#tracks-list');
    const q = state.trackQuery;
    const params = new URLSearchParams();
    if (q.q) params.set('q', q.q);
    if (q.favorite) params.set('favorite', 'true');
    if (q.source_id) params.set('source_id', q.source_id);
    params.set('sort', q.sort);
    params.set('order', q.order);
    params.set('limit', String(q.limit));
    params.set('offset', String(q.offset));
    try {
      if (listEl) listEl.innerHTML = `<div class="empty-state">正在读取曲库…</div>`;
      const data = await api(`/tracks?${params.toString()}`);
      state.tracks = data;
      renderTracks();
    } catch (err) {
      if (err.status !== 401 && listEl) listEl.innerHTML = `<div class="empty-state">${esc(err.message)}</div>`;
    }
  }

  function renderTracks() {
    const data = state.tracks;
    if (!data) return;
    const summary = $('#tracks-summary');
    const notes = [];
    if (state.trackQuery.q) notes.push(`搜索“${state.trackQuery.q}”`);
    if (state.trackQuery.favorite) notes.push('仅收藏');
    if (state.trackQuery.source_id) notes.push(`来源：${sourceName(state.trackQuery.source_id)}`);
    if (summary) summary.textContent = `共 ${data.total} 首曲目${notes.length ? ' · ' + notes.join(' · ') : ''}`;
    const listEl = $('#tracks-list');
    if (listEl) {
      if (!data.items || !data.items.length) {
        listEl.innerHTML = `<div class="empty-state">${ICON.search}<div>没有找到匹配的曲目</div><div class="hint">尝试更换搜索词或筛选条件</div></div>`;
      } else {
        listEl.innerHTML = renderTrackRows(data.items, 'tracks');
      }
    }
    renderPager($('#tracks-pager'), data.total, data.offset, data.limit, (offset) => {
      state.trackQuery.offset = offset;
      loadTracks();
    });
  }

  function getListByName(name) {
    if (name === 'tracks') return state.tracks ? (state.tracks.items || []) : [];
    if (name === 'album') return state.albumDetail ? (state.albumDetail.tracks || []) : [];
    if (name === 'artist') return state.artistDetail ? (state.artistDetail.tracks || []) : [];
    if (name === 'playlist') return state.playlistDetail ? (state.playlistDetail.tracks || []) : [];
    return [];
  }

  function handlePlayRow(row) {
    if (!row) return;
    const listName = row.dataset.list || 'tracks';
    const index = Number(row.dataset.index);
    const list = getListByName(listName);
    const track = list[index] || trackById(row.dataset.trackId);
    if (!track) return;
    if (state.currentTrack && state.currentTrack.id === track.id) {
      togglePlay();
      return;
    }
    if (list.length && index >= 0 && index < list.length) playQueue(list, index);
    else playQueue([track], 0);
  }

  async function toggleFavorite(track) {
    if (!track) return;
    const next = !track.is_favorite;
    try {
      const data = next
        ? await api(`/favorites/${encodeURIComponent(track.id)}`, { method: 'POST', body: {} })
        : await api(`/favorites/${encodeURIComponent(track.id)}`, { method: 'DELETE' });
      const fav = !!(data && data.is_favorite);
      for (const cached of trackCache.values()) {
        if (cached.id === track.id) cached.is_favorite = fav;
      }
      if (state.currentTrack && state.currentTrack.id === track.id) state.currentTrack.is_favorite = fav;
      if (state.trackQuery.favorite && !fav && state.tab === 'tracks') {
        await loadTracks();
        return;
      }
      $$('.track-row').forEach((row) => {
        if (row.dataset.trackId !== track.id) return;
        const btn = row.querySelector('[data-action="toggle-favorite"]');
        if (!btn) return;
        btn.classList.toggle('fav-on', fav);
        btn.innerHTML = fav ? ICON.heartFilled : ICON.heart;
        btn.title = fav ? '取消收藏' : '收藏';
      });
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    }
  }

  async function openAddToPlaylist(track) {
    if (!track) return;
    let playlists = [];
    try {
      const data = await api('/playlists');
      playlists = data.items || [];
      state.playlists = playlists;
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
      return;
    }
    if (!playlists.length) {
      toast('还没有歌单，请先在「歌单」中新建', 'info');
      return;
    }
    const options = playlists.map((p) => `<option value="${esc(p.id)}">${esc(p.name)}（${p.track_count} 首）</option>`).join('');
    const modal = openModal({
      title: '加入歌单',
      body: `<div class="hint">曲目：${esc(track.title || '未知标题')} — ${esc(track.artist || '未知艺术家')}</div>
        <div class="field"><label for="add-pl-select">选择歌单</label><select id="add-pl-select">${options}</select></div>
        <div class="hint">曲目将追加到所选歌单末尾。</div>`,
      footer: `<button class="btn" type="button" data-modal-close>取消</button><button class="btn btn-primary" type="button" id="add-pl-submit">加入</button>`,
    });
    modal.querySelector('#add-pl-submit').addEventListener('click', async () => {
      const id = modal.querySelector('#add-pl-select').value;
      const btn = modal.querySelector('#add-pl-submit');
      btn.disabled = true;
      try {
        const data = await api(`/playlists/${encodeURIComponent(id)}/tracks`, { method: 'POST', body: { track_ids: [track.id] } });
        closeModal();
        toast(`已加入歌单，当前共 ${data.track_count} 首`, 'success');
        state.playlists = null;
        if (state.tab === 'playlists' && !state.playlistDetail) await loadPlaylists();
      } catch (err) {
        if (err.status !== 401) toast(err.message, 'error');
        btn.disabled = false;
      }
    });
  }

  function applyTrackUpdate(updated) {
    if (!updated || !updated.id) return;
    const merge = (list) => {
      if (!Array.isArray(list)) return;
      const idx = list.findIndex((t) => t && t.id === updated.id);
      if (idx >= 0) list[idx] = { ...list[idx], ...updated };
    };
    merge(state.tracks && state.tracks.items);
    merge(state.albumDetail && state.albumDetail.tracks);
    merge(state.artistDetail && state.artistDetail.tracks);
    merge(state.playlistDetail && state.playlistDetail.tracks);
    if (Array.isArray(state.queue)) {
      for (let i = 0; i < state.queue.length; i += 1) {
        const item = state.queue[i];
        if (item && item.id === updated.id) state.queue[i] = { ...item, ...updated };
      }
    }
    trackCache.set(updated.id, updated);
    if (state.currentTrack && state.currentTrack.id === updated.id) {
      state.currentTrack = { ...state.currentTrack, ...updated };
      trackCache.set(updated.id, state.currentTrack);
      updatePlayerUI();
      markActiveTrack();
    }
  }

  function enrichSourceLabel(sources) {
    if (!Array.isArray(sources) || !sources.length) return '';
    return sources.map((s) => PROVIDER_LABELS[s] || s).join(' / ');
  }

  function toastEnrichOutcome(result) {
    const fields = result.fields || {};
    const labels = [];
    if (fields.title) labels.push(`歌名「${fields.title}」`);
    if (fields.artist) labels.push(`歌手「${fields.artist}」`);
    if (fields.album) labels.push(`专辑「${fields.album}」`);
    if (fields.lyrics) labels.push('歌词');
    if (fields.cover_art_path || fields.cover_art_url) labels.push('封面');
    const sourceLabel = enrichSourceLabel(result.sources);
    if (result.changed) {
      const detail = labels.length ? labels.join('、') : '歌曲信息';
      toast(`已补全 ${detail}${sourceLabel ? `（来源：${sourceLabel}）` : ''}`, 'success');
      return true;
    }
    if (result.offline) {
      toast('网络不可达，暂时无法匹配歌曲信息，已保留现有内容', 'info');
    } else {
      toast(result.message || '未找到可补全的字段', 'info');
    }
    return false;
  }

  async function enrichTrackMulti(btn, track, overrides) {
    if (!track) return null;
    if (btn) btn.disabled = true;
    toast(`正在多源匹配：${track.title || '曲目'}…`, 'info');
    try {
      const data = await api(`/tracks/${encodeURIComponent(track.id)}/enrich`, { method: 'POST', body: overrides || {} });
      if (data.track) applyTrackUpdate(data.track);
      if (toastEnrichOutcome(data.result || {})) await reloadCurrentData();
      return data;
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
      return null;
    } finally {
      if (btn) btn.disabled = false;
    }
  }

  function openEditTrackModal(track) {
    if (!track) return;
    const modal = openModal({
      title: '编辑歌曲信息',
      body: `<div class="field"><label for="edit-track-title">歌名</label><input id="edit-track-title" type="text" value="${esc(track.title || '')}" autocomplete="off"></div>
        <div class="field"><label for="edit-track-artist">歌手</label><input id="edit-track-artist" type="text" value="${esc(track.artist || '')}" autocomplete="off"></div>
        <div class="field"><label for="edit-track-album">专辑</label><input id="edit-track-album" type="text" value="${esc(track.album || '')}" autocomplete="off"></div>
        <div class="field"><label for="edit-track-cover">封面 URL</label><input id="edit-track-cover" type="url" value="${esc(track.cover_art_url || '')}" placeholder="https://..." autocomplete="off"></div>
        <div class="hint">直接覆盖保存；可先用文件名整理歌名/歌手，再点「用当前填的歌名/歌手多源匹配」自动补全其余字段。</div>`,
      footer: `<button class="btn" type="button" data-modal-close>取消</button><button class="btn" type="button" id="edit-track-match">用当前填的歌名/歌手多源匹配</button><button class="btn btn-primary" type="button" id="edit-track-save">保存</button>`,
    });
    const readValues = () => ({
      title: modal.querySelector('#edit-track-title').value.trim(),
      artist: modal.querySelector('#edit-track-artist').value.trim(),
      album: modal.querySelector('#edit-track-album').value.trim(),
      cover_art_url: modal.querySelector('#edit-track-cover').value.trim(),
    });
    const saveBtn = modal.querySelector('#edit-track-save');
    const matchBtn = modal.querySelector('#edit-track-match');
    const setBusy = (busy) => {
      saveBtn.disabled = busy;
      matchBtn.disabled = busy;
      modal.querySelectorAll('input').forEach((input) => { input.disabled = busy; });
    };
    const patchValues = (values, id) => api(`/tracks/${encodeURIComponent(id)}`, { method: 'PATCH', body: values });

    const save = async () => {
      const values = readValues();
      if (!values.title) { toast('歌名不能为空', 'error'); return; }
      setBusy(true);
      try {
        const updated = await patchValues(values, track.id);
        applyTrackUpdate(updated);
        closeModal();
        toast('歌曲信息已保存', 'success');
        await reloadCurrentData();
      } catch (err) {
        if (err.status !== 401) toast(err.message, 'error');
        setBusy(false);
      }
    };
    const match = async () => {
      const values = readValues();
      if (!values.title) { toast('歌名不能为空', 'error'); return; }
      setBusy(true);
      matchBtn.textContent = '正在匹配…';
      try {
        const saved = await patchValues(values, track.id);
        applyTrackUpdate(saved);
        const data = await api(`/tracks/${encodeURIComponent(track.id)}/enrich`, {
          method: 'POST',
          body: { title: values.title, artist: values.artist, album: values.album },
        });
        if (data.track) applyTrackUpdate(data.track);
        const result = data.result || {};
        if (result.changed) {
          toastEnrichOutcome(result);
        } else {
          toast('歌曲信息已保存；未找到额外可补全的字段', 'info');
        }
        closeModal();
        await reloadCurrentData();
      } catch (err) {
        if (err.status !== 401) toast(err.message, 'error');
        if (modal.isConnected) {
          matchBtn.textContent = '用当前填的歌名/歌手多源匹配';
          setBusy(false);
        }
      }
    };
    saveBtn.addEventListener('click', save);
    matchBtn.addEventListener('click', match);
    modal.querySelectorAll('input').forEach((input) => input.addEventListener('keydown', (ev) => {
      if (ev.key === 'Enter') { ev.preventDefault(); save(); }
    }));
    const first = modal.querySelector('input');
    if (first) { first.focus(); first.select(); }
  }

  async function startEnrichBatch(btn, sourceId) {
    if (btn) btn.disabled = true;
    try {
      const body = { limit: 0 };
      if (sourceId) body.source_id = sourceId;
      const data = await api('/enrich/batch', { method: 'POST', body });
      if (data && data.job && data.job.id) state.enrichBatchJobId = data.job.id;
      toast('已启动「匹配歌曲信息」任务', 'success');
      await pollJobs();
      renderEnrichBatch();
      const job = state.jobs.find((j) => j.id === state.enrichBatchJobId);
      if (job && !isJobActive(job)) await onJobsSettled();
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    } finally {
      if (btn) btn.disabled = false;
    }
  }

  async function enrichTrack(btn, track) {
    if (!track) return;
    if (btn) btn.disabled = true;
    toast(`正在识别：${track.title || '曲目'}…`, 'info');
    try {
      const data = await api(`/tracks/${encodeURIComponent(track.id)}/enrich/ai`, { method: 'POST', body: { apply: true } });
      const result = data.result || {};
      if (result.changed) {
        const fields = result.fields || {};
        if (fields.title) track.title = fields.title;
        if (fields.artist) track.artist = fields.artist;
        if (fields.album) track.album = fields.album;
        const sources = Array.isArray(result.sources) && result.sources.length ? `（${result.sources.join(' / ')}）` : '';
        toast(`已补全：${track.title}${sources}`, 'success');
        await reloadCurrentData();
      } else {
        toast((data.result && data.result.message) || 'AI 未识别出可写入的字段', 'info');
      }
    } catch (err) {
      if (err.status !== 401) {
        if (err.code === 'ai_not_configured') {
          toast('尚未配置 AI，可先用旁边的「匹配歌曲信息」免 AI 补全，或前往 AI 补全页配置 Key', 'info');
        } else {
          toast(err.message, 'error');
        }
      }
    } finally {
      if (btn) btn.disabled = false;
    }
  }

  async function reloadCurrentData() {
    if (state.tab === 'tracks') await loadTracks();
    else if (state.tab === 'albums') {
      if (state.albumDetail) await openAlbum(state.albumDetail.album, true);
      else await loadAlbums();
    } else if (state.tab === 'artists') {
      if (state.artistDetail) await openArtist(state.artistDetail.artist, true);
      else await loadArtists();
    } else if (state.tab === 'playlists') {
      if (state.playlistDetail) await openPlaylist(state.playlistDetail.id);
      else await loadPlaylists();
    }
    await refreshInfo();
  }

  /* ---------------- Albums & artists ---------------- */

  function coverBlock(coverTrackId, fallbackIcon, version = '') {
    return `<div class="cover-art">${fallbackIcon}${coverTrackId ? `<img data-cover="1" src="${esc(coverUrl(coverTrackId, version))}" alt="" loading="lazy">` : ''}</div>`;
  }

  async function loadAlbums() {
    const grid = $('#albums-grid');
    const params = new URLSearchParams({ limit: String(state.albums.limit), offset: String(state.albums.offset) });
    if (state.albums.q) params.set('q', state.albums.q);
    try {
      if (grid) grid.innerHTML = `<div class="empty-state">正在读取专辑…</div>`;
      const data = await api(`/albums?${params.toString()}`);
      state.albums.items = data.items || [];
      state.albums.total = data.total || 0;
      const summary = $('#albums-summary');
      if (summary) summary.textContent = `共 ${state.albums.total} 张专辑`;
      if (grid) {
        grid.innerHTML = state.albums.items.length
          ? state.albums.items.map((album, idx) => `<div class="album-card" data-action="open-album" data-album-index="${idx}">
              ${coverBlock(album.cover_track_id, ICON.music, album.cover_art_path)}
              <div class="album-name" title="${esc(album.name)}">${esc(album.name)}</div>
              <div class="album-sub">${esc(album.artist || '未知艺术家')}</div>
              <div class="album-meta">${album.year ? `${album.year} · ` : ''}${album.track_count} 首</div>
            </div>`).join('')
          : `<div class="empty-state">${ICON.music}<div>还没有专辑</div><div class="hint">扫描音乐来源后会自动归类</div></div>`;
      }
      renderPager($('#albums-pager'), state.albums.total, state.albums.offset, state.albums.limit, (offset) => {
        state.albums.offset = offset;
        loadAlbums();
      }, '张');
    } catch (err) {
      if (err.status !== 401 && grid) grid.innerHTML = `<div class="empty-state">${esc(err.message)}</div>`;
    }
  }

  async function openAlbum(album, silent = false) {
    try {
      const params = new URLSearchParams({ album: album.name, artist: album.artist || '', limit: '500', sort: 'album', order: 'asc' });
      const data = await api(`/albums/tracks?${params.toString()}`);
      const tracks = data.items || [];
      cacheTracks(tracks);
      state.albumDetail = { album, tracks };
      const browser = $('#albums-browser');
      const detail = $('#albums-detail');
      if (browser) browser.classList.add('hidden');
      if (detail) {
        detail.classList.remove('hidden');
        detail.innerHTML = `<div class="detail-head">
          <button class="btn btn-sm" type="button" data-action="close-detail" data-target="albums">返回专辑</button>
          <div>
            <div class="detail-title">${esc(album.name)}</div>
            <div class="detail-sub">${esc(album.artist || '未知艺术家')}${album.year ? ` · ${album.year}` : ''} · ${tracks.length} 首</div>
          </div>
          <div class="toolbar-spacer"></div>
          <button class="btn btn-primary btn-sm" type="button" data-action="play-all" data-list="album">播放全部</button>
        </div>
        <div class="track-list" data-list="album">${renderTrackRows(tracks, 'album', { empty: '该专辑下没有曲目' })}</div>`;
      }
    } catch (err) {
      if (!silent && err.status !== 401) toast(err.message, 'error');
    }
  }

  async function loadArtists() {
    const grid = $('#artists-grid');
    const params = new URLSearchParams({ limit: String(state.artists.limit), offset: String(state.artists.offset) });
    if (state.artists.q) params.set('q', state.artists.q);
    try {
      if (grid) grid.innerHTML = `<div class="empty-state">正在读取艺术家…</div>`;
      const data = await api(`/artists?${params.toString()}`);
      state.artists.items = data.items || [];
      state.artists.total = data.total || 0;
      const summary = $('#artists-summary');
      if (summary) summary.textContent = `共 ${state.artists.total} 位艺术家`;
      if (grid) {
        grid.innerHTML = state.artists.items.length
          ? state.artists.items.map((artist, idx) => `<div class="artist-card" data-action="open-artist" data-artist-index="${idx}">
              <div class="interest-artist">
                <div class="cover-art round">${ICON.artist}${artist.cover_track_id ? `<img data-cover="1" src="${esc(coverUrl(artist.cover_track_id, artist.cover_art_path))}" alt="" loading="lazy">` : ''}</div>
                <div style="min-width:0">
                  <div class="album-name" title="${esc(artist.name)}">${esc(artist.name)}</div>
                  <div class="album-sub">${artist.album_count} 张专辑 · ${artist.track_count} 首</div>
                </div>
              </div>
              <div class="album-meta">总时长 ${fmtDuration(artist.duration_ms)}</div>
            </div>`).join('')
          : `<div class="empty-state">${ICON.artist}<div>还没有艺术家</div><div class="hint">扫描音乐来源后会自动归类</div></div>`;
      }
      renderPager($('#artists-pager'), state.artists.total, state.artists.offset, state.artists.limit, (offset) => {
        state.artists.offset = offset;
        loadArtists();
      }, '位');
    } catch (err) {
      if (err.status !== 401 && grid) grid.innerHTML = `<div class="empty-state">${esc(err.message)}</div>`;
    }
  }

  async function openArtist(artist, silent = false) {
    try {
      const params = new URLSearchParams({ artist: artist.name, limit: '500', sort: 'album', order: 'asc' });
      const data = await api(`/artists/tracks?${params.toString()}`);
      const tracks = data.items || [];
      cacheTracks(tracks);
      state.artistDetail = { artist, tracks };
      const browser = $('#artists-browser');
      const detail = $('#artists-detail');
      if (browser) browser.classList.add('hidden');
      if (detail) {
        detail.classList.remove('hidden');
        detail.innerHTML = `<div class="detail-head">
          <button class="btn btn-sm" type="button" data-action="close-detail" data-target="artists">返回艺术家</button>
          <div>
            <div class="detail-title">${esc(artist.name)}</div>
            <div class="detail-sub">${artist.album_count} 张专辑 · ${tracks.length} 首曲目</div>
          </div>
          <div class="toolbar-spacer"></div>
          <button class="btn btn-primary btn-sm" type="button" data-action="play-all" data-list="artist">播放全部</button>
        </div>
        <div class="track-list" data-list="artist">${renderTrackRows(tracks, 'artist', { empty: '该艺术家下没有曲目' })}</div>`;
      }
    } catch (err) {
      if (!silent && err.status !== 401) toast(err.message, 'error');
    }
  }

  /* ---------------- Playlists ---------------- */

  async function loadPlaylists() {
    try {
      const data = await api('/playlists');
      state.playlists = data.items || [];
      renderPlaylists();
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    }
  }

  function renderPlaylists() {
    const el = $('#playlists-list');
    if (!el) return;
    const playlists = state.playlists || [];
    if (!playlists.length) {
      el.innerHTML = `<div class="empty-state">${ICON.music}<div>还没有歌单</div><div class="hint">点击「新建歌单」整理喜欢的曲目</div></div>`;
      return;
    }
    el.innerHTML = playlists.map((p) => `<div class="playlist-card">
      <div class="playlist-top">
        <div class="playlist-name" data-action="open-playlist" data-playlist-id="${esc(p.id)}" title="${esc(p.name)}">${esc(p.name)}</div>
        <div class="track-actions">
          <button class="icon-btn" type="button" data-action="rename-playlist" data-playlist-id="${esc(p.id)}" title="重命名">${ICON.edit}</button>
          <button class="icon-btn" type="button" data-action="delete-playlist" data-playlist-id="${esc(p.id)}" title="删除">${ICON.trash}</button>
        </div>
      </div>
      <div class="playlist-meta">${p.track_count} 首曲目 · 创建于 ${esc(fmtDate(p.created_at))}</div>
      <div class="playlist-actions">
        <button class="btn btn-sm" type="button" data-action="open-playlist" data-playlist-id="${esc(p.id)}">打开歌单</button>
      </div>
    </div>`).join('');
  }

  async function openPlaylist(id) {
    try {
      const data = await api(`/playlists/${encodeURIComponent(id)}`);
      const tracks = data.tracks || [];
      cacheTracks(tracks);
      state.playlistDetail = { ...data, tracks };
      const browser = $('#playlists-browser');
      const detail = $('#playlists-detail');
      if (browser) browser.classList.add('hidden');
      if (detail) {
        detail.classList.remove('hidden');
        detail.innerHTML = `<div class="detail-head">
          <button class="btn btn-sm" type="button" data-action="close-detail" data-target="playlists">返回歌单</button>
          <div>
            <div class="detail-title">${esc(data.name)}</div>
            <div class="detail-sub">${tracks.length} 首曲目 · 创建于 ${esc(fmtDate(data.created_at))}</div>
          </div>
          <div class="toolbar-spacer"></div>
          <button class="btn btn-sm" type="button" data-action="rename-playlist" data-playlist-id="${esc(data.id)}">重命名</button>
          <button class="btn btn-sm btn-danger" type="button" data-action="delete-playlist" data-playlist-id="${esc(data.id)}">删除</button>
          <button class="btn btn-primary btn-sm" type="button" data-action="play-all" data-list="playlist">播放全部</button>
        </div>
        <div class="track-list" data-list="playlist">${renderTrackRows(tracks, 'playlist', { removable: true, empty: '歌单里还没有曲目，去曲库添加吧' })}</div>`;
      }
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    }
  }

  function openNewPlaylistModal() {
    const modal = openModal({
      title: '新建歌单',
      body: `<div class="field"><label for="new-pl-input">歌单名称</label><input id="new-pl-input" type="text" placeholder="例如：通勤"></div>`,
      footer: `<button class="btn" type="button" data-modal-close>取消</button><button class="btn btn-primary" type="button" id="new-pl-submit">创建</button>`,
    });
    const input = modal.querySelector('#new-pl-input');
    if (input) input.focus();
    const submit = async () => {
      const name = input.value.trim();
      if (!name) { toast('歌单名称不能为空', 'error'); return; }
      const btn = modal.querySelector('#new-pl-submit');
      btn.disabled = true;
      try {
        await api('/playlists', { method: 'POST', body: { name } });
        closeModal();
        toast('歌单已创建', 'success');
        await loadPlaylists();
        await refreshInfo();
      } catch (err) {
        if (err.status !== 401) toast(err.message, 'error');
        btn.disabled = false;
      }
    };
    modal.querySelector('#new-pl-submit').addEventListener('click', submit);
    input.addEventListener('keydown', (ev) => { if (ev.key === 'Enter') { ev.preventDefault(); submit(); } });
  }

  function openRenamePlaylistModal(playlist) {
    if (!playlist) return;
    const modal = openModal({
      title: '重命名歌单',
      body: `<div class="field"><label for="rename-pl-input">歌单名称</label><input id="rename-pl-input" type="text" value="${esc(playlist.name)}"></div>`,
      footer: `<button class="btn" type="button" data-modal-close>取消</button><button class="btn btn-primary" type="button" id="rename-pl-submit">保存</button>`,
    });
    const input = modal.querySelector('#rename-pl-input');
    input.focus();
    input.select();
    const submit = async () => {
      const name = input.value.trim();
      if (!name) { toast('歌单名称不能为空', 'error'); return; }
      try {
        await api(`/playlists/${encodeURIComponent(playlist.id)}`, { method: 'PATCH', body: { name } });
        closeModal();
        toast('歌单已重命名', 'success');
        if (state.playlistDetail && state.playlistDetail.id === playlist.id) await openPlaylist(playlist.id);
        await loadPlaylists();
      } catch (err) {
        if (err.status !== 401) toast(err.message, 'error');
      }
    };
    modal.querySelector('#rename-pl-submit').addEventListener('click', submit);
    input.addEventListener('keydown', (ev) => { if (ev.key === 'Enter') { ev.preventDefault(); submit(); } });
  }

  function openDeletePlaylistConfirm(playlist) {
    if (!playlist) return;
    openConfirmDialog(
      '删除歌单',
      `确定删除歌单「${playlist.name}」吗？只删除歌单本身，不会删除曲库中的曲目。`,
      '删除歌单',
      async () => {
        await api(`/playlists/${encodeURIComponent(playlist.id)}`, { method: 'DELETE' });
        closeModal();
        toast('歌单已删除', 'success');
        if (state.playlistDetail && state.playlistDetail.id === playlist.id) {
          state.playlistDetail = null;
          const detail = $('#playlists-detail');
          const browser = $('#playlists-browser');
          if (detail) detail.classList.add('hidden');
          if (browser) browser.classList.remove('hidden');
        }
        await loadPlaylists();
        await refreshInfo();
      }
    );
  }

  async function removePlaylistTrack(row) {
    const pl = state.playlistDetail;
    if (!pl || !row) return;
    const index = Number(row.dataset.index);
    const position = Number(row.dataset.position);
    const track = (pl.tracks || [])[index];
    if (!track) return;
    try {
      const data = await api(`/playlists/${encodeURIComponent(pl.id)}/tracks/${encodeURIComponent(track.id)}?position=${Number.isInteger(position) ? position : index}`, { method: 'DELETE' });
      toast(`已移出歌单，剩余 ${data.track_count} 首`, 'success');
      await openPlaylist(pl.id);
      await loadPlaylists();
      await refreshInfo();
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    }
  }

  /* ---------------- AI settings ---------------- */

  async function loadAISettings() {
    try {
      const data = await api('/settings/ai');
      state.ai = data;
      fillAIForm();
      renderAIBatch();
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    }
  }

  function fillAIForm() {
    const ai = state.ai || { enabled: false, preset: 'deepseek', base_url: '', model: '', has_api_key: false };
    const presetSel = $('#ai-preset');
    if (presetSel) {
      const value = PRESETS[ai.preset] ? ai.preset : 'custom';
      presetSel.value = value;
    }
    const enabled = $('#ai-enabled');
    if (enabled) enabled.checked = !!ai.enabled;
    const baseUrl = $('#ai-base-url');
    if (baseUrl) baseUrl.value = ai.base_url || '';
    const model = $('#ai-model');
    if (model) model.value = ai.model || '';
    const keyInput = $('#ai-api-key');
    if (keyInput) {
      keyInput.value = '';
      keyInput.placeholder = ai.has_api_key ? '已保存 API Key（留空保持不变）' : '输入 API Key';
    }
    const hint = $('#ai-key-hint');
    if (hint) hint.textContent = ai.has_api_key ? '服务端已加密保存 API Key，界面不会回显明文。' : '尚未保存 API Key；Ollama 等本地服务可留空。';
    const badge = $('#ai-key-status');
    if (badge) {
      badge.textContent = ai.has_api_key ? '已保存 Key' : '未保存 Key';
      badge.className = `badge${ai.has_api_key ? ' succeeded' : ''}`;
    }
    const clear = $('#ai-clear-key');
    if (clear) { clear.checked = false; clear.disabled = !ai.has_api_key; }
    const clearRow = $('#ai-clear-key-row');
    if (clearRow) clearRow.classList.toggle('hidden', !ai.has_api_key);
  }

  async function saveAISettings(ev) {
    if (ev) ev.preventDefault();
    const payload = {
      enabled: $('#ai-enabled').checked,
      preset: $('#ai-preset').value,
      base_url: $('#ai-base-url').value.trim(),
      model: $('#ai-model').value.trim(),
    };
    const keyValue = $('#ai-api-key').value.trim();
    if ($('#ai-clear-key').checked) payload.api_key = '';
    else if (keyValue) payload.api_key = keyValue;
    const btn = $('#ai-form button[type="submit"]');
    if (btn) btn.disabled = true;
    try {
      const data = await api('/settings/ai', { method: 'PUT', body: payload });
      state.ai = data;
      fillAIForm();
      toast('AI 配置已保存', 'success');
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    } finally {
      if (btn) btn.disabled = false;
    }
  }

  async function startAIBatch(ev) {
    if (ev) ev.preventDefault();
    const tagsOnly = $('#ai-batch-tags-only').checked;
    const rawLimit = $('#ai-batch-limit').value.trim();
    let limit = 0;
    if (rawLimit !== '') {
      limit = Number(rawLimit);
      if (!Number.isInteger(limit) || limit < 0) {
        toast('数量上限必须是不小于 0 的整数', 'error');
        return;
      }
    }
    const btn = $('#ai-batch-start');
    if (btn) btn.disabled = true;
    try {
      const data = await api('/enrich/ai/batch', { method: 'POST', body: { tags_only: tagsOnly, limit } });
      if (data && data.job && data.job.id) state.aiBatchJobId = data.job.id;
      toast('已启动批量 AI 补全任务', 'success');
      await pollJobs();
      renderAIBatch();
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    } finally {
      if (btn) btn.disabled = false;
    }
  }

  async function cancelJob(jobId) {
    try {
      await api(`/jobs/${encodeURIComponent(jobId)}/cancel`, { method: 'POST', body: {} });
      toast('已请求取消任务', 'info');
      await pollJobs();
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    }
  }

  /* ---------------- Player ---------------- */

  function resetPlayerUI() {
    const cover = $('#player-cover');
    if (cover) cover.textContent = '♪';
    const title = $('#player-title');
    if (title) title.textContent = '未在播放';
    const artist = $('#player-artist');
    if (artist) artist.textContent = '选择一首曲目开始试听';
    const current = $('#time-current');
    if (current) current.textContent = '0:00';
    const duration = $('#time-duration');
    if (duration) duration.textContent = '0:00';
    const progress = $('#progress');
    if (progress) progress.value = '0';
    updatePlayButton();
    updateMuteIcon();
  }

  function updatePlayButton() {
    const btn = $('#play-btn');
    if (!btn) return;
    btn.innerHTML = audio.paused ? ICON.play : ICON.pause;
    btn.title = audio.paused ? '播放' : '暂停';
    btn.disabled = !state.currentTrack;
  }

  function updateMuteIcon() {
    const btn = $('#mute-btn');
    if (!btn) return;
    const muted = audio.muted || audio.volume === 0;
    btn.innerHTML = muted ? ICON.mute : ICON.volume;
    btn.classList.toggle('active', muted);
  }

  function markActiveTrack() {
    const currentId = state.currentTrack && state.currentTrack.id;
    $$('.track-row').forEach((row) => {
      const active = !!currentId && row.dataset.trackId === currentId;
      row.classList.toggle('is-current', active);
      const btn = row.querySelector('.track-play');
      if (btn) btn.innerHTML = active && !audio.paused ? ICON.pause : ICON.play;
    });
  }

  function updateTimeLabels() {
    const currentEl = $('#time-current');
    if (currentEl) currentEl.textContent = fmtTime(audio.currentTime || 0);
    let duration = 0;
    if (Number.isFinite(audio.duration) && audio.duration > 0) duration = audio.duration;
    else if (state.currentTrack && state.currentTrack.duration_ms) duration = state.currentTrack.duration_ms / 1000;
    const durationEl = $('#time-duration');
    if (durationEl) durationEl.textContent = duration > 0 ? fmtTime(duration) : '--:--';
  }

  function updatePlayerUI() {
    const track = state.currentTrack;
    if (!track) { resetPlayerUI(); return; }
    const titleEl = $('#player-title');
    if (titleEl) titleEl.textContent = track.title || '未知标题';
    const artistEl = $('#player-artist');
    if (artistEl) artistEl.textContent = `${track.artist || '未知艺术家'} · ${track.album || '未知专辑'}`;
    const coverEl = $('#player-cover');
    if (coverEl) {
      coverEl.innerHTML = '';
      if (track.cover_art_path || track.cover_art_url) {
        const img = document.createElement('img');
        img.alt = '';
        img.src = coverUrl(track.id, track.cover_art_path || track.cover_art_url);
        img.addEventListener('error', () => {
          coverEl.innerHTML = '';
          coverEl.textContent = '♪';
        });
        coverEl.appendChild(img);
      } else {
        coverEl.textContent = '♪';
      }
    }
    const currentEl = $('#time-current');
    if (currentEl) currentEl.textContent = '0:00';
    const durationEl = $('#time-duration');
    if (durationEl) durationEl.textContent = track.duration_ms ? fmtDuration(track.duration_ms) : '--:--';
    const progress = $('#progress');
    if (progress) progress.value = '0';
    const prevBtn = $('#prev-btn');
    if (prevBtn) prevBtn.disabled = state.queueIndex <= 0;
    const nextBtn = $('#next-btn');
    if (nextBtn) nextBtn.disabled = state.queueIndex < 0 || state.queueIndex >= state.queue.length - 1;
  }

  function loadCurrentTrack(autoplay) {
    const track = state.queue[state.queueIndex];
    if (!track) return;
    state.currentTrack = track;
    state.playedTrackId = null;
    cacheTracks([track]);
    updatePlayerUI();
    markActiveTrack();
    audio.src = streamUrl(track.id);
    audio.load();
    if (autoplay) {
      const promise = audio.play();
      if (promise && typeof promise.catch === 'function') {
        promise.catch((err) => {
          if (err && err.name === 'AbortError') return;
          toast(`无法播放：${track.title || '曲目'}`, 'error');
          updatePlayButton();
        });
      }
    }
    updatePlayButton();
    if (state.lyrics.open) loadLyricsForTrack(track);
  }

  function playQueue(list, index) {
    if (!list || !list.length || index < 0 || index >= list.length) return;
    state.queue = list.slice();
    state.queueIndex = index;
    loadCurrentTrack(true);
  }

  function togglePlay() {
    if (!state.currentTrack) {
      const list = state.tracks && state.tracks.items;
      if (list && list.length) playQueue(list, 0);
      return;
    }
    if (audio.paused) {
      const promise = audio.play();
      if (promise && typeof promise.catch === 'function') {
        promise.catch(() => toast('无法播放当前曲目', 'error'));
      }
    } else {
      audio.pause();
    }
  }

  function nextTrack() {
    if (state.queueIndex >= 0 && state.queueIndex < state.queue.length - 1) {
      state.queueIndex += 1;
      loadCurrentTrack(true);
    }
  }

  function prevTrack() {
    if (state.queueIndex > 0) {
      state.queueIndex -= 1;
      loadCurrentTrack(true);
    }
  }

  /* ---------------- Lyrics ---------------- */

  function parseLrc(text) {
    const raw = String(text || '').replace(/\r\n?/g, '\n');
    const lines = raw.split('\n');
    const out = [];
    const timeTag = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]/g;
    for (const line of lines) {
      const tags = [];
      let match;
      timeTag.lastIndex = 0;
      while ((match = timeTag.exec(line)) !== null) {
        const minutes = Number(match[1]);
        const seconds = Number(match[2]);
        const frac = match[3] || '';
        let ms = 0;
        if (frac.length === 1) ms = Number(frac) * 100;
        else if (frac.length === 2) ms = Number(frac) * 10;
        else if (frac.length === 3) ms = Number(frac);
        tags.push(minutes * 60 + seconds + ms / 1000);
      }
      if (tags.length) {
        const content = line.replace(timeTag, '').trim();
        if (content) {
          for (const time of tags) out.push({ time, text: content });
        }
      } else {
        const content = line.trim();
        if (content && !/^\[(ti|ar|al|by|offset|re|ve|tool|length):/i.test(content)) {
          out.push({ time: null, text: content });
        }
      }
    }
    if (out.some((l) => l.time !== null)) {
      return out.filter((l) => l.time !== null).sort((a, b) => a.time - b.time);
    }
    return out;
  }

  function setLyricsText(text, resetScroll = true) {
    const lyr = state.lyrics;
    lyr.text = text || '';
    lyr.parsed = parseLrc(lyr.text);
    lyr.timed = lyr.parsed.some((l) => l.time !== null);
    lyr.active = -1;
    const editor = $('#lyrics-editor');
    if (editor) editor.value = lyr.text;
    renderLyricsView();
    if (resetScroll) {
      const panel = $('#lyrics-panel-view');
      if (panel) panel.scrollTop = 0;
    }
    updateLyricsHighlight(true);
  }

  function renderLyricsView() {
    const el = $('#lyrics-view');
    if (!el) return;
    const lyr = state.lyrics;
    if (!lyr.text || !lyr.parsed.length) {
      el.innerHTML = `<div class="empty-state">${ICON.lyrics}<div>暂无歌词</div><div class="hint">点击「自动匹配歌词」，或前往「多源搜索 / 手动编辑」</div></div>`;
      return;
    }
    if (!lyr.timed) {
      el.innerHTML = `<p class="lyric-plain">${esc(lyr.text)}</p>`;
      return;
    }
    el.innerHTML = lyr.parsed.map((line, index) => `<div class="lyric-line" data-lyric-index="${index}">${esc(line.text)}</div>`).join('');
  }

  function updateLyricsHighlight(force = false) {
    const lyr = state.lyrics;
    if (!lyr.open || !lyr.timed) return;
    if (!state.currentTrack || !lyr.track || lyr.track.id !== state.currentTrack.id) return;
    const current = audio.currentTime || 0;
    let idx = -1;
    for (let i = 0; i < lyr.parsed.length; i++) {
      if (lyr.parsed[i].time !== null && lyr.parsed[i].time <= current + 0.15) idx = i;
      else break;
    }
    if (idx === lyr.active && !force) return;
    lyr.active = idx;
    const lines = $$('#lyrics-view .lyric-line');
    lines.forEach((el, i) => el.classList.toggle('active', i === idx));
    if (idx >= 0) {
      const activeEl = $('#lyrics-view').querySelector(`[data-lyric-index="${idx}"]`);
      const panel = $('#lyrics-panel-view');
      if (activeEl && panel) {
        const target = activeEl.offsetTop - panel.clientHeight / 2 + activeEl.clientHeight / 2;
        panel.scrollTo({ top: Math.max(0, target), behavior: 'smooth' });
      }
    }
  }

  function switchLyricsTab(tab) {
    state.lyrics.tab = tab;
    $$('.drawer-tab').forEach((btn) => btn.classList.toggle('active', btn.dataset.lyricsTab === tab));
    ['view', 'search', 'edit'].forEach((name) => {
      const panel = document.getElementById(`lyrics-panel-${name}`);
      if (panel) panel.classList.toggle('hidden', name !== tab);
    });
    if (tab === 'edit') {
      const editor = $('#lyrics-editor');
      if (editor) editor.value = state.lyrics.text;
    }
  }

  async function loadLyricsForTrack(track) {
    if (!track) return;
    const lyr = state.lyrics;
    lyr.track = track;
    lyr.candidates = [];
    lyr.failedSources = [];
    lyr.error = '';
    const label = $('#lyrics-track-label');
    if (label) label.textContent = `${track.title || '未知标题'} — ${track.artist || '未知艺术家'}`;
    const statusEl = $('#lyrics-status');
    if (statusEl) statusEl.textContent = '正在读取歌词…';
    const viewEl = $('#lyrics-view');
    if (viewEl) viewEl.innerHTML = '<div class="empty-state">正在读取…</div>';
    const candidatesEl = $('#lyrics-candidates');
    if (candidatesEl) candidatesEl.innerHTML = '';
    const searchStatus = $('#lyrics-search-status');
    if (searchStatus) searchStatus.textContent = '';
    const reqId = track.id;
    try {
      const data = await api(`/tracks/${encodeURIComponent(reqId)}/lyrics`);
      if (!state.lyrics.track || state.lyrics.track.id !== reqId) return;
      setLyricsText(data.lyrics || '', true);
      if (statusEl) statusEl.textContent = (data.lyrics || '').trim() ? '歌词已加载' : '暂无歌词，可自动匹配、多源搜索或手动粘贴。';
    } catch (err) {
      if (err.status === 401) return;
      if (state.lyrics.track && state.lyrics.track.id === reqId) {
        if (statusEl) statusEl.textContent = err.message;
        if (viewEl) viewEl.innerHTML = `<div class="empty-state">${esc(err.message)}</div>`;
      }
    }
  }

  function openLyricsDrawer(track) {
    if (!track) { toast('请先选择一首曲目', 'error'); return; }
    state.lyrics.open = true;
    const drawer = $('#lyrics-drawer');
    if (drawer) {
      drawer.classList.add('open');
      drawer.setAttribute('aria-hidden', 'false');
    }
    const btn = $('#lyrics-btn');
    if (btn) btn.classList.add('active');
    switchLyricsTab('view');
    loadLyricsForTrack(track);
  }

  function closeLyricsDrawer() {
    state.lyrics.open = false;
    const drawer = $('#lyrics-drawer');
    if (drawer) {
      drawer.classList.remove('open');
      drawer.setAttribute('aria-hidden', 'true');
    }
    const btn = $('#lyrics-btn');
    if (btn) btn.classList.remove('active');
  }

  async function matchLyrics() {
    const lyr = state.lyrics;
    if (!lyr.track) return;
    const trackId = lyr.track.id;
    const btn = $('#lyrics-match-btn');
    if (btn) { btn.disabled = true; btn.textContent = '匹配中…'; }
    const statusEl = $('#lyrics-status');
    if (statusEl) statusEl.textContent = '正在多源搜索并匹配歌词，请稍候…';
    try {
      const data = await api(`/tracks/${encodeURIComponent(trackId)}/lyrics/match`, { method: 'POST', body: {} });
      if (!state.lyrics.track || state.lyrics.track.id !== trackId) return;
      if (data.changed && data.lyrics) {
        setLyricsText(data.lyrics, true);
        if (statusEl) statusEl.textContent = `已通过 ${data.provider || '多源匹配'} 写入歌词`;
        toast('歌词已自动匹配', 'success');
      } else {
        setLyricsText(data.lyrics || lyr.text, false);
        if (statusEl) statusEl.textContent = data.message || '未找到合适歌词';
        toast(data.message || '未找到合适歌词', 'info');
      }
    } catch (err) {
      if (err.status !== 401) {
        if (statusEl) statusEl.textContent = err.message;
        toast(err.message, 'error');
      }
    } finally {
      if (btn) { btn.disabled = false; btn.textContent = '自动匹配歌词'; }
    }
  }

  async function searchLyrics() {
    const lyr = state.lyrics;
    if (!lyr.track) return;
    const btn = $('#lyrics-search-btn');
    if (btn) btn.disabled = true;
    const statusEl = $('#lyrics-search-status');
    if (statusEl) statusEl.textContent = '正在搜索 QQ 音乐 / 网易云 / 酷狗 / LRCLIB 候选…';
    const candidatesEl = $('#lyrics-candidates');
    if (candidatesEl) candidatesEl.innerHTML = '';
    const params = new URLSearchParams();
    params.set('title', lyr.track.title || '');
    if (lyr.track.artist) params.set('artist', lyr.track.artist);
    if (lyr.track.album) params.set('album', lyr.track.album);
    if (lyr.track.duration_ms > 0) params.set('duration_ms', String(lyr.track.duration_ms));
    params.set('include_text', 'true');
    const trackId = lyr.track.id;
    try {
      const data = await api(`/lyrics/search?${params.toString()}`);
      if (!state.lyrics.track || state.lyrics.track.id !== trackId) return;
      lyr.candidates = data.items || [];
      lyr.failedSources = data.failed_sources || [];
      renderLyricsCandidates();
    } catch (err) {
      if (err.status !== 401 && state.lyrics.track && state.lyrics.track.id === trackId) {
        if (statusEl) statusEl.textContent = err.message;
      }
    } finally {
      if (btn) btn.disabled = false;
    }
  }

  function renderLyricsCandidates() {
    const lyr = state.lyrics;
    const list = lyr.candidates || [];
    const failed = lyr.failedSources || [];
    const statusEl = $('#lyrics-search-status');
    const el = $('#lyrics-candidates');
    if (statusEl) {
      if (list.length) statusEl.textContent = `找到 ${list.length} 个候选${failed.length ? ` · 失败来源：${failed.join('、')}` : ''}`;
      else if (failed.length) statusEl.textContent = `未找到歌词候选 · 失败来源：${failed.join('、')}`;
      else statusEl.textContent = '未找到歌词候选';
    }
    if (!el) return;
    if (!list.length) {
      el.innerHTML = `<div class="empty-state"><div>没有可用的歌词候选</div><div class="hint">可尝试自动匹配或手动粘贴 LRC</div></div>`;
      return;
    }
    el.innerHTML = list.map((candidate, index) => {
      const hasText = !!(candidate.text && candidate.text.trim());
      const duration = candidate.duration_ms ? fmtDuration(candidate.duration_ms) : '';
      return `<div class="candidate-card">
        <div class="candidate-title">${esc(candidate.title || '未知标题')}</div>
        <div class="candidate-sub">${esc(candidate.artist || '未知艺术家')}${candidate.album ? ` · ${esc(candidate.album)}` : ''}</div>
        <div class="candidate-meta">
          <span class="badge accent">${esc(PROVIDER_LABELS[candidate.provider] || candidate.provider)}</span>
          ${duration ? `<span>${esc(duration)}</span>` : ''}
          ${candidate.score !== undefined && candidate.score !== null ? `<span>评分 ${esc(candidate.score)}</span>` : ''}
          <span>${hasText ? '含歌词文本' : '无歌词文本'}</span>
        </div>
        ${candidate.note ? `<div class="candidate-note">${esc(candidate.note)}</div>` : ''}
        <div class="candidate-actions">
          <button class="btn btn-sm" type="button" data-candidate-action="preview" data-index="${index}" ${hasText ? '' : 'disabled'}>预览</button>
          <button class="btn btn-primary btn-sm" type="button" data-candidate-action="use" data-index="${index}" ${hasText ? '' : 'disabled'}>使用此歌词</button>
        </div>
        <pre class="candidate-preview hidden" id="cand-preview-${index}">${esc(candidate.text || '')}</pre>
      </div>`;
    }).join('');
  }

  async function applyLyricsCandidate(candidate) {
    if (!candidate) return;
    const lyr = state.lyrics;
    const track = lyr.track;
    if (!track) return;
    const text = candidate.text || '';
    if (!text.trim()) { toast('该候选暂无歌词文本', 'error'); return; }
    try {
      const data = await api(`/tracks/${encodeURIComponent(track.id)}/lyrics`, {
        method: 'PUT',
        body: { lyrics: text, previous_lyrics: lyr.text },
      });
      setLyricsText(text, true);
      const statusEl = $('#lyrics-status');
      if (statusEl) statusEl.textContent = data.changed ? `已选用 ${PROVIDER_LABELS[candidate.provider] || candidate.provider} 歌词` : '歌词内容未变化';
      switchLyricsTab('view');
      toast('歌词已保存', 'success');
    } catch (err) {
      if (err.status !== 401) toast(err.message, 'error');
    }
  }

  async function saveManualLyrics() {
    const lyr = state.lyrics;
    const track = lyr.track;
    if (!track) return;
    const editor = $('#lyrics-editor');
    const text = editor ? editor.value : '';
    if (!text.trim()) { toast('歌词内容不能为空', 'error'); return; }
    const btn = $('#lyrics-save-btn');
    if (btn) btn.disabled = true;
    try {
      const data = await api(`/tracks/${encodeURIComponent(track.id)}/lyrics`, {
        method: 'PUT',
        body: { lyrics: text, previous_lyrics: lyr.text },
      });
      setLyricsText(text, true);
      const statusEl = $('#lyrics-status');
      if (statusEl) statusEl.textContent = data.changed ? '歌词已保存' : '歌词内容未变化';
      toast(data.changed ? '歌词已保存' : '歌词内容未变化', 'success');
    } catch (err) {
      if (err.status !== 401) {
        toast(err.message, 'error');
        if (err.code === 'lyrics_conflict') {
          const statusEl = $('#lyrics-status');
          if (statusEl) statusEl.textContent = '保存冲突：服务端歌词已被修改，请点击「重新读取」后再编辑。';
        }
      }
    } finally {
      if (btn) btn.disabled = false;
    }
  }

  /* ---------------- Content actions ---------------- */

  function openTrackMoreMenu(track, row, removable) {
    if (!track || !row) return;
    const items = [];
    if (!removable) {
      items.push(['add-to-playlist', '加入歌单', ICON.plus]);
      items.push(['multi-enrich-track', '多源匹配歌曲信息（免 AI）', ICON.match]);
      items.push(['edit-track-meta', '编辑歌曲信息', ICON.edit]);
      items.push(['enrich-track', 'AI 补全', ICON.spark]);
    }
    items.push(['open-lyrics', '歌词', ICON.lyrics]);
    if (removable) items.push(['remove-playlist-track', '移出歌单', ICON.trash]);
    const body = `<div class="track-more-menu">${items.map(([action, label, icon]) =>
      `<button class="btn" type="button" data-more-action="${action}">${icon}<span>${esc(label)}</span></button>`).join('')}</div>`;
    const modal = openModal({ title: track.title || '更多操作', body });
    modal.querySelectorAll('[data-more-action]').forEach((btn) => {
      btn.addEventListener('click', async () => {
        const action = btn.dataset.moreAction;
        const fresh = trackById(track.id) || track;
        closeModal();
        if (action === 'add-to-playlist') await openAddToPlaylist(fresh);
        else if (action === 'multi-enrich-track') await enrichTrackMulti(null, fresh);
        else if (action === 'edit-track-meta') openEditTrackModal(fresh);
        else if (action === 'enrich-track') await enrichTrack(null, fresh);
        else if (action === 'open-lyrics') openLyricsDrawer(fresh);
        else if (action === 'remove-playlist-track') {
          const index = row.dataset.index || '';
          await removePlaylistTrack({ dataset: { index, position: index } });
        }
      });
    });
  }

  async function handleContentClick(ev) {
    const target = ev.target;
    const actionEl = target.closest('[data-action]');
    if (actionEl) {
      const action = actionEl.dataset.action;
      if (action === 'play-track') {
        const row = actionEl.closest('.track-row');
        if (row) handlePlayRow(row);
        return;
      }
      if (action === 'track-more') {
        const row = actionEl.closest('.track-row');
        if (row) {
          const track = trackById(row.dataset.trackId);
          const removable = !!row.closest('[data-list="playlist"]');
          if (track) openTrackMoreMenu(track, row, removable);
        }
        return;
      }
      if (action === 'toggle-favorite') {
        const row = actionEl.closest('.track-row');
        if (row) await toggleFavorite(trackById(row.dataset.trackId));
        return;
      }
      if (action === 'add-to-playlist') {
        const row = actionEl.closest('.track-row');
        if (row) await openAddToPlaylist(trackById(row.dataset.trackId));
        return;
      }
      if (action === 'multi-enrich-track') {
        const row = actionEl.closest('.track-row');
        if (row) await enrichTrackMulti(actionEl, trackById(row.dataset.trackId));
        return;
      }
      if (action === 'edit-track-meta') {
        const row = actionEl.closest('.track-row');
        if (row) {
          const track = trackById(row.dataset.trackId);
          if (track) openEditTrackModal(track);
        }
        return;
      }
      if (action === 'enrich-track') {
        const row = actionEl.closest('.track-row');
        if (row) await enrichTrack(actionEl, trackById(row.dataset.trackId));
        return;
      }
      if (action === 'open-lyrics') {
        const row = actionEl.closest('.track-row');
        if (row) {
          const track = trackById(row.dataset.trackId);
          if (track) openLyricsDrawer(track);
        }
        return;
      }
      if (action === 'remove-playlist-track') {
        const row = actionEl.closest('.track-row');
        if (row) await removePlaylistTrack(row);
        return;
      }
      if (action === 'open-album') {
        const album = state.albums.items[Number(actionEl.dataset.albumIndex)];
        if (album) await openAlbum(album);
        return;
      }
      if (action === 'open-artist') {
        const artist = state.artists.items[Number(actionEl.dataset.artistIndex)];
        if (artist) await openArtist(artist);
        return;
      }
      if (action === 'close-detail') {
        const which = actionEl.dataset.target;
        if (which === 'albums') { resetAlbumsView(); await loadAlbums(); }
        else if (which === 'artists') { resetArtistsView(); await loadArtists(); }
        else if (which === 'playlists') { resetPlaylistsView(); await loadPlaylists(); }
        return;
      }
      if (action === 'play-all') {
        const listName = actionEl.dataset.list;
        const list = getListByName(listName);
        if (list.length) playQueue(list, 0);
        else toast('播放列表为空', 'info');
        return;
      }
      if (action === 'scan-source') {
        await scanSource(actionEl.dataset.sourceId);
        return;
      }
      if (action === 'relogin-quark') {
        const src = state.sources.find((s) => s.id === actionEl.dataset.sourceId);
        if (src) openQuarkModal(src);
        return;
      }
      if (action === 'delete-source') {
        const src = state.sources.find((s) => s.id === actionEl.dataset.sourceId);
        if (src) openDeleteSourceConfirm(src);
        return;
      }
      if (action === 'open-playlist') {
        if (actionEl.dataset.playlistId) await openPlaylist(actionEl.dataset.playlistId);
        return;
      }
      if (action === 'rename-playlist') {
        const id = actionEl.dataset.playlistId;
        let playlist = null;
        if (state.playlistDetail && state.playlistDetail.id === id) playlist = state.playlistDetail;
        else playlist = (state.playlists || []).find((p) => p.id === id);
        if (playlist) openRenamePlaylistModal(playlist);
        return;
      }
      if (action === 'delete-playlist') {
        const id = actionEl.dataset.playlistId;
        let playlist = null;
        if (state.playlistDetail && state.playlistDetail.id === id) playlist = state.playlistDetail;
        else playlist = (state.playlists || []).find((p) => p.id === id);
        if (playlist) openDeletePlaylistConfirm(playlist);
        return;
      }
      if (action === 'cancel-job') {
        await cancelJob(actionEl.dataset.jobId);
        return;
      }
      return;
    }
    const row = target.closest('.track-row');
    if (row && !target.closest('button') && !target.closest('a')) {
      handlePlayRow(row);
    }
  }

  /* ---------------- Event bindings ---------------- */

  function bindEvents() {
    $('#login-form').addEventListener('submit', async (ev) => {
      ev.preventDefault();
      const input = $('#login-token');
      const token = input.value.trim();
      if (!token) { showLogin('请输入访问令牌。'); return; }
      const btn = $('#login-submit');
      btn.disabled = true;
      btn.textContent = '正在验证…';
      state.loggingIn = true;
      const ok = await verifyAndEnter(token, true);
      state.loggingIn = false;
      btn.disabled = false;
      btn.textContent = '验证并进入';
      if (ok) input.value = '';
    });

    $('#logout-btn').addEventListener('click', () => logout(''));

    $('#menu-btn').addEventListener('click', () => document.body.classList.toggle('sidebar-open'));
    $('#sidebar-backdrop').addEventListener('click', () => document.body.classList.remove('sidebar-open'));
    $('#nav').addEventListener('click', (ev) => {
      const btn = ev.target.closest('.nav-item');
      if (!btn) return;
      switchTab(btn.dataset.tab);
    });

    $('#refresh-overview').addEventListener('click', async () => {
      await refreshInfo();
      await pollJobs();
      await refreshSources(true);
    });
    $('#scan-all-btn').addEventListener('click', scanAll);
    $('#overview-enrich-btn').addEventListener('click', (ev) => startEnrichBatch(ev.currentTarget, ''));
    $('#tracks-enrich-btn').addEventListener('click', (ev) => startEnrichBatch(ev.currentTarget, state.trackQuery.source_id || ''));

    // Tracks toolbar
    const trackSearch = $('#track-search');
    trackSearch.addEventListener('input', debounce(() => {
      state.trackQuery.q = trackSearch.value.trim();
      state.trackQuery.offset = 0;
      loadTracks();
    }, 280));
    $('#track-source-filter').addEventListener('change', (ev) => {
      state.trackQuery.source_id = ev.target.value;
      state.trackQuery.offset = 0;
      loadTracks();
    });
    $('#track-fav-filter').addEventListener('change', (ev) => {
      state.trackQuery.favorite = ev.target.checked;
      state.trackQuery.offset = 0;
      loadTracks();
    });
    $('#track-sort').addEventListener('change', (ev) => {
      state.trackQuery.sort = ev.target.value;
      state.trackQuery.offset = 0;
      loadTracks();
    });
    $('#track-order-btn').addEventListener('click', (ev) => {
      state.trackQuery.order = state.trackQuery.order === 'asc' ? 'desc' : 'asc';
      ev.target.textContent = state.trackQuery.order === 'asc' ? '升序' : '降序';
      state.trackQuery.offset = 0;
      loadTracks();
    });

    // Albums & artists search
    const albumSearch = $('#album-search');
    albumSearch.addEventListener('input', debounce(() => {
      state.albums.q = albumSearch.value.trim();
      state.albums.offset = 0;
      loadAlbums();
    }, 280));
    const artistSearch = $('#artist-search');
    artistSearch.addEventListener('input', debounce(() => {
      state.artists.q = artistSearch.value.trim();
      state.artists.offset = 0;
      loadArtists();
    }, 280));

    // Playlists
    $('#new-playlist-btn').addEventListener('click', openNewPlaylistModal);

    // Sources
    $('#add-local-btn').addEventListener('click', openLocalSourceModal);
    $('#add-webdav-btn').addEventListener('click', openWebDAVModal);
    $('#add-quark-btn').addEventListener('click', () => openQuarkModal(null));

    // AI
    $('#ai-form').addEventListener('submit', saveAISettings);
    $('#ai-batch-form').addEventListener('submit', startAIBatch);
    $('#ai-reload-btn').addEventListener('click', async () => { await loadAISettings(); toast('已重新读取 AI 配置', 'info'); });
    $('#ai-preset').addEventListener('change', (ev) => {
      const preset = ev.target.value;
      const conf = PRESETS[preset];
      if (preset !== 'custom' && conf) {
        $('#ai-base-url').value = conf.base_url;
        $('#ai-model').value = conf.model;
      }
    });

    // Content delegation
    $('#content').addEventListener('click', handleContentClick);

    // Modal shell delegation
    $('#modal-root').addEventListener('click', (ev) => {
      if (ev.target.closest('[data-modal-close]')) {
        ev.preventDefault();
        closeModal();
        return;
      }
      if (ev.target.classList && ev.target.classList.contains('modal-overlay')) closeModal();
    });

    // Broken cover images fall back to the placeholder icon behind them.
    document.addEventListener('error', (ev) => {
      const t = ev.target;
      if (t && t.tagName === 'IMG' && t.dataset && t.dataset.cover === '1') t.remove();
    }, true);

    // Player controls
    $('#play-btn').addEventListener('click', togglePlay);
    $('#prev-btn').addEventListener('click', prevTrack);
    $('#next-btn').addEventListener('click', nextTrack);
    const progressEl = $('#progress');
    progressEl.addEventListener('input', () => {
      state.seeking = true;
      let duration = 0;
      if (Number.isFinite(audio.duration) && audio.duration > 0) duration = audio.duration;
      else if (state.currentTrack && state.currentTrack.duration_ms) duration = state.currentTrack.duration_ms / 1000;
      const currentEl = $('#time-current');
      if (currentEl) currentEl.textContent = fmtTime(duration * (Number(progressEl.value) / 1000));
    });
    progressEl.addEventListener('change', () => {
      let duration = 0;
      if (Number.isFinite(audio.duration) && audio.duration > 0) duration = audio.duration;
      if (duration > 0) {
        try { audio.currentTime = (Number(progressEl.value) / 1000) * duration; } catch (err) { /* ignore */ }
      }
      state.seeking = false;
    });
    progressEl.addEventListener('pointerup', () => { state.seeking = false; });

    const volumeEl = $('#volume');
    volumeEl.value = String(Math.round(audio.volume * 100));
    volumeEl.addEventListener('input', () => {
      const value = Number(volumeEl.value) / 100;
      audio.volume = value;
      audio.muted = value === 0;
      localStorage.setItem(VOLUME_KEY, String(value));
      updateMuteIcon();
    });
    $('#mute-btn').addEventListener('click', () => {
      audio.muted = !audio.muted;
      updateMuteIcon();
    });

    // Lyrics drawer
    $('#lyrics-btn').addEventListener('click', () => {
      if (state.lyrics.open) { closeLyricsDrawer(); return; }
      const track = state.currentTrack || (state.tracks && state.tracks.items && state.tracks.items[0]);
      if (!track) { toast('请先从曲库选择一首曲目', 'info'); return; }
      openLyricsDrawer(track);
    });
    $('#lyrics-close').addEventListener('click', closeLyricsDrawer);
    $$('.drawer-tab').forEach((btn) => btn.addEventListener('click', () => switchLyricsTab(btn.dataset.lyricsTab)));
    $('#lyrics-match-btn').addEventListener('click', matchLyrics);
    $('#lyrics-refresh-btn').addEventListener('click', () => {
      if (state.lyrics.track) loadLyricsForTrack(state.lyrics.track);
    });
    $('#lyrics-search-btn').addEventListener('click', searchLyrics);
    $('#lyrics-save-btn').addEventListener('click', saveManualLyrics);
    $('#lyrics-reset-editor').addEventListener('click', () => {
      const editor = $('#lyrics-editor');
      if (editor) editor.value = state.lyrics.text;
    });
    $('#lyrics-candidates').addEventListener('click', (ev) => {
      const btn = ev.target.closest('[data-candidate-action]');
      if (!btn) return;
      const index = Number(btn.dataset.index);
      const candidate = (state.lyrics.candidates || [])[index];
      if (!candidate) return;
      if (btn.dataset.candidateAction === 'preview') {
        const preview = document.getElementById(`cand-preview-${index}`);
        if (preview) preview.classList.toggle('hidden');
      } else if (btn.dataset.candidateAction === 'use') {
        applyLyricsCandidate(candidate);
      }
    });

    // Keyboard
    document.addEventListener('keydown', (ev) => {
      if (ev.key === 'Escape') {
        if ($('#modal-root').innerHTML) {
          closeModal();
          ev.preventDefault();
          return;
        }
        if (state.lyrics.open) {
          closeLyricsDrawer();
          ev.preventDefault();
          return;
        }
        if (document.body.classList.contains('sidebar-open')) {
          document.body.classList.remove('sidebar-open');
        }
        return;
      }
      const tag = (ev.target && ev.target.tagName) || '';
      if (ev.code === 'Space' && !['INPUT', 'TEXTAREA', 'SELECT', 'BUTTON'].includes(tag) && !$('#modal-root').innerHTML) {
        ev.preventDefault();
        togglePlay();
      }
    });

    // Audio events
    audio.addEventListener('play', () => { updatePlayButton(); markActiveTrack(); });
    audio.addEventListener('pause', () => { updatePlayButton(); markActiveTrack(); });
    audio.addEventListener('playing', () => {
      const track = state.currentTrack;
      if (!track || state.playedTrackId === track.id) return;
      state.playedTrackId = track.id;
      const payload = {};
      if (Number.isFinite(audio.duration) && audio.duration > 0) payload.duration_ms = Math.round(audio.duration * 1000);
      api(`/tracks/${encodeURIComponent(track.id)}/played`, { method: 'POST', body: payload }).then((data) => {
        if (data && typeof data.play_count === 'number') {
          track.play_count = data.play_count;
          const cached = trackCache.get(track.id);
          if (cached && cached !== track) cached.play_count = data.play_count;
        }
      }).catch(() => {});
    });
    audio.addEventListener('timeupdate', () => {
      if (!state.seeking) {
        let duration = 0;
        if (Number.isFinite(audio.duration) && audio.duration > 0) duration = audio.duration;
        else if (state.currentTrack && state.currentTrack.duration_ms) duration = state.currentTrack.duration_ms / 1000;
        const progress = $('#progress');
        if (progress && duration > 0) progress.value = String(Math.min(1000, Math.round(((audio.currentTime || 0) / duration) * 1000)));
      }
      updateTimeLabels();
      updateLyricsHighlight();
    });
    audio.addEventListener('loadedmetadata', updateTimeLabels);
    audio.addEventListener('durationchange', updateTimeLabels);
    audio.addEventListener('ended', () => {
      if (state.queueIndex >= 0 && state.queueIndex < state.queue.length - 1) {
        state.queueIndex += 1;
        loadCurrentTrack(true);
      } else {
        updatePlayButton();
        markActiveTrack();
      }
    });
    audio.addEventListener('error', () => {
      if (!audio.src) return;
      const track = state.currentTrack;
      toast(`播放失败：${track ? (track.title || '曲目') : '未知曲目'}`, 'error');
      updatePlayButton();
    });
  }

  function init() {
    bindEvents();
    resetPlayerUI();
    if (state.token) {
      verifyAndEnter(state.token, false).then((ok) => { if (!ok) showLogin(''); });
    } else {
      showLogin('');
    }
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();
})();
