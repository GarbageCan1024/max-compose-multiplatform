from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from zipfile import ZipFile


CHECK = Path(__file__).resolve().parents[1] / "check_klib.py"
GROUP = "org.example"
VERSION = "2.0.0"
PACKAGE = f"package=swiftPMImport.{GROUP}.max.cmp.core"


class KlibCheckTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.repo = Path(temp.name)
        for target in ("iosarm64", "iossimulatorarm64"):
            for artifact, module in (("max-cmp", "max-cmp-compose"), ("max-cmp-core", "max-cmp-core")):
                name = f"{artifact}-{target}"
                folder = self.repo / name / VERSION
                folder.mkdir(parents=True)
                with ZipFile(folder / f"{name}-{VERSION}.klib", "w") as archive:
                    archive.writestr("default/manifest", "abi_version=1")
                    archive.writestr("default/ir/strings.knt", f"this{module}/src/commonMain/Ad.ktnext")
                if artifact == "max-cmp-core":
                    with ZipFile(folder / f"{name}-{VERSION}-cinterop-swiftPMImport.klib", "w") as archive:
                        archive.writestr("default/manifest", PACKAGE + "\ncompilerOpts=-fmodules")

    def check(self, failure=None):
        result = subprocess.run(
            [sys.executable, "-B", str(CHECK), str(self.repo), VERSION, GROUP],
            capture_output=True, text=True,
        )
        if failure is None:
            self.assertEqual(result.returncode, 0, result.stderr)
        else:
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(failure, result.stderr)
            self.assertNotIn("private-owner", result.stderr)

    def test_relative_paths_and_swiftpm_url(self):
        metadata = next(self.repo.rglob("*.klib")).with_suffix(".json")
        metadata.write_text('{"url":"https://github.com/example/example.git"}')
        self.check()

    def test_each_platform_artifact_required(self):
        for path in sorted(self.repo.rglob("*.klib")):
            with self.subTest(artifact=path.name):
                contents = path.read_bytes()
                path.unlink()
                self.check("Missing required KLIB")
                path.write_bytes(contents)

    def test_absolute_source_in_other_ir_table_after_cache_restore(self):
        path = next(self.repo.rglob("max-cmp-iossimulatorarm64-*.klib"))
        with ZipFile(path, "a") as archive:
            archive.writestr("default/ir_inlinable_functions/strings.knt",
                             b"\x00this/ci/private-owner/max-cmp-compose/src/iosMain/Ad.ktnext")
        self.check("Local path")

    def test_cinterop_namespace_and_compiler_paths(self):
        path = next(self.repo.rglob("*cinterop*.klib"))
        with ZipFile(path, "w") as archive:
            archive.writestr("default/manifest", PACKAGE + '\ncompilerOpts=-fmodules "-I/ci/private-owner/include"')
        self.check("Absolute compiler search path")
        with ZipFile(path, "w") as archive:
            archive.writestr("default/manifest", "package=swiftPMImport.wrong")
        self.check("Incorrect SwiftPM namespace")

    def test_paths_in_maven_metadata(self):
        for suffix in (".module", ".json", ".pom"):
            path = next(self.repo.rglob("*.klib")).with_suffix(suffix)
            path.write_text("/home/private-owner/build")
            self.check("Local path")
            path.unlink()
