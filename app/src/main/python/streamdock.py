# StreamDock yt-dlp bridge.
#
# Runs inside the app via Chaquopy (CPython on Android). The Kotlin side
# calls these functions and always receives a JSON string back - errors are
# returned as {"error": "..."} instead of raising across the bridge.
#
# Extraction only (skip_download): the actual file download is done by the
# Kotlin downloader using the direct format URLs returned here, and
# video-only + audio-only pairs are merged on-device with MediaMuxer.

import json

import yt_dlp


def _base_opts(extra=None):
    opts = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "skip_download": True,
        "socket_timeout": 20.0,
        "retries": 3,
        "fragment_retries": 3,
        "geo_bypass": True,
        "http_headers": {
            "User-Agent": (
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) "
                "AppleWebKit/537.36 (KHTML, like Gecko) "
                "Chrome/124.0.0.0 Mobile Safari/537.36"
            )
        },
    }
    if extra:
        opts.update(extra)
    return opts


def _best_thumb(entry):
    thumb = entry.get("thumbnail")
    if thumb:
        return thumb
    thumbs = entry.get("thumbnails") or []
    if thumbs:
        last = thumbs[-1] or {}
        return last.get("url") or ""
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
    return {k: fmt.get(k) for k in keys}


def _clean_info(info):
    if not info:
        return None
    formats = []
    for fmt in info.get("formats") or []:
        if not fmt.get("url"):
            continue
        formats.append(_clean_format(fmt))
    return {
        "id": info.get("id") or "",
        "title": info.get("title") or "Untitled",
        "uploader": info.get("uploader") or info.get("channel") or "",
        "duration": info.get("duration"),
        "view_count": info.get("view_count"),
        "thumbnail": _best_thumb(info),
        "webpage_url": info.get("webpage_url") or info.get("original_url") or "",
        "url": info.get("url") or "",
        "formats": formats,
    }


def _clean_entry(entry):
    if not entry:
        return None
    return {
        "id": entry.get("id") or "",
        "title": entry.get("title") or "",
        "uploader": entry.get("uploader") or entry.get("channel") or "",
        "duration": entry.get("duration"),
        "view_count": entry.get("view_count"),
        "thumbnail": _best_thumb(entry),
        "webpage_url": entry.get("webpage_url") or entry.get("url") or "",
    }


def _entries_to_json(info):
    items = []
    for entry in (info or {}).get("entries") or []:
        cleaned = _clean_entry(entry)
        if cleaned and cleaned["title"]:
            items.append(cleaned)
    return json.dumps({"items": items})


def extract_info(url):
    """Resolve one URL to a sanitized info dict (JSON string)."""
    try:
        with yt_dlp.YoutubeDL(_base_opts()) as ydl:
            info = ydl.extract_info(url, download=False)
        if not info:
            return json.dumps({"error": "Nothing was found at this link."})

        # Playlist / channel / tab URLs: follow the first playable entry.
        if info.get("entries") and not info.get("formats"):
            entries = [e for e in info.get("entries") if e]
            if not entries:
                return json.dumps(
                    {"error": "This playlist is empty or unavailable."}
                )
            first = entries[0]
            if not first.get("formats"):
                target = first.get("webpage_url") or first.get("url") or ""
                if target:
                    with yt_dlp.YoutubeDL(_base_opts()) as ydl:
                        info = ydl.extract_info(target, download=False)
                    if not info:
                        return json.dumps(
                            {
                                "error": (
                                    "Could not open the first item "
                                    "in this playlist."
                                )
                            }
                        )
                else:
                    info = first
            else:
                info = first

        cleaned = _clean_info(info)
        if not cleaned:
            return json.dumps({"error": "Nothing was found at this link."})
        return json.dumps(cleaned)
    except yt_dlp.utils.DownloadError as exc:
        return json.dumps({"error": str(exc)})
    except Exception as exc:
        return json.dumps(
            {"error": "{}: {}".format(type(exc).__name__, exc)}
        )


def search(search_url):
    """Run a yt-dlp search URL such as 'ytsearch20:query'. Returns items JSON."""
    try:
        with yt_dlp.YoutubeDL(_base_opts({"extract_flat": True})) as ydl:
            info = ydl.extract_info(search_url, download=False)
        return _entries_to_json(info)
    except Exception as exc:
        return json.dumps({"error": str(exc)})


def trending():
    """YouTube trending feed via yt-dlp (Kotlin falls back to Innertube)."""
    try:
        with yt_dlp.YoutubeDL(_base_opts({"extract_flat": True})) as ydl:
            info = ydl.extract_info(
                "https://www.youtube.com/feed/trending", download=False
            )
        return _entries_to_json(info)
    except Exception as exc:
        return json.dumps({"error": str(exc)})
