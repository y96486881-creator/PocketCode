import urllib.request as url,xml.etree.ElementTree as et,zipfile,shutil,os,concurrent.futures,time
from pathlib import Path
central='https://repo.maven.apache.org/maven2/'
def fetch(spec):
 g,n,v,*ext=spec.split(':');ext=ext[0] if ext else 'jar';u=('https://dl.google.com/dl/android/maven2/' if ext=='aar' or n in ('monitor','annotation','annotation-jvm','espresso-idling-resource','tracing','core','core-ktx') else central)+g.replace('.','/')+'/'+n+'/'+v+'/'+n+'-'+v+'.'+ext
 f=Path(u.split('/')[-1]);
 for i in range(3):
  try:
   if not f.exists():
    with url.urlopen(u,timeout=45) as r,open(str(f)+'.tmp','wb') as stream:shutil.copyfileobj(r,stream)
    os.replace(str(f)+'.tmp',f)
   break
  except Exception as e:
   if i==2:print('failed',spec,e);return []
 if ext=='aar':Path(n+'.jar').write_bytes(zipfile.ZipFile(f).read('classes.jar'))
 if ext!='pom':return []
 a=et.parse(f);out=[]
 for d in a.findall('./{*}dependencies/{*}dependency'):
  if d.findtext('{*}scope')=='test' or d.findtext('{*}optional')=='true':continue
  name=d.findtext('{*}artifactId');ver=d.findtext('{*}version','')
  if '$' in ver or not ver:print('prop',name,ver);continue
  out.append(':'.join([d.findtext('{*}groupId'),name,ver,d.findtext('{*}type','jar')]))
 return out
if __name__=='__main__':
 wanted={'org.robolectric:robolectric:4.14.1','junit:junit:4.13.2','org.robolectric:android-all-instrumented:9-robolectric-4913185-2-i7','com.google.guava:failureaccess:1.0.2','org.ow2.asm:asm-tree:9.7.1'};seen=set()
 with concurrent.futures.ThreadPoolExecutor(8) as e:
  while wanted:
   seen.update(wanted);fs=[e.submit(fetch,a) for a in wanted];poms=[e.submit(fetch,':'.join(a.split(':')[:3])+':pom') for a in wanted];wanted={v for p in poms for v in p.result()}-seen
   print('depth',len(seen),len(wanted),flush=True)
