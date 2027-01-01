# StreamDock Python bridge for non-YouTube links.
#
# Runs inside the app via Chaquopy (CPython on Android). Kotlin calls these
# functions and always receives a JSON string back; errors are returned as
# {"error": "..."} instead of crossing the bridge as Python exceptions.
#
# YouTube links normally go to NewPipeExtractor in Kotlin; this bridge is
# also the fallback for YouTube when NewPipeExtractor returns no streams.
# The actual file download is done by the Kotlin downloader; video-only +
# audio-only pairs are merged on-device with MediaMuxer.

import json
import logging

import yt_dlp


class _CollectLogger:
    """Captures yt-dlp's own log lines so the real cause of a failed
    extraction is returned to Kotlin instead of a generic error. yt-dlp
    logs a lot of detail to stderr; without this the bridge only sees the
    final exception, which often hides the actual network/SSL/extractor
    problem."""

    def __init__(self):
        self.lines = []

    def debug(self, msg):
        pass

    def info(self, msg):
        pass

    def warning(self, msg):
        self.lines.append("warn: {}".format(msg))

    def error(self, msg):
        self.lines.append("error: {}".format(msg))


def _base_opts(extra=None, logger=None):
    opts = {
        "quiet": True,
        "no_warnings": True,
        "no_color": True,
        "noprogress": True,
        "noplaylist": True,
        "skip_download": True,
        # Android/Chaquopy SSL stacks sometimes reject the site's cert
        # chain; skip verification so extraction still works on devices
        # with stale or missing CA stores.
        "no_check_certificate": True,
        "socket_timeout": 20.0,
        "retries": 3,
        "fragment_retries": 3,
        "geo_bypass": True,
        "http_headers": {
            "User-Agent": (
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) "
                "AppleWebKit/537.36 (KHTML, like Gecko) "
                "Chrome/124.0.0.0 Mobile Safari/537.36"
            ),
            "Accept-Language": "en-US,en;q=0.9",
        },
    }
    if logger is not None:
        opts["logger"] = logger
    if extra:
        opts.update(extra)
    return opts


def _best_thumb(entry):
    thumb = entry.get("thumbnail")
    if thumb:
        return thumb
    # Thumbnails are normally dicts, but be tolerant: some extractors put
    # plain strings or None in the list, and .get() on those used to crash
    # the whole extraction with an AttributeError.
    for item in reversed(entry.get("thumbnails") or []):
        if isinstance(item, dict) and item.get("url"):
            return item["url"]
        if isinstance(item, str) and item:
            return item
    return ""


def _clean_format(fmt):
    keys = (
        "format_id",
        "ext",
        "vcodec",
        "acodec",
        "height",
        "width",
        "abr",
        "tbr",
        "filesize",
        "filesize_approx",
        "url",
        "format_note",
        "protocol",
    )
    return {key: fmt.get(key) for key in keys}


def _clean_info(info):
    if not info:
        return None
    formats = []
    for fmt in info.get("formats") or []:
        if not isinstance(fmt, dict) or not fmt.get("url"):
            continue
        formats.append(_clean_format(fmt))
    return {
        "id": info.get("id") or "",
        "title": info.get("title") or "Untitled",
        "uploader": info.get("uploader") or info.get("channel") or "",
        "description": info.get("description") or "",
        "timestamp": info.get("timestamp"),
        "upload_date": info.get("upload_date") or "",
        "duration": info.get("duration"),
        "view_count": info.get("view_count"),
        "is_live": bool(info.get("is_live") or info.get("live_status") == "is_live"),
        "live_status": info.get("live_status") or "",
        "http_headers": info.get("http_headers") or {},
        "thumbnail": _best_thumb(info),
        "webpage_url": info.get("webpage_url") or info.get("original_url") or "",
        "url": info.get("url") or "",
        "ext": info.get("ext") or "",
        "vcodec": info.get("vcodec"),
        "acodec": info.get("acodec"),
        "protocol": info.get("protocol") or "",
        "formats": formats,
    }


def _json(value):
    return json.dumps(value, ensure_ascii=False)


def _error(message):
    return _json({"error": message})


def extract_info(url):
    """Resolve one URL to a sanitized info dict (JSON string)."""
    logger = _CollectLogger()
    try:
        with yt_dlp.YoutubeDL(_base_opts(logger=logger)) as ydl:
            info = ydl.extract_info(url, download=False)
        if not info:
            return _error(_tail(logger, "Nothing was found at this link."))

        # Playlist/channel/tab URLs: follow the first playable entry. With
        # noplaylist enabled yt-dlp usually does this already, but some
        # extractors still return an entries collection (sometimes a
        # generator, which must be consumed exactly once into a list).
        if not info.get("formats"):
            raw_entries = info.get("entries")
            # Keep only dict entries: some extractors return entries as a
            # dict (iterating it yields string keys) or with non-dict
            # items. Filtering here prevents a stray string from becoming
            # `info` and crashing _clean_info with an AttributeError.
            entries = []
            if raw_entries:
                try:
                    entries = [
                        entry for entry in raw_entries
                        if isinstance(entry, dict) and entry
                    ]
                except TypeError:
                    entries = []
            if entries:
                first = entries[0]
                if first.get("formats"):
                    info = first
                else:
                    target = first.get("webpage_url") or first.get("url") or ""
                    if target:
                        with yt_dlp.YoutubeDL(_base_opts(logger=logger)) as ydl:
                            info = ydl.extract_info(target, download=False)
                        if not info:
                            return _error(
                                _tail(logger, "Could not open the first item in this playlist.")
                            )
                    else:
                        info = first

        cleaned = _clean_info(info)
        if not cleaned:
            return _error(_tail(logger, "Nothing was found at this link."))
        return _json(cleaned)
    except yt_dlp.utils.DownloadError as exc:
        return _error(_tail(logger, str(exc)))
    except Exception as exc:  # Keep the bridge total; Kotlin shows this error.
        return _error(_tail(logger, "{}: {}".format(type(exc).__name__, exc)))


def _tail(logger, fallback):
    """Return the most useful yt-dlp log lines, or [fallback] if none."""
    if logger and logger.lines:
        # Last few lines usually carry the real cause (SSL, bot check,
        # extractor error). Cap to keep the error readable.
        return " | ".join(logger.lines[-4:])
    return fallback


def platform_feed(source, limit=16):
    """Load a flat list of real videos from a public listing or yt-dlp search
    prefix (e.g. 'bilisearch10:music', 'scsearch10:lofi'), without resolving
    each item's individual streams. Used by the multi-platform Home feed."""
    logger = _CollectLogger()
    try:
        opts = _base_opts(
            extra={
                "extract_flat": "in_playlist",
                "lazy_playlist": True,
                "playlistend": max(1, min(int(limit), 40)),
                "noplaylist": False,
                "ignoreerrors": True,
                "skip_download": True,
            },
            logger=logger,
        )
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(source, download=False)
        if not info:
            return _error(_tail(logger, "No videos were found for this feed."))
        entries = info.get("entries")
        if not entries:
            return _error(_tail(logger, "No videos were found for this feed."))
        items = []
        for entry in entries:
            if not isinstance(entry, dict):
                continue
            url = entry.get("webpage_url") or entry.get("url") or ""
            if url and not url.startswith("http"):
                continue
            items.append(
                {
                    "id": entry.get("id") or "",
                    "title": entry.get("title") or "",
                    "url": url,
                    "thumbnail": _best_thumb(entry),
                    "channel": entry.get("uploader") or entry.get("channel") or "",
                    "duration": entry.get("duration"),
                    "view_count": entry.get("view_count"),
                    "timestamp": entry.get("timestamp"),
                    "upload_date": entry.get("upload_date") or "",
                    "is_live": bool(entry.get("is_live") or entry.get("live_status") == "is_live"),
                }
            )
            if len(items) >= limit:
                break
        if not items:
            return _error(_tail(logger, "No playable videos were found for this feed."))
        return _json({"items": items})
    except Exception as exc:
        return _error(_tail(logger, "{}: {}".format(type(exc).__name__, exc)))


def supported_sites():
    """Return the actual list of site/extractor names bundled in yt-dlp
    (1000+ platforms), so the Android app can show every supported site."""
    try:
        from yt_dlp.extractor import gen_extractor_classes
        names = set()
        for cls in gen_extractor_classes():
            name = getattr(cls, "IE_NAME", None)
            if name and isinstance(name, str):
                names.add(name)
        return _json({"sites": sorted(names)})
    except Exception as exc:
        return _error("{}: {}".format(type(exc).__name__, exc))


def engine_version():
    """Return bundled engine versions for the diagnostics report."""
    try:
        return _json({"yt_dlp": yt_dlp.version.__version__})
    except Exception as exc:
        return _error("{}: {}".format(type(exc).__name__, exc))
