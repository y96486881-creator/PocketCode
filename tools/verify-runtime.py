"""Verify exactly the APK-pinned manifest and the actual ELF dependency graph."""
from pathlib import Path
import sys,hashlib,json,zipfile,re
from elf090 import require,digest,elf,SYSTEM
root=Path(__file__).resolve().parents[1]
folder,assets=map(Path,sys.argv[1:3])
src=root/'app/src/main'
pin=re.search('PIN\\s*=\\s*"([0-9a-f]{64})"',(src/'java/dev/spike/codex/RuntimeLayer.java').read_text()).group(1)
require(pin==digest(assets/'runtime.json')==digest(src/'assets/runtime.json'),'manifest SHA-256')
meta=json.loads((assets/'runtime.json').read_bytes())
require(meta['version']==2 and meta['revision']=='1.1.0','schema')
files,aliases=meta['files'],meta['aliases']
require('libcodexhost.so' in files and aliases.get('codex-code-mode-host')=='libcodexhost.so','code-mode host mapping')
HOST_SHA='4122682b3d0606e3136163fdd2afeaaddb61141ac6f8104a08013a27d5470d73'
require(files['libcodexhost.so']['sha256']==HOST_SHA and files['libcodexhost.so']['align']==16384,'0.8.0 host baseline and ELF alignment')
require(set(files)=={p.name for p in folder.iterdir()},'unexpected or missing native files')
require(set(aliases.values())|set(meta['extensions'].values())|set(meta['nodeRuntime'])|set(meta['sdk']['jdkLinks'].values())|set(meta['sdk']['commands'].values())|set(meta['sdk']['launchers'])|{'libtermuxshim.so','libselfexe.so'}==set(files),'unmapped input')
require(all(re.fullmatch(r'[a-zA-Z0-9_.+-]{1,90}',k) and k not in ('.','..') for k in [*aliases,*meta['extensions']]),'unsafe alias')
graph={};providers={}
for n,spec in files.items():
 f=folder/n
 require(re.fullmatch(r'lib[a-zA-Z0-9_]+\.so',n) and not f.is_symlink(),'filename '+n)
 actual=elf(f)
 require(all(spec[k]==v for k,v in actual.items()),'ELF mismatch '+n)
 soname=actual['soname']
 if soname:
  require(soname not in providers,'duplicate SONAME '+soname)
  providers[soname]=n
 graph[n]={}
 for dep in actual['needed']:
  if dep in SYSTEM:graph[n][dep]='Android';continue
  provider=aliases.get(dep)
  require(provider in files,'missing '+n+' -> '+dep)
  require(files[provider]['soname'] in ('',dep),'incompatible '+dep)
  graph[n][dep]=provider
require(meta['shimSha256']==files['libtermuxshim.so']['sha256'],'shim')
require(meta['caSha256']==digest(assets/'cert.pem'),'CA')
require(meta['archiveSha256']==digest(assets/'scripts.zip'),'scripts digest')
entries=meta['entries']
with zipfile.ZipFile(assets/'scripts.zip') as z:
 require(len(z.namelist())==len(entries) and set(z.namelist())==set(entries),'archive entries')
 for item in z.infolist():
  p=item.filename;b=z.read(item)
  require(not p.startswith('/') and '..' not in p.split('/') and '\\' not in p and not item.is_dir() and (item.external_attr>>28)!=10,'unsafe entry')
  require(not b.startswith(b'\x7fELF') and hashlib.sha256(b).hexdigest()==entries[p],p)
print(json.dumps(dict(manifest=pin,version=2,revision=meta['revision'],arm64=len(files),elf16k=True,sha256=True,missing=[],codeModeHostPresent=True,codeModeHostSha256=HOST_SHA,extensions=len(meta['extensions']),scripts=len(entries),dependencies=graph),indent=2))
