/* =========================================================
   StreamDock — UI logic
   Offline-first: no network calls, no external resources.
   Everything is guarded so a single failure can never blank
   the screen (the "StreamDock keeps stopping" class of bug).
   ========================================================= */
(function () {
  "use strict";

  var $ = function (s, r) { return (r || document).querySelector(s); };
  var $$ = function (s, r) { return Array.prototype.slice.call((r || document).querySelectorAll(s)); };

  /* ---------------- data (bundled catalogue — no network) ---------------- */
  var videos = [
    { t: "Lo-Fi Beats · 24/7 Study & Chill Music", s: "Chillhop Music · 2.1M views", g: "g1", d: "3:12:04",
      views: "2.1M views", ch: "Chillhop Music", age: "3 days ago" },
    { t: "Top 50 EDM Festival Anthems 2024", s: "ProEDM · 880K views", g: "g2", d: "1:48:22",
      views: "880K views", ch: "ProEDM", age: "1 week ago" },
    { t: "iPhone 16 Pro — Full Review & Camera Test", s: "TechZone · 1.4M views", g: "g3", d: "18:35",
      views: "1.4M views", ch: "TechZone", age: "2 days ago" },
    { t: "How I Edit My Videos (Complete Workflow)", s: "CreatorLab · 640K views", g: "g4", d: "24:10",
      views: "640K views", ch: "CreatorLab", age: "5 days ago" },
    { t: "Cinematic B-Roll Pack Free Download", s: "FilmmakerPro · 320K views", g: "g5", d: "12:02",
      views: "320K views", ch: "FilmmakerPro", age: "4 days ago" },
    { t: "Relaxing Piano Jazz for Work & Focus", s: "JazzLounge · 510K views", g: "g6", d: "2:05:50",
      views: "510K views", ch: "JazzLounge", age: "2 weeks ago" },
    { t: "Travel Vlog · Kyoto in 4K 60fps", s: "Wanderlust · 900K views", g: "g7", d: "15:44",
      views: "900K views", ch: "Wanderlust", age: "6 days ago" },
    { t: "ASMR Tapping & Triggers (No Talking)", s: "CalmSounds · 1.1M views", g: "g8", d: "42:18",
      views: "1.1M views", ch: "CalmSounds", age: "3 weeks ago" }
  ];

  var songs = [
    { t: "Midnight City", s: "M83 · Synthwave", g: "g3" },
    { t: "Sunflower", s: "Post Malone · Pop", g: "g2" },
    { t: "Weightless", s: "Marconi Union · Ambient", g: "g1" },
    { t: "Night Owl", s: "Galimatias · Chill", g: "g6" },
    { t: "Faded", s: "Alan Walker · EDM", g: "g5" },
    { t: "Ocean Eyes", s: "Billie Eilish · Pop", g: "g7" }
  ];

  var platforms = [
    { n: "YouTube", c: "#FF0000", ic: "YT" },
    { n: "Facebook", c: "#1877F2", ic: "f" },
    { n: "Instagram", c: "#E1306C", ic: "IG" },
    { n: "TikTok", c: "#000000", ic: "♪" },
    { n: "Twitter", c: "#1DA1F2", ic: "𝕏" },
    { n: "Vimeo", c: "#1ab7ea", ic: "V" },
    { n: "Dailymotion", c: "#0066DC", ic: "D" },
    { n: "SoundCloud", c: "#FF5500", ic: "◖" },
    { n: "Likee", c: "#FF0050", ic: "L" }
  ];

  var trending = videos.concat([
    { t: "Best Free Editing Apps for Phones (2026)", s: "MobileStudio · 760K views", g: "g5", d: "11:27",
      views: "760K views", ch: "MobileStudio", age: "2 days ago" },
    { t: "Rain Sounds for Deep Sleep · 8 Hours", s: "DreamAudio · 3.4M views", g: "g6", d: "8:00:00",
      views: "3.4M views", ch: "DreamAudio", age: "1 month ago" },
    { t: "Viral Dance Tutorial — Step by Step", s: "MoveLab · 1.2M views", g: "g7", d: "07:48",
      views: "1.2M views", ch: "MoveLab", age: "4 hours ago" },
    { t: "Football Skills Compilation 4K", s: "PitchSide · 2.7M views", g: "g3", d: "09:12",
      views: "2.7M views", ch: "PitchSide", age: "1 day ago" }
  ]);

  /* ---------------- helpers ---------------- */
  var currentScreen = "home";
  var stack = [];
  var toastTimer = null;

  function paint(id, html) {
    var el = document.getElementById(id);
    if (!el) { warn("missing #" + id); return; }
    try { el.innerHTML = html; } catch (e) { warn("render " + id + ": " + e.message); }
  }

  function warn(msg) {
    if (window.console && console.warn) console.warn("[StreamDock] " + msg);
  }

  function toast(msg) {
    try {
      var t = $("#toast");
      if (!t) return;
      t.textContent = msg;
      t.classList.add("show");
      clearTimeout(toastTimer);
      toastTimer = setTimeout(function () { t.classList.remove("show"); }, 1700);
    } catch (e) { warn("toast: " + e.message); }
  }

  /* ---------------- cards ---------------- */
  function vcard(v, i) {
    return '<div class="vcard" onclick="openVideo(' + i + ')">' +
      '<div class="vthumb ' + v.g + '">' +
        '<div class="play">▶</div>' +
        '<div class="dur">' + v.d + '</div>' +
        '<div class="dl" onclick="event.stopPropagation();download(\'1080p\')">⬇</div>' +
      '</div>' +
      '<div class="vmeta"><div class="t">' + v.t + '</div><div class="s">' + v.s + '</div></div>' +
    '</div>';
  }

  function row(v, i) {
    return '<div class="row" onclick="openVideo(' + i + ')">' +
      '<div class="rthumb ' + v.g + '">▶<div class="dur">' + (v.d || "") + '</div></div>' +
      '<div class="rinfo"><div class="t">' + v.t + '</div><div class="s">' + v.s + '</div></div>' +
      '<div class="ract" onclick="event.stopPropagation();download(\'1080p\')">⬇</div>' +
    '</div>';
  }

  /* ---------------- one-time render (never blocks, never throws) ---------------- */
  function render() {
    var subGrads = ["g1", "g2", "g3", "g4", "g5", "g6"];

    paint("homeGrid", videos.slice(0, 4).map(vcard).join(""));
    paint("homeList", videos.slice(4).map(row).join(""));
    paint("searchList", videos.map(row).join(""));
    paint("libGrid", videos.map(vcard).join(""));
    paint("favGrid", videos.slice(0, 6).map(vcard).join(""));
    paint("statusGrid", videos.slice(0, 6).map(vcard).join(""));

    paint("musicList", songs.map(function (s) {
      return '<div class="row" onclick="toast(\'Now playing: ' + s.t + '\')">' +
        '<div class="rthumb ' + s.g + '" style="border-radius:10px">🎵</div>' +
        '<div class="rinfo"><div class="t">' + s.t + '</div><div class="s">' + s.s + '</div></div>' +
        '<div class="ract">▶</div></div>';
    }).join(""));

    paint("platTiles", platforms.map(function (p) {
      return '<div class="tile" onclick="toast(\'Open ' + p.n + '\')">' +
        '<div class="ic" style="background:' + p.c + '">' + p.ic + '</div>' +
        '<div class="nm">' + p.n + '</div></div>';
    }).join(""));

    paint("subList", platforms.slice(0, 6).map(function (p, i) {
      return '<div class="row" onclick="toast(\'Open ' + p.n + '\')">' +
        '<div class="rthumb ' + subGrads[i % subGrads.length] + '">▶</div>' +
        '<div class="rinfo"><div class="t">' + p.n + ' Official</div><div class="s">New video 2h ago</div></div>' +
        '<div class="ract">🔔</div></div>';
    }).join(""));

    paint("dlActive", [
      { t: "Lo-Fi Beats · 24/7 Study Radio", p: 64, g: "g1" },
      { t: "iPhone 16 Pro — Full Review", p: 28, g: "g3" }
    ].map(function (v) {
      return '<div class="row" style="display:block">' +
        '<div style="display:flex;align-items:center;gap:12px">' +
          '<div class="rthumb ' + v.g + '">▶</div>' +
          '<div class="rinfo"><div class="t">' + v.t + '</div><div class="s">' + v.p + '% · 2.4 MB/s</div></div>' +
          '<div class="ract">⏸</div>' +
        '</div>' +
        '<div class="prog"><i style="width:' + v.p + '%"></i></div></div>';
    }).join(""));

    paint("dlDone", videos.slice(0, 3).map(function (v) {
      return '<div class="row">' +
        '<div class="rthumb ' + v.g + '">▶</div>' +
        '<div class="rinfo"><div class="t">' + v.t + '</div><div class="s">✓ Completed · 143 MB</div></div>' +
        '<div class="ract">▶</div></div>';
    }).join(""));
  }

  /* ---------------- trending: loading / ready / error, never stuck ---------------- */
  var TREND_TIMEOUT_MS = 8000;
  var trendState = "idle";
  var trendTimer = null;

  function trendLoading() {
    var status = $("#trendStatus"), body = $("#trendBody");
    if (!status || !body) return;
    body.style.display = "none";
    status.innerHTML =
      '<div class="loader"><div class="spinner"></div><div>Loading trending videos…</div></div>' +
      '<div class="grid">' + new Array(5).join('<div class="skel"></div>') + '</div>';
  }

  function trendError(reason) {
    var status = $("#trendStatus"), body = $("#trendBody");
    if (!status || !body) return;
    body.style.display = "none";
    var msg = reason === "timeout"
      ? "The request took too long. Check your connection and try again."
      : "We could not load trending videos right now. Please try again.";
    status.innerHTML =
      '<div class="errbox"><div class="ei">📡</div>' +
      '<h4>Trending unavailable</h4>' +
      '<p>' + msg + '</p>' +
      '<button class="btn-grad" onclick="retryTrending()">Try again</button></div>';
  }

  function trendReady(list) {
    var status = $("#trendStatus"), body = $("#trendBody");
    if (!status || !body) return;
    // Featured = first 6 as cards, "most downloaded" = next ones as rows.
    paint("trendGrid", list.slice(0, 6).map(vcard).join(""));
    paint("trendList", list.slice(6, 11).map(row).join(""));
    status.innerHTML = "";
    body.style.display = "";
  }

  function fetchTrending() {
    // Bundled catalogue: resolves immediately, no network dependency.
    return new Promise(function (resolve, reject) {
      setTimeout(function () {
        try {
          if (!trending || !trending.length) throw new Error("empty catalogue");
          resolve(trending.slice());
        } catch (err) { reject(err); }
      }, 220);
    });
  }

  function loadTrending(force) {
    if (trendState === "loading" && !force) return;
    trendState = "loading";
    trendLoading();
    clearTimeout(trendTimer);

    trendTimer = setTimeout(function () {
      if (trendState === "loading") {
        trendState = "error";
        trendError("timeout");
      }
    }, TREND_TIMEOUT_MS);

    fetchTrending().then(function (list) {
      clearTimeout(trendTimer);
      if (trendState !== "loading") return;
      try {
        trendReady(list);
        trendState = "ready";
      } catch (e) {
        trendState = "error";
        warn("trending render: " + e.message);
        trendError("render");
      }
    }).catch(function (err) {
      clearTimeout(trendTimer);
      trendState = "error";
      warn("trending fetch: " + (err && err.message ? err.message : err));
      trendError("fetch");
    });
  }

  /* ---------------- navigation ---------------- */
  function show(id) {
    var target = document.getElementById(id) || document.getElementById("home");
    if (!target) return;
    $$(".screen").forEach(function (s) { s.classList.remove("active"); });
    target.classList.add("active");
    try { target.scrollTop = 0; } catch (e) {}
    currentScreen = target.id;
    // keep bottom nav highlight in sync with the visible screen
    var navMap = { home: "home", trending: "trending", library: "library", me: "me" };
    if (navMap[target.id]) {
      $$(".nav-item").forEach(function (n) {
        n.classList.toggle("active", n.getAttribute("data-target") === navMap[target.id]);
      });
    }
    if (target.id === "trending" && trendState !== "ready") loadTrending();
  }

  function go(id) {
    stack.push(currentScreen || "home");
    show(id);
  }

  function back() {
    var prev = stack.pop();
    show(prev || "home");
  }

  function navTo(id, btn) {
    stack = [];
    show(id);
    if (btn && btn.classList) {
      $$(".nav-item").forEach(function (n) { n.classList.remove("active"); });
      btn.classList.add("active");
    }
  }

  function openVideo(i) {
    try {
      var v = videos[i] || trending[i] || videos[0];
      if (v) {
        var hero = $("#video .detail-hero");
        if (hero) hero.className = "detail-hero " + v.g;
        var h2 = $("#video .detail-body h2");
        if (h2) h2.textContent = v.t;
        var ch = $("#video .detail-body .ch");
        if (ch) ch.textContent = (v.ch || v.s) + (v.views ? " · " + v.views : "") + (v.age ? " · " + v.age : "");
      }
    } catch (e) { warn("openVideo: " + e.message); }
    go("video");
  }

  function download(q) {
    toast("Added to Downloads · " + q);
    go("downloads");
  }

  function toggleSw(el) { if (el) el.classList.toggle("on"); }

  function setTab(el, group) {
    $$("#" + group + " .tab").forEach(function (t) { t.classList.remove("active"); });
    if (el) el.classList.add("active");
  }

  /* ---------------- boot ---------------- */
  function boot() {
    try {
      // App mode: opened from the installed APK (?app=1, the JS bridge, or a flag).
      var appMode = /[?&]app=1/.test(location.search) ||
                    /[?&]app=1/.test(location.hash) ||
                    window.__STREAMDOCK_APP__ === true ||
                    typeof window.AndroidBridge !== "undefined";
      if (appMode) document.body.classList.add("app");

      render();
      loadTrending();

      var chips = $("#homeChips");
      if (chips) {
        chips.addEventListener("click", function (e) {
          var c = e.target.closest ? e.target.closest(".chip") : null;
          if (!c) return;
          $$("#homeChips .chip").forEach(function (x) { x.classList.remove("active"); });
          c.classList.add("active");
          toast("Platform: " + c.textContent.trim());
        });
      }
    } catch (e) {
      fatal(e);
    }
  }

  function fatal(e) {
    warn("boot failed: " + (e && e.message ? e.message : e));
    try {
      document.body.innerHTML =
        '<div class="fatal"><div style="font-size:38px">🎬</div>' +
        '<h3>StreamDock needs a quick restart</h3>' +
        '<p>Something went wrong while starting the app. Tap below to reload.</p>' +
        '<button onclick="location.reload()">Reload</button></div>';
    } catch (err) {}
  }

  /* Non-fatal error reporting: log + keep the UI alive (no blank screen / no crash). */
  window.addEventListener("error", function (e) {
    warn("runtime: " + (e && e.message ? e.message : "unknown"));
  });
  window.addEventListener("unhandledrejection", function (e) {
    warn("promise: " + (e && e.reason && e.reason.message ? e.reason.message : "unknown"));
  });

  /* Hardware back button (Android) — JS decides first, native handles the rest. */
  window.streamdockBack = function () {
    var handled = false;
    try {
      if (currentScreen && currentScreen !== "home") { back(); handled = true; }
    } catch (e) { warn("back: " + e.message); }
    try {
      if (window.AndroidBridge && typeof window.AndroidBridge.onBackHandled === "function") {
        window.AndroidBridge.onBackHandled(handled);
      }
    } catch (e) {}
    return handled;
  };

  /* Public hooks used by inline handlers in the markup. */
  window.show = show;
  window.go = go;
  window.back = back;
  window.navTo = navTo;
  window.openVideo = openVideo;
  window.download = download;
  window.toggleSw = toggleSw;
  window.setTab = setTab;
  window.toast = toast;
  window.retryTrending = function () { loadTrending(true); };

  /* Retry automatically when the app regains focus / network comes back. */
  document.addEventListener("visibilitychange", function () {
    if (!document.hidden && trendState === "error") loadTrending(true);
  });
  window.addEventListener("online", function () {
    if (trendState === "error") loadTrending(true);
  });

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", boot);
  } else {
    boot();
  }
})();
