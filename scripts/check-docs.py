#!/usr/bin/env python3
"""Check rendered site links, anchor targets and the displayed SDK dependency versions."""

import argparse
from html.parser import HTMLParser
import json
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


def check_api(site, pages, version):
    api = site / "api"
    for path in ("index.html", "max-cmp/index.html", "max-cmp-core/index.html"):
        page = pages.get(api / path)
        if not page or version not in (text.strip() for text in page.text):
            raise ValueError(f"Missing Dokka index or wrong SDK version: {path}")
    for module in ("max-cmp", "max-cmp-core"):
        if f"{module}/index.html" not in pages[api / "index.html"].links:
            raise ValueError(f"Missing Dokka module link: {module}")
    if api / "navigation.html" not in pages:
        raise ValueError("Missing Dokka navigation")

    # Dokka loads its search index at runtime, outside the HTML link graph.
    entries = json.loads((api / "scripts/pages.json").read_text(encoding="utf-8"))
    locations = {entry["location"] for entry in entries}
    for location in locations:
        if api / location not in pages:
            raise ValueError(f"Missing Dokka search target: {location}")
    for location in (
        "max-cmp-core/dev.garbage.max.cmp/-max-ads/initialize.html",
        "max-cmp-core/dev.garbage.max.cmp.nativead/-max-native-ad-layout/index.html",
        "max-cmp-core/dev.garbage.max.cmp/install-max-android.html",
        "max-cmp-core/dev.garbage.max.cmp/set-max-ios-google-native-container-factory.html",
        "max-cmp/dev.garbage.max.cmp.compose/-max-banner.html",
        "max-cmp/dev.garbage.max.cmp.compose/-max-native-ad.html",
        "max-cmp/dev.garbage.max.cmp.compose/-max-native-feed-slot.html",
    ):
        if location not in locations or not "".join(pages[api / location].text).strip():
            raise ValueError(f"Missing or empty API page in Dokka search: {location}")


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
    check_api(site, pages, version)
    for prefix in ("", "zh/"):
        installation = site / (prefix + "guide/installation.html")
        if base + "api/index.html" not in pages[installation.resolve()].links:
            raise ValueError(f"{installation}: missing API reference link")
        for path in (installation, site / (prefix + "guide/android.html")):
            fragments = pages[path.resolve()].text
            text = "".join(fragments)
            for module in ("max-cmp", "max-cmp-core"):
                coordinate = f"io.github.garbagecan1024:{module}:{version}"
                if coordinate not in fragments and f'implementation("{coordinate}")' not in text:
                    raise ValueError(f"{path}: wrong rendered {module} version")
        text = "".join(pages[installation.resolve()].text)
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
