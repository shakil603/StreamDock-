/* StreamDock — crash-proof demo app
   Design goals:
   1. No network calls on startup -> cannot crash on network failure.
   2. All data is local -> instant load, no infinite spinner.
   3. Every storage access is wrapped in try/catch.
   4. A global error handler keeps the app alive and shows a toast
      instead of a blank screen / "keeps stopping" crash. */
'use strict';

/* ================= DATA ================= */
var PLATFORMS = [
  { id: 'all',       name: 'All',       color: '#FF3D00' },
  { id: 'youtube',   name: 'YouTube',   color: '#FF0000' },
  { id: 'facebook',  name: 'Facebook',  color: '#1877F2' },
  { id: 'instagram', name: 'Instagram', color: '#E1306C' },
  { id: 'tiktok',    name: 'TikTok',    color: '#000000' },
  { id: 'twitter',   name: 'Twitter',   color: '#1DA1F2' }
];

var VIDEOS = [
  { id: 'v1',  title: '4K Tropical Paradise | Relaxing Beach Video with Nature Sounds', channel: 'Nature Relaxation', platform: 'youtube',   views: 2300000, viewsLabel: '2.3M views', age: '3 days ago',  duration: '10:28', thumb: 'assets/thumbs/beach.jpg',   sizeMB: 84 },
  { id: 'v2',  title: 'Cyberpunk 2077 – Night City Live Walkthrough',                   channel: 'Gaming Realm',      platform: 'youtube',   views: 1800000, viewsLabel: '1.8M views', age: '5 days ago',  duration: '8:16',  thumb: 'assets/thumbs/car.jpg',     sizeMB: 62 },
  { id: 'v3',  title: 'Creamy Garlic Parmesan Pasta Recipe',                            channel: 'Tasty Bites',       platform: 'youtube',   views: 1200000, viewsLabel: '1.2M views', age: '1 week ago',  duration: '6:45',  thumb: 'assets/thumbs/pasta.jpg',   sizeMB: 45 },
  { id: 'v4',  title: 'The Universe Explained: From Big Bang to Black Holes',           channel: 'Cosmic Minds',      platform: 'youtube',   views: 3700000, viewsLabel: '3.7M views', age: '1 week ago',  duration: '11:07', thumb: 'assets/thumbs/earth.jpg',   sizeMB: 91 },
  { id: 'v5',  title: '10-Minute Full Body Workout at Home',                            channel: 'FitLife',           platform: 'youtube',   views: 2600000, viewsLabel: '2.6M views', age: '2 weeks ago', duration: '9:23',  thumb: 'assets/thumbs/workout.jpg', sizeMB: 58 },
  { id: 'v6',  title: 'Funny Puppies Moments That Will Make You Smile',                 channel: 'Pet Paradise',      platform: 'youtube',   views: 1500000, viewsLabel: '1.5M views', age: '2 weeks ago', duration: '7:19',  thumb: 'assets/thumbs/puppy.jpg',   sizeMB: 39 },
  { id: 'v7',  title: 'Sunset Beach Drone Tour in 4K',                                  channel: 'Travel Diaries',    platform: 'facebook',  views: 980000,  viewsLabel: '980K views', age: '4 days ago',  duration: '12:04', thumb: 'assets/thumbs/beach.jpg',   sizeMB: 96 },
  { id: 'v8',  title: 'Neon Nights: City Drive at Midnight',                            channel: 'Night Drive',       platform: 'instagram', views: 760000,  viewsLabel: '760K views', age: '6 days ago',  duration: '5:32',  thumb: 'assets/thumbs/car.jpg',     sizeMB: 34 },
  { id: 'v9',  title: '15-Minute Creamy Pasta Anyone Can Make',                         channel: 'Tasty Bites',       platform: 'tiktok',    views: 2100000, viewsLabel: '2.1M views', age: '2 days ago',  duration: '3:48',  thumb: 'assets/thumbs/pasta.jpg',   sizeMB: 22 },
  { id: 'v10', title: 'What NASA Found Beyond the Stars',                               channel: 'Cosmic Minds',      platform: 'twitter',   views: 640000,  viewsLabel: '640K views', age: '1 week ago',  duration: '14:20', thumb: 'assets/thumbs/earth.jpg',   sizeMB: 110 },
  { id: 'v11', title: 'Morning Dumbbell Routine for Beginners',                         channel: 'FitLife',           platform: 'facebook',  views: 430000,  viewsLabel: '430K views', age: '3 weeks ago', duration: '8:57',  thumb: 'assets/thumbs/workout.jpg', sizeMB: 51 },
  { id: 'v12', title: 'Golden Retriever Puppies First Day Home',                        channel: 'Pet Paradise',      platform: 'instagram', views: 1750000, viewsLabel: '1.7M views', age: '5 days ago',  duration: '4:15',  thumb: 'assets/thumbs/puppy.jpg',   sizeMB: 28 }
];

/* ================= SAFE STORAGE ================= */
function storeGet(key, fallback) {
  try {
    var raw = window.localStorage.getItem(key);
    if (raw === null || raw === undefined) return fallback;
    return JSON.parse(raw);
  } catch (e) { return fallback; }
}
function storeSet(key, value) {
  try { window.localStorage.setItem(key, JSON.stringify(value)); }
  catch (e) { /* storage full / private mode — app keeps running */ }
}

/* ================= STATE ================= */
var state = {
  tab: 'home',
  query: '',
  platform: 'all',
  downloads: storeGet('sd_downloads', []),
  settings: storeGet('sd_settings', { dark: false, quality: '720p' }),
  activeDownloads: {} // id -> { progress, timer }
};

/* ================= HELPERS ================= */
function $(sel) { return document.querySelector(sel); }
function $$(sel) { return Array.prototype.slice.call(document.querySelectorAll(sel)); }

function esc(s) {
  return String(s == null ? '' : s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

function platformById(id) {
  for (var i = 0; i < PLATFORMS.length; i++) if (PLATFORMS[i].id === id) return PLATFORMS[i];
  return PLATFORMS[1];
}

function platformIcon(id) {
  switch (id) {
    case 'youtube':
      return '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M22 12s0-3.3-.4-4.8c-.2-.9-.9-1.6-1.8-1.8C18.2 5 12 5 12 5s-6.2 0-7.8.4c-.9.2-1.6.9-1.8 1.8C2 8.7 2 12 2 12s0 3.3.4 4.8c.2.9.9 1.6 1.8 1.8C5.8 19 12 19 12 19s6.2 0 7.8-.4c.9-.2 1.6-.9 1.8-1.8.4-1.5.4-4.8.4-4.8zM10 15.5v-7l6 3.5-6 3.5z"/></svg>';
    case 'facebook':
      return '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M13.5 21v-7h2.4l.4-3h-2.8V9.1c0-.9.3-1.5 1.6-1.5h1.3V4.9c-.3 0-1.1-.1-2-.1-2 0-3.4 1.2-3.4 3.5V11H8.5v3H11v7h2.5z"/></svg>';
    case 'instagram':
      return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="3" y="3" width="18" height="18" rx="5"/><circle cx="12" cy="12" r="4"/><circle cx="17.2" cy="6.8" r="1.1" fill="currentColor" stroke="none"/></svg>';
    case 'tiktok':
      return '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M16.5 3c.4 2.3 1.9 3.8 4.2 4v3c-1.6 0-3-.5-4.2-1.4v6.1c0 3.4-2.4 5.8-5.6 5.8A5.4 5.4 0 015.5 15c0-3.1 2.5-5.4 5.7-5.2v3.1c-1.4-.3-2.7.7-2.7 2.1 0 1.3 1 2.3 2.3 2.3 1.5 0 2.6-1.1 2.6-2.9V3h3.1z"/></svg>';
    case 'twitter':
      return '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M17.8 4h2.7l-6 6.8L21.5 20h-5.5l-4.3-5.6L6.7 20H4l6.4-7.3L3.7 4h5.6l3.9 5.1L17.8 4zm-1 14.3h1.5L8.6 5.6H7l9.8 12.7z"/></svg>';
    default:
      return '<svg viewBox="0 0 24 24" fill="currentColor"><circle cx="12" cy="12" r="9"/></svg>';
  }
}

function detectPlatform(url) {
  var u = String(url || '').toLowerCase();
  if (u.indexOf('youtube.com') !== -1 || u.indexOf('youtu.be') !== -1) return 'youtube';
  if (u.indexOf('facebook.com') !== -1 || u.indexOf('fb.watch') !== -1 || u.indexOf('fb.com') !== -1) return 'facebook';
  if (u.indexOf('instagram.com') !== -1) return 'instagram';
  if (u.indexOf('tiktok.com') !== -1) return 'tiktok';
  if (u.indexOf('twitter.com') !== -1 || u.indexOf('x.com') !== -1) return 'twitter';
  return null;
}

function formatMB(mb) {
  if (mb >= 1024) return (mb / 1024).toFixed(1) + ' GB';
  return Math.round(mb) + ' MB';
}

function findVideo(id) {
  for (var i = 0; i < VIDEOS.length; i++) if (VIDEOS[i].id === id) return VIDEOS[i];
  return null;
}
function isDownloaded(id) {
  for (var i = 0; i < state.downloads.length; i++) if (state.downloads[i].id === id) return true;
  return false;
}

/* ================= TOAST ================= */
function toast(msg, kind) {
  var box = $('#toasts');
  if (!box) return;
  var el = document.createElement('div');
  el.className = 'toast' + (kind ? ' ' + kind : '');
  el.textContent = msg;
  box.appendChild(el);
  setTimeout(function () {
    el.classList.add('out');
    setTimeout(function () { if (el.parentNode) el.parentNode.removeChild(el); }, 350);
  }, 2600);
}

/* Global safety net: never let a single error kill the app. */
window.addEventListener('error', function () {
  try { toast('Something went wrong, but StreamDock is still running.', 'error'); } catch (e) {}
});

/* ================= FILTERING ================= */
function filteredVideos() {
  var q = state.query.trim().toLowerCase();
  return VIDEOS.filter(function (v) {
    var okPlatform = state.platform === 'all' || v.platform === state.platform;
    if (!okPlatform) return false;
    if (!q) return true;
    return v.title.toLowerCase().indexOf(q) !== -1 ||
           v.channel.toLowerCase().indexOf(q) !== -1 ||
           platformById(v.platform).name.toLowerCase().indexOf(q) !== -1;
  });
}

/* ================= RENDER: CHIPS ================= */
function renderChips(containerId) {
  var box = document.getElementById(containerId);
  if (!box) return;
  box.innerHTML = PLATFORMS.map(function (p) {
    var active = state.platform === p.id ? ' active' : '';
    var icon = p.id === 'all'
      ? '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"/></svg>'
      : platformIcon(p.id);
    return '<button class="chip' + active + '" data-platform="' + p.id + '">' + icon + '<span>' + esc(p.name) + '</span></button>';
  }).join('');
  $$('#' + containerId + ' .chip').forEach(function (chip) {
    chip.addEventListener('click', function () {
      state.platform = chip.getAttribute('data-platform');
      renderChips('platformChips');
      renderChips('trendingChips');
      renderHome();
      renderTrending();
    });
  });
}

/* ================= RENDER: HOME GRID ================= */
function dlButtonHTML(v) {
  if (state.activeDownloads[v.id]) {
    var p = state.activeDownloads[v.id].progress;
    return '<div style="flex:1"><div class="dl-progress"><div data-progress-for="' + v.id + '" style="width:' + p + '%"></div></div>' +
           '<div class="dl-pct" data-pct-for="' + v.id + '">' + p + '%</div></div>';
  }
  if (isDownloaded(v.id)) {
    return '<button class="dl-btn done" data-dl="' + v.id + '"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"><path d="M4 12.5l5 5L20 6.5"/></svg>Saved</button>';
  }
  return '<button class="dl-btn" data-dl="' + v.id + '"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3v11"/><path d="M7 10l5 5 5-5"/><path d="M4 20h16"/></svg>Download</button>';
}

function cardHTML(v) {
  var p = platformById(v.platform);
  return '<article class="card">' +
    '<div class="card-thumb"><img src="' + esc(v.thumb) + '" alt="" loading="lazy" onerror="this.style.display=\'none\'">' +
    '<span class="duration-badge">' + esc(v.duration) + '</span></div>' +
    '<div class="card-body">' +
      '<h3 class="card-title">' + esc(v.title) + '</h3>' +
      '<div class="card-meta"><span class="pdot" style="background:' + p.color + '">' + platformIcon(v.platform) + '</span><span>' + esc(v.channel) + '</span></div>' +
      '<div class="card-views">' + esc(v.viewsLabel) + ' • ' + esc(v.age) + '</div>' +
      '<div class="card-foot">' + dlButtonHTML(v) + '</div>' +
    '</div></article>';
}

function renderHome() {
  var grid = $('#homeGrid');
  var list = filteredVideos();
  if (!grid) return;
  grid.innerHTML = list.map(cardHTML).join('');
  $('#homeEmpty').classList.toggle('hidden', list.length > 0);
  bindDownloadButtons(grid);
}

/* ================= RENDER: TRENDING ================= */
function renderTrending() {
  var box = $('#trendingList');
  if (!box) return;
  var list = filteredVideos().slice().sort(function (a, b) { return b.views - a.views; });
  $('#trendingCount').textContent = list.length + (list.length === 1 ? ' video' : ' videos');
  box.innerHTML = list.map(function (v, i) {
    var p = platformById(v.platform);
    return '<div class="row-card">' +
      '<span class="rank">' + (i + 1) + '</span>' +
      '<div class="row-thumb"><img src="' + esc(v.thumb) + '" alt="" loading="lazy" onerror="this.style.display=\'none\'">' +
      '<span class="duration-badge">' + esc(v.duration) + '</span></div>' +
      '<div class="row-info">' +
        '<h3 class="row-title">' + esc(v.title) + '</h3>' +
        '<div class="row-meta">' + esc(p.name) + ' • ' + esc(v.channel) + '</div>' +
        '<div class="row-meta">' + esc(v.viewsLabel) + ' • ' + esc(v.age) + '</div>' +
      '</div>' +
      '<div class="row-actions">' + dlButtonHTML(v) + '</div>' +
    '</div>';
  }).join('');
  $('#trendingEmpty').classList.toggle('hidden', list.length > 0);
  bindDownloadButtons(box);
}

/* ================= RENDER: LIBRARY ================= */
function renderLibrary() {
  var box = $('#libraryList');
  if (!box) return;
  var totalMB = state.downloads.reduce(function (s, d) { return s + (d.sizeMB || 0); }, 0);
  $('#storageValue').textContent = formatMB(totalMB);
  var quota = 2048; // 2 GB demo quota
  $('#storageFill').style.width = Math.min(100, (totalMB / quota) * 100) + '%';
  $('#librarySize').textContent = state.downloads.length + (state.downloads.length === 1 ? ' item' : ' items');

  box.innerHTML = state.downloads.map(function (d) {
    var p = platformById(d.platform);
    return '<div class="row-card">' +
      '<div class="row-thumb"><img src="' + esc(d.thumb) + '" alt="" loading="lazy" onerror="this.style.display=\'none\'">' +
      '<span class="duration-badge">' + esc(d.duration) + '</span></div>' +
      '<div class="row-info">' +
        '<h3 class="row-title">' + esc(d.title) + '</h3>' +
        '<div class="row-meta">' + esc(p.name) + ' • ' + esc(d.quality || '720p') + ' • ' + formatMB(d.sizeMB || 0) + '</div>' +
        '<div class="row-meta">Saved ' + esc(d.savedAt || '') + '</div>' +
      '</div>' +
      '<div class="row-actions">' +
        '<button class="icon-btn gray" data-share="' + esc(d.id) + '" aria-label="Share"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><circle cx="18" cy="5" r="3"/><circle cx="6" cy="12" r="3"/><circle cx="18" cy="19" r="3"/><path d="M8.6 10.6l6.8-4.2M8.6 13.4l6.8 4.2"/></svg></button>' +
        '<button class="icon-btn" data-remove="' + esc(d.id) + '" aria-label="Delete"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M4 7h16M9 7V5h6v2M6 7l1 13h10l1-13M10 11v6M14 11v6"/></svg></button>' +
      '</div>' +
    '</div>';
  }).join('');

  $('#libraryEmpty').classList.toggle('hidden', state.downloads.length > 0);
  bindDownloadButtons(box);

  $$('#libraryList [data-remove]').forEach(function (btn) {
    btn.addEventListener('click', function () {
      var id = btn.getAttribute('data-remove');
      state.downloads = state.downloads.filter(function (d) { return d.id !== id; });
      storeSet('sd_downloads', state.downloads);
      renderLibrary(); renderHome(); renderTrending(); renderMe();
      toast('Removed from library.', 'success');
    });
  });
  $$('#libraryList [data-share]').forEach(function (btn) {
    btn.addEventListener('click', function () {
      var id = btn.getAttribute('data-share');
      var d = null;
      state.downloads.forEach(function (x) { if (x.id === id) d = x; });
      var text = d ? d.title : 'StreamDock video';
      if (navigator.share) {
        navigator.share({ title: 'StreamDock', text: text }).catch(function () {});
      } else if (navigator.clipboard) {
        navigator.clipboard.writeText(text).then(function () { toast('Title copied to clipboard.', 'success'); }, function () { toast('Could not copy.', 'error'); });
      } else {
        toast('Sharing is not available on this device.', 'error');
      }
    });
  });
}

/* ================= RENDER: ME ================= */
function renderMe() {
  var totalMB = state.downloads.reduce(function (s, d) { return s + (d.sizeMB || 0); }, 0);
  var platforms = {};
  state.downloads.forEach(function (d) { platforms[d.platform] = true; });
  var el;
  if ((el = $('#statDownloads'))) el.textContent = state.downloads.length;
  if ((el = $('#statSize'))) el.textContent = formatMB(totalMB);
  if ((el = $('#statPlatforms'))) el.textContent = Object.keys(platforms).length;
  var toggle = $('#darkModeToggle');
  if (toggle) toggle.checked = !!state.settings.dark;
  var sel = $('#qualitySelect');
  if (sel) sel.value = state.settings.quality || '720p';
}

/* ================= DOWNLOADS (simulated, crash-safe) ================= */
function startDownload(video) {
  if (!video) return;
  if (isDownloaded(video.id)) { toast('Already in your library.', 'success'); return; }
  if (state.activeDownloads[video.id]) return;

  var entry = { progress: 0, timer: null };
  state.activeDownloads[video.id] = entry;
  renderHome(); renderTrending();

  entry.timer = setInterval(function () {
    entry.progress += 4 + Math.random() * 9;
    if (entry.progress >= 100) {
      clearInterval(entry.timer);
      delete state.activeDownloads[video.id];
      var now = new Date();
      var saved = {
        id: video.id,
        title: video.title,
        platform: video.platform,
        thumb: video.thumb,
        duration: video.duration,
        sizeMB: video.sizeMB,
        quality: state.settings.quality || '720p',
        savedAt: now.toLocaleDateString() + ' ' + now.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
      };
      state.downloads.unshift(saved);
      storeSet('sd_downloads', state.downloads);
      renderHome(); renderTrending(); renderLibrary(); renderMe();
      toast('Downloaded: ' + video.title.slice(0, 42) + (video.title.length > 42 ? '…' : ''), 'success');
    } else {
      // Patch only this card's progress bar — no full re-render, no focus loss.
      $$('[data-progress-for="' + video.id + '"]').forEach(function (bar) { bar.style.width = entry.progress + '%'; });
      $$('[data-pct-for="' + video.id + '"]').forEach(function (pct) { pct.textContent = Math.floor(entry.progress) + '%'; });
    }
  }, 140);
}

function bindDownloadButtons(scope) {
  if (!scope) return;
  $$('[data-dl]', scope).forEach(function (btn) {
    if (btn.dataset.bound) return;
    btn.dataset.bound = '1';
    btn.addEventListener('click', function () {
      var v = findVideo(btn.getAttribute('data-dl'));
      if (v) startDownload(v);
    });
  });
}

/* ================= TABS ================= */
function switchTab(tab) {
  state.tab = tab;
  $$('.nav-item').forEach(function (n) {
    n.classList.toggle('active', n.getAttribute('data-tab') === tab);
  });
  ['home', 'trending', 'library', 'me'].forEach(function (t) {
    var page = document.getElementById('page-' + t);
    if (page) page.classList.toggle('hidden', t !== tab);
  });
  // Search bar only makes sense on Home / Trending
  $('#topbar').style.display = (tab === 'home' || tab === 'trending') ? '' : 'none';
  window.scrollTo(0, 0);
}

/* ================= SHEET (paste link) ================= */
function openSheet() {
  $('#sheetBackdrop').classList.remove('hidden');
  $('#linkError').classList.add('hidden');
  setTimeout(function () { var i = $('#linkInput'); if (i) i.focus(); }, 80);
}
function closeSheet() {
  $('#sheetBackdrop').classList.add('hidden');
  var i = $('#linkInput');
  if (i) i.value = '';
}

function handleLinkDownload() {
  var input = $('#linkInput');
  var url = (input.value || '').trim();
  var platform = detectPlatform(url);
  if (!url || !platform) {
    $('#linkError').classList.remove('hidden');
    return;
  }
  var p = platformById(platform);
  // Create a library entry from the pasted link (demo: no real fetching).
  var id = 'link-' + Date.now().toString(36);
  var thumbPool = ['assets/thumbs/beach.jpg', 'assets/thumbs/car.jpg', 'assets/thumbs/pasta.jpg', 'assets/thumbs/earth.jpg', 'assets/thumbs/workout.jpg', 'assets/thumbs/puppy.jpg'];
  var now = new Date();
  var entry = {
    id: id,
    title: p.name + ' video from link',
    platform: platform,
    thumb: thumbPool[Math.floor(Math.random() * thumbPool.length)],
    duration: '0:00',
    sizeMB: 10 + Math.floor(Math.random() * 60),
    quality: state.settings.quality || '720p',
    savedAt: now.toLocaleDateString() + ' ' + now.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
    url: url
  };
  state.downloads.unshift(entry);
  storeSet('sd_downloads', state.downloads);
  closeSheet();
  renderLibrary(); renderMe();
  toast('Saved to library (' + p.name + ').', 'success');
  switchTab('library');
}

/* ================= INIT ================= */
function init() {
  // Theme
  document.documentElement.setAttribute('data-theme', state.settings.dark ? 'dark' : 'light');

  // Brief skeleton that ALWAYS resolves (fixes the old infinite "Loading…" screen)
  var grid = $('#homeGrid');
  if (grid) {
    grid.innerHTML = '<div class="skeleton-grid">' +
      '<div class="skel pulse"><div class="skel-thumb"></div><div class="skel-line"></div><div class="skel-line short"></div></div>' +
      '<div class="skel pulse"><div class="skel-thumb"></div><div class="skel-line"></div><div class="skel-line short"></div></div>' +
      '<div class="skel pulse"><div class="skel-thumb"></div><div class="skel-line"></div><div class="skel-line short"></div></div>' +
      '<div class="skel pulse"><div class="skel-thumb"></div><div class="skel-line"></div><div class="skel-line short"></div></div>' +
      '</div>';
  }

  renderChips('platformChips');
  renderChips('trendingChips');
  renderLibrary();
  renderMe();

  setTimeout(function () {
    renderHome();
    renderTrending();
  }, 500);

  // Search
  var searchInput = $('#searchInput');
  var searchClear = $('#searchClear');
  if (searchInput) {
    searchInput.addEventListener('input', function () {
      state.query = searchInput.value;
      searchClear.classList.toggle('hidden', !state.query);
      renderHome(); renderTrending();
    });
  }
  if (searchClear) {
    searchClear.addEventListener('click', function () {
      searchInput.value = '';
      state.query = '';
      searchClear.classList.add('hidden');
      renderHome(); renderTrending();
      searchInput.focus();
    });
  }

  // Nav
  $$('.nav-item').forEach(function (n) {
    n.addEventListener('click', function () { switchTab(n.getAttribute('data-tab')); });
  });
  var seeAll = $('#seeAllBtn');
  if (seeAll) seeAll.addEventListener('click', function () { switchTab('trending'); });

  // FAB + sheet
  var fab = $('#fabBtn');
  if (fab) fab.addEventListener('click', openSheet);
  var backdrop = $('#sheetBackdrop');
  if (backdrop) backdrop.addEventListener('click', function (e) { if (e.target === backdrop) closeSheet(); });
  var cancel = $('#sheetCancel');
  if (cancel) cancel.addEventListener('click', closeSheet);
  var dl = $('#sheetDownload');
  if (dl) dl.addEventListener('click', handleLinkDownload);
  var linkInput = $('#linkInput');
  if (linkInput) linkInput.addEventListener('keydown', function (e) { if (e.key === 'Enter') handleLinkDownload(); });
  document.addEventListener('keydown', function (e) { if (e.key === 'Escape') closeSheet(); });

  // Settings
  var darkToggle = $('#darkModeToggle');
  if (darkToggle) darkToggle.addEventListener('change', function () {
    state.settings.dark = darkToggle.checked;
    storeSet('sd_settings', state.settings);
    document.documentElement.setAttribute('data-theme', state.settings.dark ? 'dark' : 'light');
  });
  var quality = $('#qualitySelect');
  if (quality) quality.addEventListener('change', function () {
    state.settings.quality = quality.value;
    storeSet('sd_settings', state.settings);
    toast('Quality set to ' + quality.value + '.', 'success');
  });
  var clearBtn = $('#clearCacheBtn');
  if (clearBtn) clearBtn.addEventListener('click', function () {
    state.downloads = [];
    storeSet('sd_downloads', state.downloads);
    renderLibrary(); renderHome(); renderTrending(); renderMe();
    toast('All downloads cleared.', 'success');
  });

  switchTab('home');
}

if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', init);
} else {
  init();
}
