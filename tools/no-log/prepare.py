"""Produce PocketCode's local no-log OkHttp from the pinned 1.1.0 input. JDK 17."""
from pathlib import Path
import hashlib, subprocess, sys, tempfile, zipfile

SOURCE = 'b1050081b14bb7a3a7e55a4d3ef01b5dcfabc453b4573a4fc019767191d5f4e0'
ADAPTER = 'okhttp3/internal/platform/android/AndroidLog.class'

def prepare(original, dest):
    if hashlib.sha256(original.read_bytes()).hexdigest() != SOURCE or dest.exists():
        raise SystemExit('Provide the original pinned upstream JAR and a new output path')
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run(['javac', '--release', '11', '-encoding', 'UTF-8', '-d', tmp,
                        Path(__file__).with_name('AndroidLog.java')], check=True)
        replacement = (Path(tmp) / ADAPTER).read_bytes()
        with zipfile.ZipFile(original) as src, zipfile.ZipFile(dest, 'x') as dst:
            if src.namelist().count(ADAPTER) != 1:
                raise SystemExit('Missing original adapter')
            for info in src.infolist():
                entry = info.filename
                data = replacement if entry == ADAPTER else src.read(info)
                dst.writestr(info, data)
        with zipfile.ZipFile(original) as src, zipfile.ZipFile(dest) as dst:
            if src.namelist() != dst.namelist() or [n for n in src.namelist()
                    if dst.read(n) != src.read(n)] != [ADAPTER]:
                raise SystemExit('Unexpected JAR changes')
    print(hashlib.sha256(dest.read_bytes()).hexdigest(), dest.name)

if __name__ == '__main__':
    prepare(Path(sys.argv[1]), Path(sys.argv[2]))
