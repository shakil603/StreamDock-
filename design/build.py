#!/usr/bin/env python3
"""Build the standalone StreamDock HTML from its sources.

Sources:  design/app/index.template.html + design/app/style.css + design/app/app.js
Output:   design/app/index.html   (single self-contained file, no external assets)

Run:  python3 design/build.py
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parent
APP = ROOT / "app"

CSS_TOKEN = "/*__STREAMDOCK_CSS__*/"
JS_TOKEN = "/*__STREAMDOCK_JS__*/"


def main() -> None:
    template = (APP / "index.template.html").read_text(encoding="utf-8")
    css = (APP / "style.css").read_text(encoding="utf-8").strip()
    js = (APP / "app.js").read_text(encoding="utf-8").strip()

    for token, name in ((CSS_TOKEN, "style.css"), (JS_TOKEN, "app.js")):
        if token not in template:
            raise SystemExit(f"template is missing the {token} placeholder ({name})")

    html = template.replace(CSS_TOKEN, css).replace(JS_TOKEN, js)
    (APP / "index.html").write_text(html, encoding="utf-8")
    print(f"built {APP / 'index.html'} ({len(html):,} bytes)")


if __name__ == "__main__":
    main()
