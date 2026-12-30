"""Restage non-executable build inputs from a signed PocketCode release matching this runtime manifest."""
from pathlib import Path
import sys,zipfile,tempfile,shutil,subprocess,json,hashlib
from elf090 import require,digest
root=Path(__file__).resolve().parents[1]
manifest=root/'app/src/main/assets/runtime.json'
spec=json.loads(manifest.read_bytes())
apk,dest=map(Path,sys.argv[1:3])
require(not dest.exists(),'use a new destination')
with apk.open('rb') as handle:
 require(hashlib.file_digest(handle,'sha256').hexdigest()=='0338e158c1acb41873d275de33aa928dd50484a5a88d5290b1791711019857b1','expected original PocketCode 1.7.3 ARM64 release')
dest.parent.mkdir(parents=True,exist_ok=True)
with tempfile.TemporaryDirectory(dir=dest.parent) as tmp,zipfile.ZipFile(apk) as z:
 stage=Path(tmp)/'runtime';so=stage/'arm64-v8a';so.mkdir(parents=True)
 require(z.read('assets/runtime.json')==manifest.read_bytes(),'wrong manifest')
 require({x for x in z.namelist() if x.endswith('.so')}=={'lib/arm64-v8a/'+n for n in spec['files']},'native set')
 for name in spec['files']:
  with z.open('lib/arm64-v8a/'+name) as inp,(so/name).open('wb') as out:shutil.copyfileobj(inp,out,1048576)
  (so/name).chmod(0o600)  # packaging inputs only, never execute from the staging directory
 for name in ['cert.pem','runtime.json','scripts.zip']:(stage/name).write_bytes(z.read('assets/'+name))
 subprocess.run([sys.executable,root/'tools/verify-runtime.py',so,stage],check=True)
 pytest=z.read('assets/pytest.zip')
 require(hashlib.sha256(pytest).hexdigest()=='fa21c848ed85f30c58a3670a5509a9cdfaea310985dee114c194b888f71993b0','pytest snapshot')
 (stage/'pytest.zip').write_bytes(pytest)
 shutil.copyfile(stage/'cert.pem',stage/'cacerts.pem')
 stage.rename(dest)
