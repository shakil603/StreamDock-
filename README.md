# StreamDock

A **SnapTube-style** video-downloader app UI. This repository currently holds the
**design prototype** (UI only — no backend, no real downloads).

## What's inside

- `design/app/index.html` — standalone interactive **HTML prototype** with CSS,
  JavaScript and the exact Home reference image embedded directly in the file.
  The Home screen uses transparent click areas for navigation and downloads;
  the other feature screens remain available. Open it directly in a browser; no
  additional CSS, JS or image files are required. You can also serve the folder:

  ```bash
  cd design/app
  python3 -m http.server 8080
  # then open http://localhost:8080
  ```

- `design/app/style.css` and `design/app/app.js` — the source styles and interaction
  code used to build the standalone HTML file.

Covered screens: Home / Discover, Trending, Search, Video & Download,
Download Manager, Library (My Files), Music Mode, Platforms, Subscriptions,
Favorites, Status Saver, Profile, Settings.

- `design/streamdock_design_sheet.png` — all **10 screen concepts in one sheet**.
- `design/img01_home.png` … `design/img10_settings.png` — individual concept screens.
- `design/make_sheet.py` — script that composites the 10 concepts into the sheet.

> Pure design deliverable. The APK build comes later.
