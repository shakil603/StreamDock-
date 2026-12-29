# StreamDock — Android Downloader

![Reference design](download.png)

`download.png` ডিজাইনটা হুবহু কপি করে বানানো একটি Android ডাউনলোডার অ্যাপ।
সাদা ব্যাকগ্রাউন্ড, উপরে সার্চ বার, তার নিচে YouTube / Facebook / Instagram /
TikTok / Twitter প্ল্যাটফর্ম চিপস, মাঝখানে "Trending Now" গ্রিড (২ কলাম,
thumbnail + duration badge + লাল ডাউনলোড বাটন), আর নিচে বড় লাল ডাউনলোড
বাটনসহ বটম নেভিগেশন — সবকিছুই ডিজাইন অনুযায়ী।

APK **GitHub Actions**-এ বিল্ড হয়; কোড push করলেই অটোমেটিক বিল্ড শুরু হয়।

## সরাসরি APK ডাউনলোড (সবচেয়ে সহজ)

ফোনের ব্রাউজারে এই লিংকটা খুলুন (GitHub লগইন লাগবে না):

```text
https://github.com/shakil603/StreamDock-/releases/download/apk-latest/app-release.apk
```

ডাউনলোড হওয়া ফাইলটা খুলুন → "Unknown sources / Install unknown apps" অনুমতি দিন →
Install। প্রতিবার নতুন বিল্ড হলে একই লিংকে সর্বশেষ APK পাওয়া যাবে।

---

## APK ডাউনলোড করবেন যেভাবে (GitHub Actions)

1. এই রিপোর **Actions** ট্যাবে যান।
2. **Build Android APK** ওয়ার্কফ্লোর সর্বশেষ run-টিতে ক্লিক করুন।
3. নিচে **Artifacts** সেকশনে `StreamDock-APK` নামের ফাইলটি ডাউনলোড করুন (zip)।
4. Zip খুলে `app-release.apk` পেয়ে যাবেন — ফোনে install করুন।

> প্রথমবার install-এর সময় Android "unknown sources" অনুমতি চাইতে পারে;
> সেটা Allow করলেই হবে।

### স্থায়ী signing key (ঐচ্ছিক)

CI ডিফল্টভাবে একটি অস্থায়ী (ephemeral) key দিয়ে APK sign করে, তাই APK
install করা যাবে, কিন্তু পরের বিল্ডে update install করতে হলে আগে uninstall
লাগতে পারে। স্থায়ী key ব্যবহার করতে **Settings → Secrets and variables →
Actions**-এ এই secrets যোগ করুন:

| Secret | মান |
|---|---|
| `STREAMDOCK_KEYSTORE_BASE64` | `base64 -w0 streamdock.jks` আউটপুট |
| `STREAMDOCK_STORE_PASSWORD` | keystore password |
| `STREAMDOCK_KEY_ALIAS` | key alias |
| `STREAMDOCK_KEY_PASSWORD` | key password |

Secrets থাকলে ওয়ার্কফ্লো সেগুলো ব্যবহার করবে, না থাকলে অস্থায়ী key বানাবে।

---

## v1.0.2 — "StreamDock keeps stopping" ও Trending আটকে থাকা ঠিক

### ১. অ্যাপ ক্র্যাশ ("StreamDock keeps stopping")

আগের বিল্ডে অ্যাপ খোলার **৩ সেকেন্ড পরেই** ব্যাকগ্রাউন্ডে CPython + yt-dlp
চালু হতো (`YtDlpEngine.warmUpLater`)। কম RAM-এর ফোনে (২ GB / ৩২-বিট) এই
মেমরি স্পাইক সহ্য করতে না পেরে Android নিজেই প্রসেসটা মেরে ফেলত — লগে কোনো
Java exception নেই, শুধু বারবার "keeps stopping" ডায়ালগ।

- **Python আর অ্যাপ শুরুর সময় চালু হয় না।** শুধু যখন সত্যিই কোনো লিংক
  extract করতে yt-dlp দরকার, তখনই background thread-এ চালু হয়।
- Python চালুর আগে ফ্রি RAM চেক হয় (৩০০ MB-এর কম হলে স্কিপ করে বন্ধুত্বপূর্ণ
  error দেখায়, অ্যাপ মরে না)।
- **Trending আর yt-dlp ব্যবহার করে না** — শুধু pure-Java engine, তাই হোম স্ক্রিন
  আঁকার সময় কোনো নেটিভ/মেমরি স্পাইক নেই।
- `CrashGuard` এখন **স্ট্যাক ট্রেস ছাড়া kill হলেও** ধরে: পরেরবার অ্যাপ safe
  mode-এ খুলে ডিভাইস তথ্য + কারণ দেখায় (আগে শুধু Java exception থাকলেই হতো)।
- থাম্বনেইল লোডার (Coil) এখন মেমরি-সীমিত: ১২% memory cache, ৪৮ MB disk cache,
  16-bit (RGB_565) বিটম্যাপ — স্ক্রল করার সময় OOM কমে।

### ২. Trending-এ "Loading trending videos…" আটকে থাকা

আগে engine গুলো একটার পর একটা চেষ্টা হতো (NewPipe → yt-dlp → InnerTube →
Piped → Invidious), প্রতিটার আলাদা লম্বা timeout — ধীর/ব্লকড নেটওয়ার্কে স্পিনার
মিনিটের পর মিনিট ঘুরত, কোনো error-ও আসত না।

- সব engine এখন **সমান্তরালে** চলে, **প্রথম সফল ফলাফল** জিতে যায়
  (per-engine ৯ সেকেন্ড, মোট সর্বোচ্চ ১২ সেকেন্ড)।
- শেষ সফল feed ফোনে **ক্যাশ** হয় → অ্যাপ খোলার সাথে সাথেই কার্ড দেখায়,
  ব্যাকগ্রাউন্ডে নতুন feed আসে (কোনো লোডিং স্পিনার নেই)।
- নেটওয়ার্ক ফেল করলে ক্যাশ করা feed দেখায়; ক্যাশও না থাকলে **Retry** কার্ড
  আসে — অনন্ত স্পিনার আর কোনোভাবেই সম্ভব না (15 সেকেন্ডে হার্ড স্টপ)।

## ফিচার

- **Home** — ডিজাইনের হুবহু স্ক্রিন: সার্চ বার, প্ল্যাটফর্ম চিপস, Trending Now গ্রিড।
- **সার্চ** — YouTube-এ keyword search (Innertube backend), অথবা যেকোনো
  প্ল্যাটফর্মের লিংক paste করুন।
- **Share to StreamDock** — অন্য অ্যাপ থেকে YouTube/Facebook ইত্যাদির লিংক
  share করলেই সরাসরি StreamDock-এ ডাউনলোড অপশন খুলবে।
- **কোয়ালিটি অপশন** — With sound (360p), Video + Audio merge (720p/1080p…),
  Audio only (M4A/Opus)। Merge ফোনেই হয় (MediaMuxer), কোনো server লাগে না।
- **বড় লাল ডাউনলোড বাটন** — ক্লিপবোর্ড থেকে paste করে দ্রুত লিংক ডাউনলোড।
- **Trending tab** — ভিউ অনুযায়ী সাজানো ট্রেন্ডিং লিস্ট।
- **Library tab** — সব ডাউনলোড করা ফাইল: Play/Open, Delete।
  Video যায় `Movies/StreamDock`-এ, Audio যায় `Music/StreamDock`-এ।
- **Download progress** — foreground service + notification, progress/speed,
  cancel সুবিধাসহ।
- **Me tab** — engine status, Cobalt instance/key সেটিংস, লাইসেন্স ও credits।

## Downloader engine (সবই open-source)

| কাজ | Engine |
|---|---|
| YouTube link extraction | [**NewPipeExtractor**](https://github.com/TeamNewPipe/NewPipeExtractor) v0.26.1 — NewPipe অ্যাপের নিজস্ব open-source core (GPL-3.0); ব্যর্থ হলে yt-dlp safety-net |
| অন্যান্য platform (1000+ site) | [**yt-dlp**](https://github.com/yt-dlp/yt-dlp) 2025.12.8 (Python) — Chaquopy দিয়ে অ্যাপের ভেতরেই চলা CPython-এ |
| YouTube keyword search + trending | yt-dlp search (`ytsearch20:`) / trending extractor; ব্যর্থ হলে InnerTube (web client) fallback |
| Facebook / Instagram / TikTok / Twitter(X) ইত্যাদি | yt-dlp-এর নিজস্ব extractor (একই Python engine); ব্যর্থ হলে পেজের ভেতরে থাকা media URL খোঁজা (`og:video`, JSON-LD `contentUrl`, TikTok-এর `playAddr`, Facebook-এর `hd_src_no_r_candidate`, সরাসরি `.mp4` লিংক ইত্যাদি) |
| উপরের কোনোটা কাজ না করলে | [**Cobalt**](https://github.com/imputnet/cobalt) API fallback (AGPL-3.0) — **Me → Engine** থেকে নিজের instance URL ও API key বসানো যায় |

### জানা সীমাবদ্ধতা

- Private বা login-walled post (বিশেষ করে Instagram/Facebook) কোনো public
  extractor-ই আনতে পারে না; সেগুলোর ক্ষেত্রে Cobalt instance/key অথবা
  browser থেকে সরাসরি media link লাগতে পারে।
- Home ও Trending স্ক্রিনের সব কার্ড real data: yt-dlp trending/search
  (ব্যর্থ হলে InnerTube fallback) থেকে আসে। কোনো fixed demo content নেই।
- Cobalt-এর hosted instance (api.cobalt.tools) bot-protected; তাই নিজের
  instance host করা বা instance owner-এর key ব্যবহার করাই অফিসিয়াল উপায়।

---

## লোকালি বিল্ড

প্রয়োজন: **JDK 17**, **Android SDK 35**।

```bash
git clone https://github.com/shakil603/StreamDock-.git
cd StreamDock-

# wrapper jar রিপোতে না থাকলে একবার বানিয়ে নিন (GitHub Actions নিজে থেকেই বানায়):
# gradle wrapper --gradle-version 8.9 --distribution-type bin

./gradlew :app:assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

Release signing চাইলে প্রজেক্ট রুটে `keystore.properties` বানান:

```properties
storeFile=streamdock.jks
storePassword=your-password
keyAlias=streamdock
keyPassword=your-key-password
```

`keystore.properties` ও `*.jks` ফাইল `.gitignore`-এ আছে, ভুলেও commit করবেন না।

## প্রজেক্ট স্ট্রাকচার

```text
app/src/main/java/com/streamdock/app/
├── MainActivity.kt      # Home / Trending / BottomBar + resolve/search flow
├── Sheets.kt            # Quality options, paste-link, error & progress UI
├── LibraryMe.kt         # Library ও Me (settings) স্ক্রিন
├── Icons.kt             # Canvas দিয়ে হাতে আঁকা আইকন ও brand mark
├── Theme.kt / Models.kt # ডিজাইনের রং ও shared models
├── Engines.kt           # NewPipeExtractor (YouTube), yt-dlp engine, Innertube search,
│                        # generic extractor + Cobalt client
├── DownloadEngine.kt    # Foreground download service, MediaStore saver,
│                        # audio+video muxer (merge)
├── CrashGuard.kt        # Crash log + safe-mode detection (startup crashes)
└── StreamDockApp.kt     # Engine init (background) + Cobalt settings storage

.github/workflows/build-apk.yml   # APK বিল্ড + artifact upload

design/app/            # একই ডিজাইনের ব্রাউজার প্রোটোটাইপ (index.html)
design/build.py        # style.css + app.js → standalone index.html
```

## লাইসেন্স ও credits

StreamDock free & open source।
Video extraction: NewPipeExtractor (GPL-3.0, YouTube) · yt-dlp 2025.12.8 (Python, Unlicense) via Chaquopy (MIT) · Cobalt fallback:
Cobalt contributors (AGPL-3.0) · অনুগ্রহ করে শুধু নিজের বা free-to-share
কনটেন্ট ডাউনলোড করুন।
