# StreamDock — Android Downloader

![Reference design](download.png)

`download.png` ডিজাইন অনুযায়ী বানানো একটি Android ডাউনলোডার অ্যাপ। সাদা
ব্যাকগ্রাউন্ড, উপরে সার্চ বার, All / YouTube / Bilibili / Facebook / Instagram /
TikTok / X / SoundCloud / Vimeo / Dailymotion / Twitch / Niconico প্ল্যাটফর্ম
চিপস এবং **All sites** তালিকা রয়েছে। yt-dlp-এর ভেতরের সব supported
site/extractor নাম অ্যাপে দেখানো যায়; বড় লাল ডাউনলোড বাটন এবং Library / Me
tabsও রয়েছে।

APK **GitHub Actions**-এ বিল্ড হয়; কোড push করলেই অটোমেটিক বিল্ড শুরু হয়।

---

## APK ডাউনলোড করবেন যেভাবে (GitHub Actions)

1. এই রিপোর **Actions** ট্যাবে যান.
2. **Build Android APK** ওয়ার্কফ্লোর সর্বশেষ successful run-টিতে ক্লিক করুন.
3. নিচে **Artifacts** সেকশনে ফোন অনুযায়ী একটি ফাইল ডাউনলোড করুন (zip):
   - `StreamDock-APK-arm64` — **সবচেয়ে ছোট; আধুনিক প্রায় সব ফোনের জন্য এটাই নিন** (2019 সালের পরের প্রায় সব ফোন, Galaxy A সিরিজসহ)।
   - `StreamDock-APK-armv7` — পুরনো 32-bit ফোনের জন্য।
   - `StreamDock-APK-universal` — নিশ্চিত না হলে এটা (সব ফোনে চলে, তবে সাইজে সবচেয়ে বড়)।
4. Zip খুলে ভিতরের APK-টা ফোনে install করুন।

> প্রথমবার install-এর সময় Android "unknown sources" অনুমতি চাইতে পারে;
> সেটা Allow করলেই হবে.

### স্থায়ী signing key (ঐচ্ছিক)

CI ডিফল্টভাবে একটি অস্থায়ী (ephemeral) key দিয়ে APK sign করে। স্থায়ী key
ব্যবহার করতে **Settings → Secrets and variables → Actions**-এ এই secrets
যোগ করুন:

| Secret | মান |
|---|---|
| `STREAMDOCK_KEYSTORE_BASE64` | `base64 -w0 streamdock.jks` আউটপুট |
| `STREAMDOCK_STORE_PASSWORD` | keystore password |
| `STREAMDOCK_KEY_ALIAS` | key alias |
| `STREAMDOCK_KEY_PASSWORD` | key password |

Secrets থাকলে ওয়ার্কফ্লো সেগুলো ব্যবহার করবে, না থাকলে অস্থায়ী key বানাবে.

---

## ফিচার

- **Home** — YouTube-স্টাইল হোম: স্টিকি সার্চ বার, All / প্ল্যাটফর্ম চিপস,
  For you / Music / Gaming / LIVE ক্যাটাগরি, বড় 16:9 ভিডিও কার্ড এবং
  NewPipe + yt-dlp থেকে আসা real মাল্টি-প্ল্যাটফর্ম ফিড (YouTube trending,
  Bilibili popular, SoundCloud, Niconico/Dailymotion search ও মাল্টি-প্ল্যাটফর্ম
  সার্চ)। কোনো ডেমি/ফেক কার্ড নেই।
- **All download sites** — **All sites** চিপ বা **Me → All download sites
  (yt-dlp list)** থেকে bundled yt-dlp-এর actual extractor তালিকা searchable
  লিস্টে দেখি (pinned release-এ ১,৭০০+ নাম)। যেকোনো supported post link paste
  করে play/download করা যায়; login/region restriction থাকলে আসল error দেখায়।
- **Open-source search engines** — **Me → Search engines** থেকে Auto (all
  engines), NewPipeExtractor, NewPipe multi-service, yt-dlp search, Invidious,
  Piped ও SearXNG বেছে নেওয়া যায়। Automatic fallback চালু থাকলে একটি engine
  ব্যর্থ/খালি হলে পরের engine চেষ্টা হয়; result-এর engine label থাকে। Public
  Invidious/Piped/SearXNG instance উপলব্ধ না বা অস্থিতিশীল হতে পারে।
- **দ্রুত ডাউনলোড ও একসাথে একাধিক ফাইল** — একসাথে ১–৪টি ফাইল (ডিফল্ট ৩)
  ডাউনলোড হয়; প্রতিটি ফাইলে সার্ভার সমর্থন করলে ১–৬টি平行的 HTTP range
  connection (ডিফল্ট ৪) ব্যবহার হয়, merging-এ ভিডিও ও অডিও একসাথে ডাউনলোড
  হয়। Me → Download speed থেকে সেটিংস বদলানো যায়। প্রতিটি ফাইলের আলাদা
  progress, cancel ও notification আছে।
- **YouTube লাইভ ভিডিও / অডিও** — লাইভ HLS/DASH ম্যানিফেস্ট (NewPipe-এর
  HLS URL অথবা yt-dlp fallback) সরাসরি Media3 ExoPlayer-এ প্লে হয়;
  LIVE ব্যাজ, Go live বাটন এবং লাইভ অডিও-মোডসহ।
- **Search** — keyword search **Me → Search engines** থেকে chosen open-source
  engine দিয়ে হয়। NewPipe-এর continuation pager থাকলে scroll করলে next page
  লোড হয়; Auto/fallback-এ NewPipe, yt-dlp, Invidious, Piped, SearXNG পর্যায়ক্রমে
  চেষ্টা হয়। YouTube লিংক resolve-এ NewPipe আগে চেষ্টা করে; কোনো stream না পেলে
  bundled **yt-dlp** fallback ব্যবহার হয় এবং detail sheet-এ engine label থাকে.
- **In-app browser** — Home-এর **Browse** button বা **Me → In-app browser** থেকে
  অ্যাপের ভেতরেই web browsing/search করা যায়। Address/search field, back,
  forward, reload ও external-open বাটন আছে। Google, Microsoft Bing,
  DuckDuckGo, Brave, Yahoo, Yandex, Ecosia, Startpage, Mojeek, Qwant, Baidu,
  NAVER, Marginalia, 4get এবং একাধিক SearXNG instance থেকে engine বেছে নেওয়া
  যায়। Google/Bing commercial service; open-source project আলাদা label-এ দেখায়.
- **আসল প্ল্যাটফর্ম আইকন** — YouTube, Bilibili, Facebook, Instagram, TikTok, X,
  SoundCloud, Vimeo, Dailymotion, Twitch ও Niconico-এর chip/card-এ letter-এর
  বদলে real vector brand glyph ব্যবহার হয়েছে (Simple Icons, CC0).
- **অন্যান্য প্ল্যাটফর্ম** — Bilibili / Facebook / Instagram / TikTok / X /
  SoundCloud / Vimeo / Dailymotion / Twitch / Niconico ও অন্য yt-dlp-supported
  site-এর লিংক paste করুন; extraction **yt-dlp (Python)** দিয়ে, Chaquopy-তে
  অ্যাপের ভেতরেই চলে. SoundCloud/PeerTube/MediaCCC/Bandcamp-এ NewPipe service-ও
  চেষ্টা হয়. YouTube-এর পাশাপাশি আলাদা platform chip আছে.
- **Share to StreamDock** — অন্য অ্যাপ থেকে লিংক share করলেই download option
  খুলবে.
- **একটি native audio/video player** — পুরনো embedded WebView player সরিয়ে
  AndroidX Media3 playback engine-এর ওপর StreamDock-এর নিজস্ব Compose controls
  (stock platform controller নয়): ভিডিও surface, আলাদা artwork/waveform-সহ
  audio screen, actual queue, seek, play/pause, ±10 সেকেন্ড, loop/shuffle,
  quality নির্বাচন, volume/brightness, speed, audio track/subtitle, sleep timer
  ও Picture-in-Picture controls. একই ExoPlayer instance-এ video/audio mode বদলায়.
  YouTube/Bilibili-সহ supported URL ও downloaded local audio/video চলে.
  Original URL আলাদা করে open করা যায়; extraction availability এবং
  DRM/login restrictions-এর ওপর playback নির্ভরশীল.
- **কোয়ালিটি অপশন** — With sound (progressive), Video + Audio merge
  (MP4/M4A), এবং Audio only। Merge ফোনেই হয় (MediaMuxer); unsupported
  merge হলে video-only ফাইল silently save করা হয় না, clear error দেখায়.
- **Download progress** — foreground service + notification, progress/speed,
  cancel সুবিধাসহ.
- **Library tab** — ডাউনলোড করা ফাইল: in-app Play, অন্য অ্যাপে Open, Delete.
  ভিডিও আর অডিও উভয়ই একই ফোল্ডার `StreamDock`-এ সেভ হয়.
- **হালকা ও দ্রুত** — per-ABI APK (arm64 build-ই সবচেয়ে ছোট), Coil-এর বদলে নিজস্ব হালকা thumbnail loader (downsample + cache), startup-এর ভারী কাজ background thread-এ, Trending তালিকা lazy — কম MB, দ্রুত scroll ও start.
- **Report a problem** — **Me → Report a problem** থেকে সমস্যা লিখে report
  preview দেখুন এবং **Copy report** চাপুন. Error sheet ও failed download-এও
  **Copy error report** button আছে. অ্যাপ হঠাৎ বন্ধ (crash) হলে পরের বার
  খুললেই crash popup আসে — সেখান থেকে সরাসরি **Copy report** / **Share** করা
  যায়, আর শেষ crash-এর report **Me** থেকেও copy করা যায়. Report-এ app
  version, Android version, device model এবং error details থাকতে পারে;
  কিছুই automatically sent হয় না.

## Downloader engine (সবই open-source)

| কাজ | Engine |
|---|---|
| YouTube link extraction, keyword search ও trending | [**NewPipeExtractor**](https://github.com/TeamNewPipe/NewPipeExtractor) v0.27.1 — NewPipe অ্যাপের নিজস্ব open-source core (GPL-3.0). Stream না পেলে bundled yt-dlp fallback (detail sheet-এ label-সহ) |
| অন্যান্য platform (yt-dlp supported site) | [**yt-dlp**](https://github.com/yt-dlp/yt-dlp) 2026.12.12 (Python) — Chaquopy দিয়ে অ্যাপের ভেতরেই চলা CPython; bundled extractor তালিকা অ্যাপে searchable |
| SoundCloud / PeerTube / MediaCCC / Bandcamp | NewPipe multi-service extractor, প্রয়োজনে yt-dlp fallback |
| File download ও progress | Kotlin + OkHttp; separate audio/video tracks ফোনেই MediaMuxer দিয়ে merge |

### Search engines (open source)

| Engine | ব্যবহার |
|---|---|
| **Auto (all engines)** | selected engine/fallback order-এ সব available engine চেষ্টা করে |
| **NewPipeExtractor** | bundled YouTube search + continuation pages |
| **NewPipe multi-service** | bundled YouTube, SoundCloud, PeerTube, MediaCCC, Bandcamp search |
| **yt-dlp search** | bundled `ytsearch`, `bilisearch`, `scsearch`, `nicosearch` ও Dailymotion search URL |
| **Invidious** | public open-source Invidious API instances |
| **Piped** | public open-source Piped API instances |
| **SearXNG** | public open-source SearXNG metasearch JSON results |

Public instance-গুলো third-party server; সেগুলো offline নয় এবং availability
third-party-দের ওপর নির্ভর করে. StreamDock নিজে কোনো search query automatically
send করে না—শুধু user যে engine/select করে search করলেই সেই engine-এর public
instance-কে request যায়.

### Browser search engines

Browser-এর engine selector-এ commercial public services এবং open-source
projects দুটোই আছে; **open-source label শুধু search project-এর জন্য**, upstream
result-site-এর license-এর জন্য নয়.

| Open-source browser options | Commercial/public browser options |
|---|---|
| SearXNG (searx.be, bus-hit.me, searxng.site, inetol.net), 4get, Marginalia Search | Google, Microsoft Bing, DuckDuckGo, Brave Search, Yahoo, Yandex, Ecosia, Startpage, Mojeek, Qwant, Baidu, NAVER |

Browser engine choice **Me → In-app browser** থেকে save থাকে. Public instance
down/block/captcha দেখালে অন্য engine বেছে নিন বা external browser-এ open করুন.

### জানা সীমাবদ্ধতা

- Private বা login-walled post (বিশেষ করে Instagram/Facebook) public
  extractor-ই আনতে পারে না; browser থেকে সরাসরি media link বা login-cookies
  লাগতে পারে.
- YouTube search/trending-এ NewPipeExtractor-first + real search/yt-dlp
  fallback আছে; সব engine blocked হলে অ্যাপে error দেখাবে এবং **Copy error
  report** দিয়ে report copied যাবে. লিংক extraction-এ NewPipe ব্যর্থ হলে
  yt-dlp fallback চেষ্টা করে; দুটোই ব্যর্থ হলে আসল কারণসহ error দেখায়.
  Public Invidious/Piped/SearXNG instance down/block হলে Auto next engine
  চেষ্টা করে; instance availability garanti নেই.
- YouTube-এর Trending কিওস্ক/ট্যাব ("Now"/"Videos") বন্ধ করে দেওয়ায় NewPipeExtractor
  v0.27.1-এর trending কiosk ব্যর্থ হতে পারে; সেক্ষেত্রে Home/Trending স্বয়ংক্রিয়ভাবে
  NewPipe keyword search (`trending`, `popular videos`, …), তারপর প্রয়োজনে yt-dlp
  flat `ytsearch` থেকে **আসল ভিডিও** লোড করে — ফলে হোম খালি থাকে না।
- Home ও Trending স্ক্রিনের cards সব real source থেকে আসে (NewPipeExtractor,
  Bilibili public popular API, yt-dlp flat extraction, select করা open-source
  search engine); fixed demo content নেই. Facebook / Instagram / TikTok / X-এর
  মতো প্ল্যাটফর্মে reliable anonymous public feed না থাকলে সেখানে "Paste a
  link" panel দেখায় — ওই প্ল্যাটফর্মগুলোর লিংক pasted করেই ডাউনলোড/প্লে হয়.
  Bilibili/SoundCloud/Niconico/Dailymotion-এ search/feed support engine ও
  site-এর availability-র ওপর নির্ভর করে.
- CI-তে একটা non-blocking **extractor smoke test** আছে
  (`ExtractorSmokeTest`, bug-report-এর ঠিক ওই ভিডিওর ওপর live check);
  YouTube extractor ভাঙলে Actions log-এ সবার আগে ধরা পড়বে
  (warning annotation হিসেবে — APK build কখনো block করে না).
  GitHub runner-এর datacenter IP YouTube bot-check করলে test-টা
  `SMOKE_INCONCLUSIVE` হয়ে skip হয়, fail হিসেবে দেখায় না.

---

## লোকালি বিল্ড

প্রয়োজন: **JDK 17**, **Android SDK 35**.

```bash
git clone https://github.com/shakil603/StreamDock-.git
cd StreamDock-

# wrapper jar/scripts রিপোতে না থাকলে একবার বানিয়ে নিন:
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

`keystore.properties` ও `*.jks` ফাইল `.gitignore`-এ আছে, ভুলেও commit
করবেন না.

## প্রজেক্ট স্ট্রাকচার

```text
app/src/main/java/com/streamdock/app/
├── MainActivity.kt      # Root / Trending / BottomBar + resolve/search flow
├── HomeFeed.kt          # YouTube-style Home, categories, multi-platform shelves
├── Browser.kt           # In-app WebView browser + browser search engine catalogue
├── PlayerScreen.kt      # Custom audio/video UI, queue, track controls, PiP
├── Sheets.kt            # Quality options, paste-link, errors & copyable reports
├── Thumbs.kt            # Lightweight thumbnail loader (downsample + LruCache)
├── ReportProblemSheet.kt # Manual problem report + clipboard copy
├── ProblemReport.kt     # Local diagnostic report builder
├── CrashReporter.kt     # Uncaught-crash capture; popup + copyable report next launch
├── LibraryMe.kt         # Library ও Me (engines, help, settings) screens
├── Icons.kt             # Canvas দিয়ে হাতে আঁকা icons ও brand marks
├── Theme.kt / Models.kt # Design colours ও shared models
├── Engines.kt           # NewPipeExtractor multi-service + yt-dlp engine,
│                        # platform routing, real feeds & all-site bridge
├── SearchEngines.kt     # Search engine selection, Auto fallback & web parsers
├── EngineSettings.kt    # Search settings + searchable All sites dialog
├── DownloadEngine.kt    # Foreground service, MediaStore saver, FileProvider,
│                        # and audio+video muxer
└── StreamDockApp.kt     # Engine warm-up + library restore

app/src/main/python/streamdock.py # Chaquopy/yt-dlp bridge (fallback + non-YouTube)
.github/workflows/build-apk.yml   # APK build + artifact upload
```

## লাইসেন্স ও credits

StreamDock free & open source.
Video extraction: NewPipeExtractor v0.27.1 (GPL-3.0) · yt-dlp
2026.12.12 (Python, Unlicense) via Chaquopy (MIT) · Kotlin/Android components
(Apache-2.0). Search/front-end projects: NewPipeExtractor, yt-dlp, Invidious,
Piped, SearXNG, 4get ও Marginalia (তাদের respective open-source licenses)।
Browser search-এ Google/Bing-সহ commercial services-ও option হিসেবে আছে; সেগুলো
open-source নয়. Simple Icons brand glyphs CC0. Public instances third-party-দের
পরিচালিত. অনুগ্রহ করে শুধু নিজের বা free-to-share কনটেন্ট ডাউনলোড করুন.
