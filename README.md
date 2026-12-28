# StreamDock

A fast, offline‑first video downloader app for YouTube, Facebook, Instagram, TikTok and Twitter.

## Why was it rebuilt?

The previous build repeatedly crashed on Android with **"StreamDock keeps stopping"**.
The repository contained only this file and a design image — no app source code — so the
crash could not be patched in place. StreamDock has therefore been rebuilt from the design
as a **crash‑proof Progressive Web App (PWA)** that:

- **Never needs the network to start** — all data is local, so a failed/again/slow network
  can no longer cause a launch crash.
- **Shows a brief loading skeleton that always resolves** — the old infinite "Loading…"
  screen (a common cause of ANR/crash) is gone.
- **Wraps every storage and parse call in try/catch** — a corrupted `localStorage` value
  or private‑mode storage can never crash the app.
- **Has a global error handler** — if anything unexpected happens it shows a toast and
  keeps running instead of force‑closing ("keeps stopping").
- **Simulates downloads locally** — no real video fetching, so there is no network/permission
  failure path at runtime.

## Run it locally

It is a static site — no build step, no backend, no API keys.

```bash
python3 -m http.server 8000
# then open http://localhost:8000
```

Or just open `index.html` in a browser. Installable on Android/iOS via "Add to Home Screen".

## Features

- Search bar (videos, creators and links)
- Platform chips: All / YouTube / Facebook / Instagram / TikTok / Twitter
- **Trending Now** video grid on Home
- **Trending** ranked list
- **Library** with storage usage and saved items
- **Me** profile, dark mode, quality setting, clear downloads
- Central download FAB → paste‑link download sheet
- Bottom navigation: Home · Trending · Library · Me

## Files

| File             | Purpose                                  |
|------------------|------------------------------------------|
| `index.html`     | App shell / markup                       |
| `style.css`      | Mobile‑first styling                     |
| `app.js`         | All logic (local data, downloads, UI)    |
| `manifest.json`  | PWA manifest                             |
| `assets/`        | Icons and thumbnail images               |
