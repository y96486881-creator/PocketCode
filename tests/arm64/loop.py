import sys, os, hashlib, base64, io, tarfile, zipfile, json, threading, subprocess
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
whl='pcdemo-1.0-py3-none-any.whl'
data={'pcdemo.py':b'print("wheel-answer", 6*7)\n',
'pcdemo-1.0.dist-info/METADATA':b'Metadata-Version: 2.1\nName: pcdemo\nVersion: 1.0\n',
'pcdemo-1.0.dist-info/WHEEL':b'Wheel-Version: 1.0\nGenerator: pc\nRoot-Is-Purelib: true\nTag: py3-none-any\n'}
buf=io.BytesIO()
with zipfile.ZipFile(buf,'w') as z:
 for n,b in data.items():z.writestr(n,b)
 z.writestr('pcdemo-1.0.dist-info/RECORD',''.join(n+',,\n' for n in data)+'pcdemo-1.0.dist-info/RECORD,,\n')
wheel=buf.getvalue()
pkg=dict(name='pcdemo',version='1.0.0',main='index.js')
buf=io.BytesIO()
with tarfile.open(fileobj=buf,mode='w:gz') as t:
 for n,b in {'package.json':json.dumps(pkg).encode(),'index.js':b'module.exports=42;'}.items():
  h=tarfile.TarInfo('package/'+n);h.size=len(b);t.addfile(h,io.BytesIO(b))
tgz=buf.getvalue()
class Loop(BaseHTTPRequestHandler):
 def do_GET(self):
  p=self.path.split('?')[0]
  print('GET',p,flush=True)
  if p not in routes:self.send_error(404);return
  content,d=routes[p]
  self.send_response(200);self.send_header('Content-Type',content);self.send_header('Content-Length',str(len(d)));self.end_headers();self.wfile.write(d)
 def log_message(self,*args):pass
with HTTPServer(('127.0.0.1',0),Loop) as http:
 url='http://127.0.0.1:'+str(http.server_port)
 pkg['dist']={'tarball':url+'/pcdemo.tgz','integrity':'sha512-'+base64.b64encode(hashlib.sha512(tgz).digest()).decode()}
 routes={'/simple/pcdemo/':('text/html',f'<a href="/{whl}#sha256={hashlib.sha256(wheel).hexdigest()}">{whl}</a>'.encode()),'/'+whl:('application/octet-stream',wheel),
 '/pcdemo':('application/json',json.dumps({'name':'pcdemo','dist-tags':{'latest':'1.0.0'},'versions':{'1.0.0':pkg}}).encode()),'/pcdemo.tgz':('application/octet-stream',tgz)}
 if len(sys.argv)>1 and sys.argv[1]=='--serve':
  # Repackage the exact bundled scripts for an offline same-version upgrade.
  core=Path(os.environ['PYTHONHOME']).parent
  wheelname='pip-26.3.1-py3-none-any.whl'
  buf=io.BytesIO()
  with zipfile.ZipFile(buf,'w',zipfile.ZIP_DEFLATED) as z:
   names=[]
   for p in sorted((core/'pip').rglob('*')):
    if p.is_file() and p.name!='RECORD':
     n=str(p.relative_to(core/'pip'))
     z.write(p,n)
     names.append(n)
   record='pip-26.3.1.dist-info/RECORD'
   z.writestr(record,''.join(n+',,\n' for n in names+[record]))
  raw=buf.getvalue()
  routes['/simple/pip/']=('text/html',f'<a href="/{wheelname}#sha256={hashlib.sha256(raw).hexdigest()}">{wheelname}</a>'.encode())
  routes['/'+wheelname]=('application/octet-stream',raw)
  buf=io.BytesIO()
  with tarfile.open(fileobj=buf,mode='w:gz',compresslevel=1) as tf:
   tf.add(core/'npm','package')
  raw=buf.getvalue()
  npm=json.loads((core/'npm/package.json').read_text())
  npm['dist']={'tarball':url+'/npm.tgz','integrity':'sha512-'+base64.b64encode(hashlib.sha512(raw).digest()).decode()}
  version=npm['version']
  routes['/npm']=('application/json',json.dumps({'name':'npm','dist-tags':{'latest':version},'versions':{version:npm}}).encode())
  routes['/npm/latest']=('application/json',json.dumps(npm).encode())
  routes['/npm.tgz']=('application/octet-stream',raw)
  print(url,flush=True)
  http.serve_forever()
 threading.Thread(target=http.serve_forever,daemon=True).start()
 for cmd in [['pip','install','--no-cache-dir','--index-url',url+'/simple','pcdemo==1.0'],['python3','-m','pcdemo'],['npm','install','--registry='+url,'--fetch-retries=0','pcdemo@1.0.0'],['node','-e',"console.log('js-answer',require('pcdemo'))"]]:
  print('$',' '.join(cmd),flush=True)
  print('exit',subprocess.run(cmd,timeout=24).returncode,flush=True)
 http.shutdown()
