import importlib.util
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("versioning", ROOT / "scripts/versioning.py")
versioning = importlib.util.module_from_spec(spec)
spec.loader.exec_module(versioning)


class VersionManagementTest(unittest.TestCase):
    site_pages = tuple(
        f"{site}/{page}" for site in ("docs", "docs/zh")
        for page in ("index.md", "guide/android.md", "guide/installation.md", "guide/compatibility.md")
    )

    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix="max-cmp-version-test-")
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        for name in (
            "gradle.properties", "README.md", "README.zh-CN.md", "settings.gradle.kts",
            "androidApp/build.gradle.kts", "iosApp/AdConfiguration.xcconfig",
            "iosApp/MaxCmpApp.xcodeproj/project.pbxproj", *self.site_pages,
        ):
            target = self.root / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / name, target)
        self.current = versioning.sdk_version(self.root)
        major, minor, patch = map(int, self.current.split("."))
        self.next = f"{major}.{minor}.{patch + 1}"
        versioning.synchronize(self.root, write=True)

    def bump(self):
        path = self.root / "gradle.properties"
        path.write_text(versioning.VERSION_LINE.sub("VERSION_NAME=" + self.next, path.read_text(), count=1))

    def test_compatibility_tables_match_version_catalog(self):
        catalog = (ROOT / "gradle/libs.versions.toml").read_text(encoding="utf-8")
        versions = dict(re.findall(r'^([\w-]+)\s*=\s*"([^"]+)"', catalog, re.MULTILINE))
        for name in ("README.md", "README.zh-CN.md", "docs/guide/compatibility.md", "docs/zh/guide/compatibility.md"):
            with self.subTest(page=name):
                row = f"| {self.current} | {versions['kotlin']} | {versions['compose']} |"
                contents = (ROOT / name).read_text(encoding="utf-8")
                self.assertIn(row, contents)
                for platform in ("Android", "iOS"):
                    suffix = platform.lower()
                    self.assertIn(f"| {platform} | {versions['max-' + suffix]} | {versions['ump-' + suffix]} |", contents)

    def test_upgrade_updates_docs_readmes_and_ios_without_touching_build_numbers_or_tools(self):
        independent = ["settings.gradle.kts", "androidApp/build.gradle.kts", "iosApp/MaxCmpApp.xcodeproj/project.pbxproj"]
        before = {name: (self.root / name).read_bytes() for name in independent}
        self.bump()
        changed = versioning.synchronize(self.root, write=True)
        self.assertEqual({"README.md", "README.zh-CN.md", "iosApp/Version.xcconfig", *self.site_pages},
                         {str(path.relative_to(self.root)) for path in changed})
        for name in self.site_pages:
            with self.subTest(page=name):
                text = (self.root / name).read_text()
                if name.endswith("index.md"):
                    self.assertIn(f"**{self.next}**", text)
                elif name.endswith("compatibility.md"):
                    self.assertIn(f"| {self.next} |", text)
                else:
                    for module in ("max-cmp", "max-cmp-core"):
                        self.assertIn(f"io.github.garbagecan1024:{module}:{self.next}", text)
        for name in ("README.md", "README.zh-CN.md"):
            text = (self.root / name).read_text()
            self.assertIn("max-cmp:" + self.next, text)
            self.assertIn("max-cmp-core:" + self.next, text)
            self.assertIn(":shared:integrateLinkagePackage", text)
            self.assertIn("XCODEPROJ_PATH=", text)
            self.assertIn("| " + self.next + " |", text)
            self.assertIn("MAX CMP " + self.next, text)
        self.assertIn("MARKETING_VERSION = " + self.next, (self.root / "iosApp/Version.xcconfig").read_text())
        for name, content in before.items():
            self.assertEqual(content, (self.root / name).read_bytes())
        self.assertEqual([], versioning.synchronize(self.root, write=True))
        self.assertEqual([], versioning.synchronize(self.root))

    def test_check_detects_drift_without_writing(self):
        self.bump()
        before = (self.root / "README.md").read_bytes()
        with self.assertRaisesRegex(versioning.VersionError, "syncVersion"):
            versioning.synchronize(self.root)
        self.assertEqual(before, (self.root / "README.md").read_bytes())

    def test_check_detects_stale_android_example_and_sync_repairs_it(self):
        path = self.root / "docs/zh/guide/android.md"
        original = path.read_text()
        for invalid in (self.next, "{{ sdkVersion }}"):
            with self.subTest(version=invalid):
                stale = original.replace("max-cmp-core:" + self.current, "max-cmp-core:" + invalid)
                path.write_text(stale)
                with self.assertRaisesRegex(versioning.VersionError, "android.md"):
                    versioning.synchronize(self.root)
                self.assertEqual(stale, path.read_text())
                self.assertEqual([path], versioning.synchronize(self.root, write=True))
                self.assertEqual(original, path.read_text())

    def test_missing_module_aborts_before_updating_other_files(self):
        path = self.root / "docs/guide/installation.md"
        path.write_text(path.read_text().replace("max-cmp-core:", "max-cmp:"))
        before = (self.root / "README.md").read_bytes()
        self.bump()
        with self.assertRaisesRegex(versioning.VersionError, "installation.md.*max-cmp-core"):
            versioning.synchronize(self.root, write=True)
        self.assertEqual(before, (self.root / "README.md").read_bytes())

    def test_new_guide_syncs_only_sdk_coordinates(self):
        path = self.root / "docs/guide/extra.md"
        example = 'implementation("io.github.garbagecan1024:max-cmp:' + self.current + '")'
        other = 'implementation("com.example:library:' + self.current + '")'
        path.write_text(example + "\n" + other)
        self.bump()
        versioning.synchronize(self.root, write=True)
        self.assertEqual(example.replace(self.current, self.next) + "\n" + other, path.read_text())

    def test_invalid_coordinate_cannot_pass_as_a_version_prefix(self):
        path = self.root / "docs/guide/android.md"
        path.write_text(path.read_text().replace("max-cmp:" + self.current, "max-cmp:" + self.current + ".1"))
        with self.assertRaisesRegex(versioning.VersionError, "invalid max-cmp Maven version"):
            versioning.synchronize(self.root)

    def test_missing_generated_ios_file_is_reported_and_can_be_regenerated(self):
        generated = self.root / "iosApp/Version.xcconfig"
        generated.unlink()
        with self.assertRaisesRegex(versioning.VersionError, "Version.xcconfig"):
            versioning.synchronize(self.root)
        versioning.synchronize(self.root, write=True)
        self.assertTrue(generated.is_file())

    def test_release_confirmation_cannot_override_the_repository_version(self):
        self.assertEqual(self.current, versioning.sdk_version(self.root, self.current))
        self.assertEqual(self.current, versioning.sdk_version(self.root, ""))
        with self.assertRaisesRegex(versioning.VersionError, "does not match"):
            versioning.sdk_version(self.root, self.next)

    def test_missing_duplicate_and_invalid_canonical_versions_are_rejected(self):
        for content in ("", "VERSION_NAME=1.0.0\nVERSION_NAME=1.0.1\n", "VERSION_NAME=01.0.0\n",
                        "VERSION_NAME=v1.0.0\n", "VERSION_NAME=1.0.0-SNAPSHOT\n"):
            with self.subTest(content=content):
                (self.root / "gradle.properties").write_text(content)
                with self.assertRaises(versioning.VersionError):
                    versioning.sdk_version(self.root)

    def test_malformed_readme_aborts_sync_before_any_file_is_written(self):
        path = self.root / "README.zh-CN.md"
        path.write_text(path.read_text().replace("sdk-version-current:start", "missing-marker"))
        self.bump()
        before = (self.root / "README.md").read_bytes()
        with self.assertRaisesRegex(versioning.VersionError, "current compatibility row"):
            versioning.synchronize(self.root, write=True)
        self.assertEqual(before, (self.root / "README.md").read_bytes())

    def test_historical_compatibility_rows_and_third_party_versions_are_preserved(self):
        paths = [self.root / name for name in ("README.md", "docs/zh/guide/compatibility.md")]
        historical = "| 0.9.0 | 2.3.20 | 1.11.1 | API 26 | 15.0 |"
        native_rows = {}
        for path in paths:
            native_rows[path] = [line for line in path.read_text().splitlines() if line.startswith(("| Android |", "| iOS |"))]
            self.assertEqual(2, len(native_rows[path]))
            path.write_text(path.read_text().replace("<!-- sdk-version-current:end -->",
                                                    "<!-- sdk-version-current:end -->\n" + historical))
        self.bump()
        versioning.synchronize(self.root, write=True)
        for path in paths:
            text = path.read_text()
            self.assertIn(historical, text)
            for row in native_rows[path]:
                self.assertIn(row, text)

    def test_ios_project_cannot_override_the_generated_marketing_version(self):
        path = self.root / "iosApp/MaxCmpApp.xcodeproj/project.pbxproj"
        path.write_text(path.read_text() + "\nMARKETING_VERSION = 99.0.0;\n")
        with self.assertRaisesRegex(versioning.VersionError, "MARKETING_VERSION overrides"):
            versioning.synchronize(self.root)

    def test_cli_rejects_wrong_release_version(self):
        result = subprocess.run([sys.executable, str(ROOT / "scripts/versioning.py"), "get",
                                 "--expect-version", self.next], capture_output=True, text=True)
        self.assertNotEqual(0, result.returncode)
        self.assertEqual("", result.stdout)
        self.assertIn("does not match", result.stderr)


if __name__ == "__main__":
    unittest.main()
