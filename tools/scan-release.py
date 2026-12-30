"""Count only. Never print matching tokens, local identities or file content."""
from pathlib import Path
from zipfile import ZipFile
import argparse, hashlib, io, json, re, sys
sys.dont_write_bytecode = True
from release_refs import RULES as REFS

SIGNALS = {
    'machinePath': rb'(?:/(?:root|Users|home)/[A-Za-z0-9._-]|[a-zA-Z]:\\Users\\|/sdcard/(?:Download|Documents)/[^\x00\n ]+)',
    'exampleHost': rb'\b(?:example\.(?:com|org|invalid)|(?:://|@)[a-z0-9.-]+\.invalid)\b',
    'tokenShape': rb'\b(?:sk-[A-Za-z0-9_-]{10,}|gh[pousr]_[A-Za-z0-9]{24,}|github_pat_[A-Za-z0-9_]{32,}|AKIA[0-9A-Z]{16})',
    'privatePem': rb'-{5}BEGIN (?:RSA |EC |OPENSSH |DSA |ENCRYPTED )?PRIVATE KEY-{5}\s+[A-Za-z0-9+/]{36}',
    'embeddedSecret': rb'''(?i)(?:api[_-]?key|access[_-]?token|key_pass|storepass|password)\s*[:=]\s*["'][a-z0-9/_+.=-]{12,}["']''',
    'debugOutput': rb'\b(?:android\.util\.Log\.|System\.out\.print|printStackTrace\()|android:debuggable="true"',
}
RULES={k:re.compile(v) for k,v in SIGNALS.items()}
RULES.update(REFS)
BANNED=re.compile(r'(?i)(?:\.(?:jks|keystore|p12|pfx|key|idsig|pk8|pass)|(?:^|/)(?:auth\.json|config\.toml|history_index\.json|\.env(?:\..+)?|local\.properties|id_rsa|id_ed25519|credentials\.json))$')

def digest(data):return hashlib.sha256(data).hexdigest()

def scan(path):
    root=Path(__file__).resolve().parents[1]
    manifest=json.loads((root/'app/src/main/assets/runtime.json').read_bytes())
    payload={}; checked=[]
    report=dict(entries=0,checkedBytes=0,blockedFilenames=0,signals={k:0 for k in RULES},pinnedBinaryDigests={})
    def accept(name, data):
        report['entries']+=1
        report['checkedBytes']+=len(data)
        if BANNED.search(name) or '..' in Path(name).parts or name.startswith('/') or name.startswith('.pocketcode-build/'):report['blockedFilenames']+=1
        if name.endswith("assets/scripts.zip"):
            with ZipFile(io.BytesIO(data)) as pack:
                if len(pack.namelist())!=len(set(pack.namelist())):raise ValueError("duplicate script")
                for member in pack.namelist():accept(member,pack.read(member))
                report["scriptEntries"]=len(pack.namelist())
            return
        # Reviewed runtime and JVM packages are pinned by digest. Separately inspect key material in these inputs.
        if name.endswith(('.jar','.so')):
            report['pinnedBinaryDigests'][name]=digest(data)
            checked.append((name,digest(data)))
            if name.endswith('.jar'):
                # The optional SDK archive is separately hash-verified, including every entry.
                # Count compiler metadata and platform API declarations apart from app references.
                # A similarly named JAR in source or APK must still pass the application rules.
                symbols=report['signals']
                if name in payload and name in ('payload/platforms/android-36/android.jar',
                                                'payload/build-tools/36.0.0/lib/d8.jar'):
                    symbols=report.setdefault('pinnedSdkPlatformSymbols',{}).setdefault(name,dict.fromkeys(REFS,0))
                with ZipFile(io.BytesIO(data)) as z:
                    for member in z.namelist():
                        if BANNED.search(member):report['blockedFilenames']+=1
                        item=z.read(member)
                        report['signals']['privatePem']+=len(RULES['privatePem'].findall(item))
                        # The Maven input contains the upstream Android logging bridge.
                        # Count that one class separately only for the exact local input.
                        # The APK must pass the normal DEX check after replacing this class.
                        target=symbols
                        if (path.is_dir() and name=='libs/okhttp-4.12.0.jar'
                                and member=='okhttp3/internal/platform/android/AndroidLog.class'
                                and checked[-1][1]=='b1050081b14bb7a3a7e55a4d3ef01b5dcfabc453b4573a4fc019767191d5f4e0'):
                            target=report.setdefault('pinnedUpstreamAdapter',dict.fromkeys(REFS,0))
                        for key,rule in REFS.items():target[key]+=len(rule.findall(item))
            else:
                report['signals']['privatePem']+=len(RULES['privatePem'].findall(data))
                for key,rule in REFS.items():report['signals'][key]+=len(rule.findall(data))
            return
        for k,rule in RULES.items():
            if k=='debugOutput' and not ('/app/src/' in '/'+name or name.endswith(('.dex','AndroidManifest.xml'))):continue
            report['signals'][k]+=len(rule.findall(data))
        if name.endswith(('.arsc','.xml')) and b'\0/\0' in data:
            for k,rule in RULES.items():report['signals'][k]+=len(rule.findall(data.replace(b'\0',b'')))
    if path.is_dir():
        for f in sorted(path.rglob('*')):
            rel = f.relative_to(path)
            if rel.parts[0] in {'.git','work','out'} or '__pycache__' in rel.parts:continue
            if f.is_symlink():raise ValueError('symbolic link')
            if f.is_file():accept(rel.as_posix(),f.read_bytes())
    else:
        with ZipFile(path) as z:
            if len(set(z.namelist()))!=len(z.namelist()):raise ValueError('duplicate entry')
            if any(n.startswith('payload/') for n in z.namelist()):
                sdk=manifest['sdk']
                if path.stat().st_size!=sdk['size'] or digest(path.read_bytes())!=sdk['sha256']:raise ValueError('SDK archive SHA-256 mismatch')
                payload={'payload/'+n:row for n,row in sdk['entries'].items()}
                if set(payload)!=set(z.namelist()):raise ValueError('SDK file set')
                report['sdkArchiveSha256']=sdk['sha256']
                report['sdkEntriesVerified']=len(payload)
            for item in z.infolist():
                if item.is_dir():continue
                data=z.read(item)
                if payload and ((item.external_attr>>28)==10 or data.startswith(b'\x7fELF') or payload[item.filename]!=[digest(data),len(data)]):raise ValueError('invalid SDK item')
                accept(item.filename,data)
    if report['entries']==0:
        raise ValueError("No files scanned")
    allowed={key:val['sha256'] for key,val in manifest['files'].items()}
    for line in (root/'libs/SHA256SUMS').read_text().splitlines():
        checksum,name=line.split();allowed[name]=checksum
    report['unverifiedBinary']=sum((payload[k][0] if k in payload else allowed.get(Path(k).name))!=v for k,v in checked)
    report['total']=report['unverifiedBinary']+sum(report['signals'].values())+report['blockedFilenames']
    return report

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('inputs',nargs='*',type=Path,default=[Path(__file__).resolve().parents[1]])
    parser.add_argument('--baseline',action='store_true')
    args=parser.parse_args();reports={file.name or '.':scan(file) for file in args.inputs}
    print(json.dumps(reports,ensure_ascii=False,indent=2))
    if not args.baseline and any(r['total'] for r in reports.values()):raise SystemExit(1)
