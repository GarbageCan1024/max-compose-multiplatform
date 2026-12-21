#!/usr/bin/env python3
"""Check rendered site links, anchor targets and the displayed SDK dependency versions."""

import argparse
from html.parser import HTMLParser
import os
from pathlib import Path
import re
from urllib.parse import unquote, urlsplit

from versioning import ROOT, sdk_version


class Page(HTMLParser):
    def __init__(self, html):
        super().__init__(convert_charrefs=True)
        self.ids = set()
        self.links = []
        self.text = []
        self.feed(html)

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if "id" in attrs:
            self.ids.add(attrs["id"])
        for attribute in ("href", "src"):
            if attrs.get(attribute):
                self.links.append(attrs[attribute])

    def handle_data(self, text):
        self.text.append(text)


def resolve_link(site, source, link, base):
    url = urlsplit(link)
    if url.scheme or url.netloc:
        return None
    path = unquote(url.path)
    if path.startswith("/"):
        if not path.startswith(base):
            raise ValueError(f"URL escapes the Pages base {base}: {link}")
        target = site / path[len(base):]
    elif path:
        target = source.parent / path
    else:
        target = source
    target = target.resolve()
    if not target.is_relative_to(site.resolve()):
        raise ValueError(f"URL escapes the site directory: {link}")
    if target.is_dir():
        target /= "index.html"
    elif not target.suffix:
        target = target.with_suffix(".html")
    return target, unquote(url.fragment)


def check_site(site, base, version):
    pages = {}
    for path in site.rglob("*.html"):
        html = path.read_text(encoding="utf-8")
        if re.search(r"\{\{\s*sdkVersion\s*\}\}", html):
            raise ValueError(f"Unrendered SDK version in {path}")
        pages[path.resolve()] = Page(html)
    if not pages:
        raise ValueError(f"No built HTML pages in {site}")
    for source, page in pages.items():
        for link in page.links:
            result = resolve_link(site, source, link, base)
            if result is None:
                continue
            target, fragment = result
            if not target.is_file():
                raise ValueError(f"{source.relative_to(site)}: missing target {link}")
            if fragment and target in pages and fragment not in pages[target].ids:
                raise ValueError(f"{source.relative_to(site)}: missing anchor {link}")
    for prefix in ("", "zh/"):
        installation = site / (prefix + "guide/installation.html")
        text = "".join(pages[installation.resolve()].text)
        for module in ("max-cmp-compose", "max-cmp-core"):
            if f"dev.garbage.max.cmp:{module}:{version}" not in text:
                raise ValueError(f"{installation}: wrong rendered {module} version")
        if "XCODEPROJ_PATH=" not in text or ":shared:integrateLinkagePackage" not in text:
            raise ValueError(f"{installation}: expected automatic iOS linkage via Kotlin")
    print(f"Checked {len(pages)} HTML pages: internal links, assets, anchors and SDK {version} examples.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--site-dir", type=Path, default=ROOT / "docs/.vitepress/dist")
    parser.add_argument("--base", default="/" + os.environ.get("GITHUB_REPOSITORY", "GarbageCan1024/max-compose-multiplatform").split("/")[-1] + "/")
    args = parser.parse_args()
    check_site(args.site_dir.resolve(), args.base, sdk_version(ROOT))


if __name__ == "__main__":
    main()
