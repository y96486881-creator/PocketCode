"""Fetch or verify pinned JVM dependencies. Never run downloaded code before verification."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
from urllib.parse import urlparse

ROOT = Path(__file__).resolve().parents[1]
LIBS = ROOT / "libs"


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def jars():
    rows = json.loads((ROOT / "third-party/inventory.json").read_text())["java"]
    pins = {name: digest for digest, name in
            (line.split() for line in (LIBS / "SHA256SUMS").read_text().splitlines())}
    if len(rows) != len(pins) or set(pins) != {r["artifact"] for r in rows}:
        raise SystemExit("Inconsistent JAR inventory")
    for row in rows:
        name = row["artifact"]
        url = row["maven_pom"].removesuffix(".pom") + ".jar"
        if (urlparse(url).netloc != "repo.maven.apache.org" or
                not url.startswith("https://repo.maven.apache.org/maven2/") or
                Path(urlparse(url).path).name != name or
                row.get("upstreamSha256", row["sha256"]) != pins[name]):
            raise SystemExit("Inconsistent upstream entry: " + name)
        yield name, pins[name], url


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fetch", action="store_true", help="download missing JARs from Maven Central")
    options = parser.parse_args()
    inputs = list(jars())
    if set(p.name for p in LIBS.glob("*.jar")) - {name for name, _, _ in inputs}:
        raise SystemExit("Unexpected JAR in libs/")
    for name, digest, url in inputs:
        dest = LIBS / name
        if not dest.exists() and options.fetch:
            with tempfile.TemporaryDirectory(dir=LIBS) as tmp:
                target = Path(tmp) / name
                subprocess.run(["curl", "--disable", "--fail", "--silent", "--show-error",
                                "--proto", "=https", "--retry", "2", "--max-time", "90",
                                "--output", str(target), url], check=True)
                if sha(target) != digest:
                    raise SystemExit("Unexpected upstream digest: " + name)
                os.replace(target, dest)
        if not dest.is_file():
            raise SystemExit("Missing " + name + ". Run python3 tools/dependencies.py --fetch")
        if dest.is_symlink() or sha(dest) != digest:
            raise SystemExit("Review local dependency: " + name)
    print("Verified", len(inputs), "JARs")


if __name__ == "__main__":
    main()
