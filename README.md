# StreamDock — Android Downloader

![Reference design](download.png)

`download.png` ডিজাইনটা হুবহু কপি করে বানানো একটি Android ডাউনলোডার অ্যাপ।
সাদা ব্যাকগ্রাউন্ড, উপরে সার্চ বার, তার নিচে YouTube / Facebook / Instagram /
TikTok / Twitter প্ল্যাটফর্ম চিপস, মাঝখানে "Trending Now" গ্রিড (২ কলাম,
thumbnail + duration badge + লাল ডাউনলোড বাটন), আর নিচে বড় লাল ডাউনলোড
বাটনসহ বটম নেভিগেশন — সবকিছুই ডিজাইন অনুযায়ী।

APK **GitHub Actions**-এ বিল্ড হয়; কোড push করলেই অটোমেটিক বিল্ড শুরু হয়।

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

## Startup crash ঠিক করা হয়েছে (v1.0.1)

আগের বিল্ডে ফোনে আইকনে ট্যাপ করার সাথে সাথেই অ্যাপটা বন্ধ হয়ে যেত। কারণ ছিল
শুরুতে (main thread-এ) **পুরো Python interpreter + yt-dlp** চালু করা — পুরনো
Android 8/9 ফোনে এতে কয়েক দশক সেকেন্ড লাগে, ফলে Android অ্যাপটাকে মেরে ফেলে।

এখন:

- Python engine আর app শুরুর সময় চালু হয় না — প্রথম স্ক্রিন আঁকা হয়ে যাওয়ার
  **পরে ব্যাকগ্রাউন্ড থ্রেডে** চালু হয়, আর দরকার হলে প্রথম ব্যবহারের সময়।
- `Armeabi-v7a` (৩২-বিট) সহ ৩টি ABI — পুরনো Android 8/9 ফোনেও ইনস্টল ও চলবে।
- `CrashGuard` — কোনো কারণে ক্র্যাশ হলে crash details ফাইলে সেভ হয়, আর পরেরবার
  অ্যাপটা বন্ধ না হয়ে **safe mode**-এ খোলে: পুরো error report স্ক্রিনে দেখা যায়
  এবং "বিস্তারিত কপি করুন" বাটনে কপি করা যায়।
- Release build-এ R8 minification বন্ধ — পুরনো ROM-এ R8-জনিত
  `NoSuchMethodError` ধরনের ক্র্যাশ এড়াতে।

- Android 8/9-এ ডাউনলোডের আগে `WRITE_EXTERNAL_STORAGE` runtime permission চাওয়া হয়
  (আগে এটা না চাওয়ায় ওই ফোনগুলোতে save ব্যর্থ হতো)।
- Android 10–13-এ foreground service টাইপ ব্যবহারে যে `IllegalArgumentException`
  হতো সেটাও ঠিক করা হয়েছে (type এখন শুধু Android 14+ এ পাঠানো হয়)।

> অ্যাপ যদি এখনো না খোলে: সেটা আবার চালু করুন — safe mode স্ক্রিনে যে লেখা
> আসবে, সেটা কপি করে পাঠালে ঠিক কোন জায়গায় সমস্যা তা ধরা যাবে।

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
```

## লাইসেন্স ও credits

StreamDock free & open source।
Video extraction: NewPipeExtractor (GPL-3.0, YouTube) · yt-dlp 2025.12.8 (Python, Unlicense) via Chaquopy (MIT) · Cobalt fallback:
Cobalt contributors (AGPL-3.0) · অনুগ্রহ করে শুধু নিজের বা free-to-share
কনটেন্ট ডাউনলোড করুন।
