"""Validate iOS artifacts in an isolated Maven repository before building the consumer."""

from pathlib import Path
import re
import sys
from zipfile import BadZipFile, ZipFile


ROOT = Path(__file__).resolve().parents[1]
MODULES = {"max-cmp-core": "max-cmp-core", "max-cmp": "max-cmp-compose"}
# KLIB string tables concatenate strings without delimiters. Check for a path
# anywhere in a member, including outputs restored from another build machine.
LOCAL_PATHS = (
    *(str(path).encode() + b"/" for path in (ROOT, Path.home()) if path.parent != path),
    b"/Users/", b"/home/", b"/Volumes/", b"/tmp/", b"/var/folders/", b"file:///",
    *(f"/{module}/src/".encode() for module in MODULES.values()),
)


def check_paths(data: bytes, artifact: Path) -> None:
    if any(marker in data for marker in LOCAL_PATHS):
        # Never echo a matched path or private username into a CI log.
        raise ValueError(f"Local path in {artifact.name}")


def check_klib(path: Path, module: str, interop_package: str = "") -> None:
    if not path.is_file():
        raise ValueError(f"Missing required KLIB {path.name}")
    with ZipFile(path) as archive:
        for entry in archive.infolist():
            check_paths(entry.filename.encode(), path)
            check_paths(archive.read(entry), path)
        manifest = archive.read("default/manifest").decode().splitlines()
        if interop_package:
            if f"package={interop_package}" not in manifest:
                raise ValueError(f"Incorrect SwiftPM namespace in {path.name}")
            for line in manifest:
                if line.startswith("compilerOpts=") and re.search(r"-(?:I|F|isystem)\s*/", line):
                    raise ValueError(f"Absolute compiler search path in {path.name}")
        elif f"{module}/src/".encode() not in archive.read("default/ir/strings.knt"):
            raise ValueError(f"Missing relative source paths in {path.name}")


def verify(repo: Path, version: str, group: str) -> None:
    for target in ("iosarm64", "iossimulatorarm64"):
        for artifact, module in MODULES.items():
            name = f"{artifact}-{target}"
            folder = repo / name / version
            check_klib(folder / f"{name}-{version}.klib", module)
            if artifact == "max-cmp-core":
                check_klib(
                    folder / f"{name}-{version}-cinterop-swiftPMImport.klib",
                    module, f"swiftPMImport.{group}.max.cmp.core",
                )
    for path in repo.glob(f"max-cmp*/{version}/*"):
        if path.suffix in {".module", ".json", ".pom"}:
            check_paths(path.read_bytes(), path)


if __name__ == "__main__":
    try:
        verify(Path(sys.argv[1]), sys.argv[2], sys.argv[3])
    except (ValueError, KeyError, BadZipFile) as error:
        raise SystemExit(str(error)) from None
    print("Verified iOS KLIBs, SwiftPM bindings and Maven metadata for local paths")
