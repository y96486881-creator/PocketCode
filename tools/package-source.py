"""Build a deterministic source snapshot without a release APK or signing material."""
import argparse
import hashlib
import json
from pathlib import Path
import runpy
import tempfile
import zipfile
from project_version import NAME as VERSION

ROOT = Path(__file__).resolve().parents[1]
FOLDER = "PocketCode"
NAME = f"PocketCode-{VERSION}-GitHub.zip"
scan = runpy.run_path(str(ROOT / "tools/scan-release.py"))["scan"]
ROOT_FILES = {".gitignore", ".gitattributes", "LICENSE", "NOTICE"}
TREES = {".github", "app", "docs", "libs", "native", "tests", "themes", "third-party", "tools"}
REQUIRED = {"README.md", "LICENSE", "NOTICE", ".github/workflows/ci.yml",
            "app/src/main/AndroidManifest.xml", "app/src/main/assets/runtime.json",
            "libs/SHA256SUMS", "third-party/SHA256SUMS.txt"}
SOURCE_TYPES = {".md", ".yml", ".yaml", ".xml", ".java", ".json", ".py", ".sh",
                ".h", ".cpp", ".c", ".mjs", ".pro", ".txt", ".in", ".svg", ".sha256"}
EXTRA = {"native/spawn/LICENSE", "libs/SHA256SUMS", "tests/view074/SHA256SUMS",
         "tests/view074/spi/META-INF/services/org.robolectric.pluginapi.SdkProvider"}


def sources():
    pinned = {line.split()[1] for line in (ROOT / "libs/SHA256SUMS").read_text().splitlines()}
    for path in sorted(ROOT.rglob("*")):
        rel = path.relative_to(ROOT)
        if rel.parts[0] in {".git", "work", "out"} or "__pycache__" in rel.parts:
            continue
        if path.is_symlink():
            raise ValueError("Source links are unsupported")
        if path.is_dir():
            continue
        if path.parent == ROOT / "libs" and path.name in pinned:
            continue
        if len(rel.parts) == 1:
            ok = path.name in ROOT_FILES or path.suffix == ".md"
        else:
            ok = rel.parts[0] in TREES and (path.suffix in SOURCE_TYPES or rel.as_posix() in EXTRA)
        if not ok:
            raise ValueError("Review unexpected source entry: " + rel.as_posix())
        yield rel.as_posix(), path


def third_party():
    folder = ROOT / "third-party"
    sums = folder / "SHA256SUMS.txt"
    entries = sorted((path.relative_to(folder).as_posix(), path)
                     for path in folder.rglob("*") if path.is_file() and path != sums)
    actual = "".join(f"{hashlib.sha256(path.read_bytes()).hexdigest()}  {name}\n"
                     for name, path in entries)
    if sums.read_text() != actual:
        raise ValueError("Third-party inventory or checksums changed. Review before release.")


def package(output):
    third_party()
    if scan(ROOT)["total"]:
        raise ValueError("Source scan failed. Run tools/scan-release.py . for counts")
    entries = dict(sources())
    if not REQUIRED <= entries.keys():
        raise ValueError("Required publishing files missing")
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output) as tmp:
        archive = Path(tmp) / NAME
        with zipfile.ZipFile(archive, "x") as z:
            for rel, path in entries.items():
                item = zipfile.ZipInfo(f"{FOLDER}/{rel}", (2026, 12, 29, 0, 0, 0))
                item.create_system = 3
                item.external_attr = 0o100644 << 16
                z.writestr(item, path.read_bytes(), compress_type=zipfile.ZIP_DEFLATED, compresslevel=6)
        with zipfile.ZipFile(archive) as z:
            if z.testzip() is not None or len(z.infolist()) != len(entries):
                raise ValueError("ZIP integrity failure")
            for rel, path in entries.items():
                if z.read(f"{FOLDER}/{rel}") != path.read_bytes():
                    raise ValueError("Source changed during packaging")
        result = scan(archive)
        if result["total"] or result["entries"] != len(entries):
            raise ValueError("Archive scan failed")
        digest = hashlib.sha256(archive.read_bytes()).hexdigest()
        checksum = archive.with_suffix(".sha256")
        checksum.write_text(f"{digest}  {NAME}\n")
        archive.replace(output / NAME)
        checksum.replace(output / checksum.name)
    print(json.dumps(dict(file=NAME, sha256=digest, entries=len(entries), findings=result["total"])))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ROOT / "out")
    package(parser.parse_args().output)
