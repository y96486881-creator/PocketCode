"""Read AArch64 dynamic tables directly from PT_DYNAMIC, including stripped binaries."""
import struct,hashlib,mmap
SYSTEM={'libc.so','libdl.so','libm.so','liblog.so','libandroid.so','libz.so'}
def require(test,msg):
 if not test: raise ValueError(msg)
def digest(f):
 h=hashlib.sha256()
 with f.open('rb') as s:
  for b in iter(lambda:s.read(1048576),b''):h.update(b)
 return h.hexdigest()
def elf(f):
 with f.open('rb') as src,mmap.mmap(src.fileno(),0,access=mmap.ACCESS_READ) as data:
  require(data[:6]==b'\x7fELF\x02\x01' and struct.unpack_from('<HH',data,16)==(3,183),f)
  ph=struct.unpack_from('<Q',data,32)[0];stride,count=struct.unpack_from('<HH',data,54)
  segs=[struct.unpack_from('<IIQQQQQQ',data,ph+i*stride) for i in range(count)]
  loads=[s for s in segs if s[0]==1]
  require(loads and all(s[-1]>=16384 and s[-1]%16384==0 and (s[2]-s[3])%16384==0 for s in loads),'16K '+str(f))
  tags=[]
  for s in segs:
   if s[0]!=2:continue
   for off in range(s[2],s[2]+s[5],16):
    t,v=struct.unpack_from('<QQ',data,off)
    if not t:break
    tags.append((t,v))
  def values(tag):
   ret=[]
   for t,v in tags:
    if t!=tag:continue
    va=dict(tags)[5]
    base=next(s[2]+va-s[3] for s in loads if s[3]<=va<s[3]+s[5])
    ret.append(data[base+v:data.find(b'\0',base+v)].decode())
   return ret
  return dict(needed=values(1),soname=(values(14) or [''])[0],align=min(s[-1] for s in loads),bytes=len(data),sha256=digest(f))
