# StreamDock

A **SnapTube-style** video-downloader app UI. This repository currently holds the
**design prototype** (UI only — no backend, no real downloads).

## What's inside

- `design/app/` — interactive **HTML / CSS / JS** prototype (SnapTube visual style).
  Open `index.html` directly in a browser, or serve the folder:

  ```bash
  cd design/app
  python3 -m http.server 8080
  # then open http://localhost:8080
  ```

  Covered screens: Home / Discover, Trending, Search, Video & Download,
  Download Manager, Library (My Files), Music Mode, Platforms, Subscriptions,
  Favorites, Status Saver, Profile, Settings.

- `design/streamdock_design_sheet.png` — all **10 screen concepts in one sheet**.
- `design/img01_home.png` … `design/img10_settings.png` — individual concept screens.
- `design/make_sheet.py` — script that composites the 10 concepts into the sheet.

> Pure design deliverable. The APK build comes later.
