import json
from pathlib import Path
import runpy
import tempfile
import unittest


prepare_api = runpy.run_path(str(Path(__file__).resolve().parents[1] / "prepare-api.py"))["prepare_api"]


class ApiDocsTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.source = Path(temp.name) / "dokka"
        self.target = Path(temp.name) / "public/api"
        (self.source / "scripts").mkdir(parents=True)
        self.index = self.source / "scripts/pages.json"
        self.link = '<a href="core/-border/--root--.html">widthDp</a>'
        (self.source / "index.html").write_text(self.link)

    def test_resolves_same_named_properties_by_owner_and_removes_stale_pages(self):
        self.index.write_text(json.dumps([
            {"location": "core/-border/width-dp.html", "searchKeys": ["widthDp"]},
            {"location": "core/-button/other.html", "searchKeys": ["widthDp"]},
        ]))
        self.target.mkdir(parents=True)
        stale = self.target / "removed.html"
        stale.touch()
        prepare_api(self.source, self.target)
        self.assertFalse(stale.exists())
        self.assertEqual((self.source / "index.html").read_text(), self.link)
        self.assertEqual((self.target / "index.html").read_text(), self.link.replace("--root--", "width-dp"))

    def test_rejects_missing_or_ambiguous_properties(self):
        for names in ([], ["first.html", "second.html"]):
            self.index.write_text(json.dumps([
                {"location": f"core/-border/{name}", "searchKeys": ["widthDp"]} for name in names
            ]))
            with self.assertRaisesRegex(ValueError, "widthDp"):
                prepare_api(self.source, self.target)
