#!/usr/bin/env python3
"""Stage the combined Dokka publication as static VitePress assets."""

from collections import defaultdict
import json
from pathlib import Path
import re
import shutil


def prepare_api(source, target):
    # Dokka can emit --root--.html for constructor property references in
    # multi-module KDoc. Resolve only exact class/member matches in its search index.
    members = defaultdict(set)
    for entry in json.loads((source / "scripts/pages.json").read_text(encoding="utf-8")):
        location = Path(entry["location"])
        members[location.parent, entry["searchKeys"][0]].add(location.name)

    if target.exists():
        shutil.rmtree(target)
    shutil.copytree(source, target)
    for page in target.rglob("*.html"):
        html = page.read_text(encoding="utf-8")
        if "--root--.html" not in html:
            continue

        def property_link(match):
            path, label = match.groups()
            owner = (page.parent / path).resolve().relative_to(target.resolve())
            files = members[owner, label]
            if len(files) != 1:
                raise ValueError(f"Cannot resolve Dokka property {owner}/{label} in {page}")
            return f'<a href="{path}{next(iter(files))}">{label}</a>'

        html = re.sub(r'<a href="([^"]+/)--root--\.html">(\w+)</a>', property_link, html)
        page.write_text(html, encoding="utf-8")


if __name__ == "__main__":
    from versioning import ROOT

    prepare_api(ROOT / "build/dokka/html", ROOT / "docs/public/api")
