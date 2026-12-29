# StreamDock

A **SnapTube-style** video-downloader app UI, shipped two ways from one codebase:

1. **`design/app/index.html`** — the standalone interactive UI (open it in any browser).
2. **`android/`** — a minimal native shell that packages that UI as an installable APK.

> UI prototype only: no backend, no real downloads. The APK bundles the UI inside the
> app, runs fully offline and asks for no permissions.

## Repository layout

```
design/
  app/index.template.html   markup shell
  app/style.css             design system / styles
  app/app.js                UI logic (offline data, navigation, states)
  app/index.html            BUILT single-file app (do not edit by hand)
  build.py                  inlines style.css + app.js into index.html
  img01_home.png … img10_settings.png, streamdock_design_sheet.png
android/                    Android project (Java, no external dependencies)
.github/workflows/android.yml   CI: builds the debug APK and uploads it as an artifact
```

## Build the standalone UI

```bash
python3 design/build.py          # regenerates design/app/index.html
```

Then open `design/app/index.html` directly, or serve the folder:

```bash
cd design/app && python3 -m http.server 8080   # http://localhost:8080
```

## Build the APK

Local (needs JDK 17 + Android SDK + Gradle 8.7+):

```bash
python3 design/build.py
gradle -p android assembleDebug
# → android/app/build/outputs/apk/debug/app-debug.apk
```

Or let CI do it: every push touching `design/app/**` or `android/**` runs
`.github/workflows/android.yml`. Open the run → **Artifacts** →
`streamdock-debug-apk`, unzip, install `app-debug.apk` (allow "install from unknown
sources"). You can also trigger it manually from the Actions tab
(*Build Android APK* → *Run workflow*).

The build task automatically copies `design/app/index.html` into the APK assets, so
the app and the prototype can never drift apart.

## Fixes in this revision

**App crashed on launch / "StreamDock keeps stopping"**

- The screen is now a small, defensive shell: every entry point is wrapped in
  `try/catch` and failures show an in-app **Reload** card instead of killing the
  process.
- `onRenderProcessGone` is handled — a WebView renderer crash rebuilds the view
  instead of taking the whole app down (one of the most common Android crash causes).
- Fatal uncaught path is a recoverable screen, never a silent exit.
- `configChanges` in the manifest prevents activity recreation on rotation/resize,
  which removes a large class of state-restore crashes.
- Hardware **Back** is routed through the UI first (`window.streamdockBack()`) and
  then falls back to leaving the app, so it can no longer crash or dead-end.

**Trending stuck on "Loading trending videos…"**

- The list is served from a bundled catalogue — there is no network request that can
  hang, and the APK blocks network loads entirely.
- The loading state is now a real state machine (`idle → loading → ready/error`) with
  an **8 s timeout**, skeletons, and a retry card (`Try again`), plus automatic retry
  when the app regains focus or the network returns.
- A failed render turns into an error card, never a permanent spinner.

**General UI hardening**

- Every render target is null-checked and painted in isolation, so one missing node
  can't blank the whole page.
- `window.onerror` / `unhandledrejection` are logged instead of silently breaking the
  screen; boot failure shows a Reload screen.
- App mode (no fake phone frame, hidden fake status bar, safe-area padding) is picked
  up automatically when running inside the APK.
- Tapping a video now fills the detail screen with that video's title/channel/views.
- Bottom-nav highlight stays in sync with the visible screen, `Math.random()` jitter
  removed from renders.
