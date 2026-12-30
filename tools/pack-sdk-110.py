"""Rebuild the pinned data-only ZIP using original, locally supplied archives."""
import argparse, zipfile, subprocess, tempfile, hashlib, json, shutil, re, os
from pathlib import Path
from elf090 import digest, require

root=Path(__file__).resolve().parents[1]
manifest=json.loads((root/'app/src/main/assets/runtime.json').read_bytes())['sdk']
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('jdk',type=Path,help='pinned arm64 openjdk-17 deb')
parser.add_argument('platform',type=Path,help='API 36 rev 2 ZIP')
parser.add_argument('build_tools',type=Path,help='Linux build-tools 36.0.0 ZIP')
parser.add_argument('out',type=Path)
a=parser.parse_args()
for path,name in [(a.jdk,'openjdk-17_17.0.21.1_aarch64.deb'),(a.platform,'platform-36_r02.zip'),(a.build_tools,'build-tools_r36_linux.zip')]:
    require([digest(path),path.stat().st_size]==manifest['downloads'][name],name)
require(not a.out.exists(),'choose a new output file')
modules=re.search(r'String MODULES\s*=\s*"([a-z.,_]+)"',(root/'app/src/main/java/dev/spike/codex/SdkDownload.java').read_text())[1]
with tempfile.TemporaryDirectory(dir=a.out.parent) as tmp:
    base=Path(tmp)
    subprocess.run(['dpkg-deb','--extract',a.jdk,base/'deb'],check=True)
    jdk=base/'deb/data/data/com.termux/files/usr/lib/jvm/java-17-openjdk'
    subprocess.run(['jlink','--module-path',jdk/'jmods','--add-modules',modules,'--no-header-files','--no-man-pages','--strip-java-debug-attributes','--compress=2','--exclude-files=glob:**/bin/*,glob:**/*.so,glob:**/lib/jspawnhelper,glob:**/lib/jexec','--output',base/'jdk'],check=True)
    files={'platforms/android-36/android.jar':(a.platform,'android-36/android.jar')}
    for n in ['d8.jar','apksigner.jar']:files['build-tools/36.0.0/lib/'+n]=(a.build_tools,'android-16/lib/'+n)
    archive=base/'payload.zip'
    with zipfile.ZipFile(archive,'w') as result:
        for k in sorted(manifest['entries'],key=lambda k:Path(k).parts):
            if k in files:
                path,member=files[k]
                with zipfile.ZipFile(path) as z:data=z.read(member)
            else:
                path=(base/k).resolve(strict=True)
                require(path.is_relative_to((base/'jdk').resolve()),k)
                data=path.read_bytes()
            require([hashlib.sha256(data).hexdigest(),len(data)]==manifest['entries'][k] and not data.startswith(b'\x7fELF'),k)
            result.writestr(zipfile.ZipInfo('payload/'+k),data,compress_type=zipfile.ZIP_DEFLATED,compresslevel=6)
    require(digest(archive)==manifest['sha256'],'ZIP encoder differs. Match Python and zlib versions.')
    with a.out.open('xb') as out,archive.open('rb') as src:shutil.copyfileobj(src,out)
print(json.dumps(dict(sha256=digest(a.out),bytes=a.out.stat().st_size,entries=len(manifest['entries'])),indent=2))
