"""Rebuild from verified, universal pure-Python wheels only. Keep license metadata."""
import hashlib,sys,zipfile,json
from pathlib import Path
root=Path(__file__).resolve().parents[1]
pins=json.loads((root/'third-party/pytest-140.json').read_text())
(root/'work').mkdir(exist_ok=True)
with zipfile.ZipFile(root/'work/pytest.zip','x') as out:
 for name,digest in sorted(pins.items()):
  wheel=Path(sys.argv[1])/name
  if not name.endswith('-py3-none-any.whl') or hashlib.sha256(wheel.read_bytes()).hexdigest()!=digest:raise ValueError(name)
  with zipfile.ZipFile(wheel) as wh:
   for i in wh.infolist():
    b=wh.read(i)
    if b.startswith(b'\x7fELF') or '..' in Path(i.filename).parts or i.filename.startswith('/'):raise ValueError(i.filename)
    if not i.is_dir():out.writestr(zipfile.ZipInfo(i.filename),b,compress_type=8,compresslevel=9)
