"""Embedded CLI subset. No executable scripts in shared storage."""
import os, shutil, stat, sys, zipfile
from pathlib import Path

tool, *args = sys.argv[1:]
if not args or args[0] == '--help':
    print({'diff':'diff [-u] A B', 'patch':'patch [-pN] [-R] [--dry-run] [-i FILE]',
           'zip':'zip [-r] ARCHIVE PATH...', 'unzip':'unzip [-l|-o|-n] ARCHIVE [-d DIR]',
           'tar':'tar -cf|-tf|-xf ARCHIVE [PATH...]'}[tool])
    sys.exit(0 if args else 2)
if tool == 'diff':
    if args[0] == '-u': args.pop(0)
    if len(args) != 2: sys.exit('diff [-u] A B')
    os.execvp('git',['git','diff','--no-index','--no-ext-diff','--no-textconv','--',*args])
if tool == 'patch':
    opts=[]; source=[]
    while args:
        value=args.pop(0)
        if value == '-i': source=[args.pop(0)]
        elif value == '--dry-run': opts.append('--check')
        elif value == '-R': opts.append('-R')
        elif value.startswith('-p') and value[2:].isdigit(): opts.append(value)
        elif value=='-p': opts.append('-p'+str(int(args.pop(0))))
        else: sys.exit('unsupported patch option')
    os.execvp('git',['git','apply',*opts,'--',*source])
if tool == 'tar':
    if os.path.exists('/system/bin/tar'): os.execv('/system/bin/tar',['tar',*args])
    import tarfile
    flags=args.pop(0).lstrip('-'); archive=args.pop(0)
    if 'c' in flags:
        with tarfile.open(archive,'w:gz' if 'z' in flags else 'w') as t:
            for path in args:t.add(path)
    elif 't' in flags or 'x' in flags:
        with tarfile.open(archive,'r:*') as t:
            if 't' in flags:t.list()
            else:t.extractall(filter='data')
    else:sys.exit('unsupported tar flags')
    sys.exit(0)

def safe(name):
    p=Path(name)
    if not p.parts or p.is_absolute() or '..' in p.parts or '\\' in name or ':' in name:raise ValueError('unsafe path')
    return p

def write():
    recursive=False
    while args and args[0].startswith('-'):
        flag=args.pop(0)
        if flag not in ('-r','-q','-rq','-qr'):raise ValueError('unsupported zip option')
        recursive |= 'r' in flag
    archive=Path(args.pop(0))
    if not args:raise ValueError('missing source')
    if not archive.suffix:archive=archive.with_suffix('.zip')
    if archive.is_symlink():raise ValueError('symlink')
    with zipfile.ZipFile(archive,'x',zipfile.ZIP_DEFLATED) as z:
        for arg in args:
            base=Path(arg)
            if base.is_symlink() or not base.exists():raise ValueError('invalid source')
            if base.is_dir() and not recursive:raise ValueError('use zip -r')
            for path in base.rglob('*') if base.is_dir() else [base]:
                if path.is_symlink() or path.resolve()==archive.resolve():continue
                if not (path.is_file() or path.is_dir()):continue
                name=path if not base.is_absolute() else Path(base.name)/path.relative_to(base)
                z.write(path,safe(str(name)))

def extract():
    root=Path.cwd(); flags=''; archive=None
    while args:
        arg=args.pop(0)
        if arg=='-d':root=Path(args.pop(0)).absolute()
        elif arg.startswith('-') and not set(arg[1:])-set('qoln'):flags+=arg[1:]
        elif archive is None:archive=arg
        else:raise ValueError('unsupported unzip option')
    if root.resolve()!=root:raise ValueError('unsafe destination')
    with zipfile.ZipFile(archive) as z:
        if len(z.filelist)>12000 or sum(f.file_size for f in z.filelist)>768*1024*1024:raise ValueError('archive too large')
        for f in z.infolist():
            if 'l' in flags:print(f.file_size,f.filename);continue
            dest=root/safe(f.filename)
            if dest.resolve()!=dest or stat.S_ISLNK(f.external_attr>>16):raise ValueError('symlink')
            if f.is_dir():dest.mkdir(exist_ok=True,parents=True);continue
            dest.parent.mkdir(exist_ok=True,parents=True)
            if dest.exists() and 'o' not in flags:continue
            with z.open(f) as src,open(dest,'wb' if 'o' in flags else 'xb') as out:shutil.copyfileobj(src,out)
try:
    write() if tool=='zip' else extract()
except (OSError,ValueError,IndexError,zipfile.BadZipFile) as e:
    sys.exit(tool+' failed: '+str(e))
