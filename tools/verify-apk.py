"""Read back the SDK package, verify all native inputs and ZIP offsets, emit a JSON receipt."""
import hashlib,zlib,io,json,os,struct,subprocess,sys,zipfile
from pathlib import Path
sys.dont_write_bytecode = True
from release_refs import RULES as REFS
from project_version import NAME, CODE

root=Path(__file__).resolve().parents[1]
bt=Path(os.environ['BUILD_TOOLS']); apk=Path(sys.argv[1]); meta=json.loads((root/'app/src/main/assets/runtime.json').read_bytes())
HOST_SHA='4122682b3d0606e3136163fdd2afeaaddb61141ac6f8104a08013a27d5470d73'

def require(ok,label):
    if not ok:raise SystemExit('failed: '+label)

def hash_stream(f):
    h=hashlib.sha256()
    for block in iter(lambda:f.read(1048576),b''):h.update(block)
    return h.hexdigest()

def sdk(name):return bt/(name+('.exe' if os.name=='nt' else ''))
subprocess.run([sdk('zipalign'),'-c','-P','16','4',apk],check=True)
manifest=subprocess.check_output([sdk('aapt2'),'dump','badging',apk],text=True)
for flag in ["name='dev.spike.codex'",f"versionCode='{CODE}'",f"versionName='{NAME}'","minSdkVersion:'26'","targetSdkVersion:'36'"]:
    require(flag in manifest,flag)
tree=subprocess.check_output([sdk('aapt2'),'dump','xmltree',apk,'--file','AndroidManifest.xml'],text=True)
require(any('extractNativeLibs' in line and ('0xffffffff' in line or 'true' in line) for line in tree.splitlines()),'extractNativeLibs')
require(any('windowSoftInputMode' in line and line.endswith(('=0x00000013','=0x13','=19')) for line in tree.splitlines()),'IME mode')
require(any('enableOnBackInvokedCallback' in line and ('0xffffffff' in line or 'true' in line) for line in tree.splitlines()),'predictive back')
with apk.open('rb') as f:whole=hash_stream(f)
receipt={'file':apk.name,'version':NAME,'versionCode':CODE,'minSdk':26,'targetSdk':36,'package':'dev.spike.codex',
         'bytes':apk.stat().st_size,'sha256':whole,'deviceInstallTest':False,'providerTest':False,'zipalign16k':True,
         'caSha256':meta['caSha256'],'arm64':{}}
receipt.update(extractNativeLibs=True,signatureVerified=False)
if '--unsigned' not in sys.argv:
 import re
 signer=['java','-Xmixed','-jar',os.environ['APKSIGNER_JAR']] if os.getenv('APKSIGNER_JAR') else [sdk('apksigner')]
 cert=subprocess.check_output(signer+['verify','--verbose','--print-certs',apk],text=True)
 hashes=re.findall(r'(?m)^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)$',cert)
 require(hashes==['03f529b57645116162220b0fba0737ffb796309826ceecd4d745e5456e02cdd2'],'signature')
 require(all(('Verified using v%d scheme'%v) in cert and
             any(('Verified using v%d scheme'%v) in line and line.endswith(': true')
                 for line in cert.splitlines()) for v in (2,3)), 'v2/v3 signatures')
 receipt.update(signerSha256=hashes[0],signatureVerified=True)
with zipfile.ZipFile(apk) as z,apk.open('rb') as data:
    require(len(z.namelist())==len(set(z.namelist())),'duplicate entry')
    paths=['lib/arm64-v8a/'+name for name in meta['files']]
    require(set(i for i in z.namelist() if i.endswith('.so'))==set(paths),'native file set')
    for path in paths:
        item=z.getinfo(path);name=Path(path).name
        with z.open(path) as f:digest=hash_stream(f)
        require(digest==meta['files'][name]['sha256'],name)
        data.seek(item.header_offset+26);a,b=struct.unpack('<HH',data.read(4));offset=item.header_offset+30+a+b
        # Android extracts compressed entries. Alignment applies to the ELF PT_LOADs.
        require(item.compress_type==zipfile.ZIP_DEFLATED,'compression '+name)
        with z.open(path) as lib:
            header=lib.read(64)
            require(header[:6]==b'\x7fELF\x02\x01' and struct.unpack_from('<H',header,18)[0]==183,name)
            off=struct.unpack_from('<Q',header,32)[0]
            stride,num=struct.unpack_from('<HH',header,54)
            lib.seek(off)
            loads=0
            for _ in range(num):
                kind,flags,at,addr,phys,fs,ms,align=struct.unpack_from('<II6Q',lib.read(stride))
                if kind!=1:continue
                require(align>=16384 and align%16384==0 and (at-addr)%16384==0,'ELF alignment '+name)
                loads+=1
            require(loads>0,'ELF segments '+name)
        if '--recompress' in sys.argv:
            c=zlib.compressobj(6,zlib.DEFLATED,-15)
            data.seek(offset)
            size=0
            with z.open(path) as lib:
                for block in iter(lambda:lib.read(1048576),b''):
                    out=c.compress(block)
                    require(data.read(len(out))==out,'level 6 '+name)
                    size+=len(out)
            out=c.flush()
            require(data.read(len(out))==out and size+len(out)==item.compress_size,'level 6 end '+name)
        receipt['arm64'][name]={'offset':offset,'sha256':digest,'loads':loads,'compressed':item.compress_size,'raw':item.file_size}
    receipt.update(elf16k=True,compression='DEFLATE',level6Reproduced='--recompress' in sys.argv)
    require(hashlib.sha256(z.read('assets/cert.pem')).hexdigest()==receipt['caSha256'],'CA')
    require(z.read('assets/runtime.json')==(root/'app/src/main/assets/runtime.json').read_bytes(),'runtime aliases')
    require(hashlib.sha256(z.read('assets/scripts.zip')).hexdigest()==meta['archiveSha256'],'script snapshot')
    require(hashlib.sha256(z.read('assets/pytest.zip')).hexdigest()=='fa21c848ed85f30c58a3670a5509a9cdfaea310985dee114c194b888f71993b0','pytest digest')
    receipt['pytestBytes']=z.getinfo('assets/pytest.zip').file_size
    receipt['pytestApkBytes']=z.getinfo('assets/pytest.zip').compress_size
    with zipfile.ZipFile(io.BytesIO(z.read('assets/pytest.zip'))) as py:
        names=py.namelist()
        require(len(set(names))==len(names) and 'pytest/__init__.py' in names,'pytest layout')
        for name in names:
            require(not name.startswith('/') and '..' not in Path(name).parts and
                    not name.endswith(('.so','.pyc','.pyd')) and not py.read(name).startswith(b'\x7fELF'),
                    'Python-only contents')
        receipt['pytestPackages']=sorted(n.split('/')[0] for n in names if n.endswith('.dist-info/METADATA'))
        require(len(receipt['pytestPackages'])==5,'pytest distribution count')
    require(receipt['pytestBytes']<3*1024*1024,'pytest size')
    dex=b''.join(z.read(x) for x in z.namelist() if x.endswith('.dex'))
    receipt.update(dexBytes=len(dex))
    require(b'Landroid/app/AlertDialog' not in dex,'native dialog')
    for value in [b'harness170',b'maxTurns',b'changedEffort',b'refs/pocketcode/verified/',b'BASH_ENV',b'tool_output_token_limit',b'turn/start']:
        require(value in dex, 'harness marker '+str(value))
    receipt.update(alertDialogReference=False,harness170=True)
    for key in [b'Ldev/spike/codex/MainActivity;',b'Ldev/spike/codex/ApkInstallProvider;',b'Landroid/content/ContentProvider;',b'Ldev/spike/codex/EngineService;',b'Landroid/widget/ListView;',b'codex_cli_rs',b'ToolchainProbe;',b'AgentContract;',b'codex_cli_rs/0.180.0',b'POCKETCODE_SHIM_NO_SU',b'POCKETCODE:ENV:START',b'code_mode_host',b'wire_api',b'NO_PROXY',b'thread/fork',b'lastTurnId',b'skills/list',b'mcpServerStatus/list',b'PerfTelemetry;',b'model_auto_compact_token_limit',b'POCKETCODE_SHIM_ALLOW_SU']:
        require(key in dex,str(key))
    for key in ['NOT_INSTALLED','ISOLATED_NO_ROOT','SANDBOX_NO_NEW_PRIVS','MISSING_PLATFORM_ASSET','ANDROID_JAR','JAVA_HOME','usage110','/v1','responses']:
        require(key.encode() in dex,'missing capability '+key)
    for key in ['PC_PY_SITE','PC_VENV','python-projects','python-bootstrap','PIP_NO_INDEX','NPM_CONFIG_OFFLINE','fastMode','serviceTier','persistent','ultra','supports_websockets','image_generation','tool_choice','max_output_tokens','NoNewPrivs']:
        require(key.encode() in dex, 'missing setting or runtime '+key)
    require(set(meta['sdk']['commands'])==set('java javac jar keytool aapt2 d8 zipalign apksigner'.split()),'SDK aliases')
    require(all('lib/arm64-v8a/'+name in paths for name in meta['sdk']['native']),'SDK installed native inputs')
    require('platforms/android-36/android.jar' in meta['sdk']['entries'],'missing platform pin')
    receipt.update(sdkFiles=len(meta['sdk']['entries']),sdkSha256=meta['sdk']['sha256'],sdkNative=len(meta['sdk']['native']))
    for reference, rule in REFS.items():
        receipt[reference] = bool(rule.search(dex))
        require(not receipt[reference],reference)
    require('libcodexhost.so' in meta['files'] and meta['aliases'].get('codex-code-mode-host')=='libcodexhost.so','code-mode host')
    require(meta['files']['libcodexhost.so']['sha256']==HOST_SHA and meta['files']['libcodexhost.so']['align']==16384,'0.8.0 host baseline and ELF alignment')
    receipt.update(codeModeHostPresent=True,codeModeHostSha256=HOST_SHA,scriptEntries=len(meta['entries']),snapshotSha256=meta['archiveSha256'])
    require(z.read("assets/PocketParse.class")[:4] == bytes.fromhex("cafebabe"), "Java syntax tool")
    require('android.permission.MANAGE_EXTERNAL_STORAGE' in manifest,'file access permission')
    require('android.permission.REQUEST_INSTALL_PACKAGES' in manifest,'install permission')
    require('android.permission.POST_PROMOTED_NOTIFICATIONS' in manifest,'live update permission')
    for marker in ('waiting163','item/tool/requestUserInput','default_mode_request_user_input','thread/turns/list','resume130','health130','Download/PocketCode/','turn/steer','expectedTurnId','outbox121','images121','android.requestPromotedOngoing',
                   'Landroid/app/Notification$ProgressStyle;', 'Ldev/spike/codex/OutputProvider;',
                   'PC_LOCAL_COMMAND', 'GIT_ALLOW_PROTOCOL', 'http.followRedirects=false',
                   'shadow-140','GIT_INDEX_FILE','--pathspec-file-nul','@terminal','@diff',
                   '/memory','/handoff','/oracle','/act','rules140/','pytest.zip','--check'):
        require(marker.encode() in dex, 'missing workbench support '+marker)
    require(all(meta['aliases'].get(n)=='libmanager.so' for n in ('diff','patch','zip','unzip','tar')), 'micro tools')
    sharing=next(p.split('E:',1)[0] for p in tree.split('E: provider')[1:] if 'dev.spike.codex.output' in p.split('E:',1)[0])
    require('OutputProvider' in sharing and any('exported' in line and ('0x0' in line.split(')')[-1] or 'false' in line) for line in sharing.splitlines()),'private sharing provider')
    require(any('grantUriPermissions' in line and ('0xffffffff' in line or 'true' in line) for line in sharing.splitlines()),'sharing grant')
    receipt.update(promotedPermission=True,outputProviderExported=False,microtools=5)
    provider=tree.split('E: provider',1)[1].split('E:',1)[0]
    require('dev.spike.codex.install' in provider and 'ApkInstallProvider' in provider,'APK authority')
    require(any('exported' in line and ('0x0' in line.split(')')[-1] or 'false' in line) for line in provider.splitlines()),'private provider')
    require(any('grantUriPermissions' in line and ('0xffffffff' in line or 'true' in line) for line in provider.splitlines()),'temporary URI grants')
    receipt.update(installProviderExported=False,installGrantUriPermissions=True,requestInstallPackages=True)
    require('application-debuggable' not in manifest,'debuggable build')
    for name in ('ThemeProvider','ThemeTokens'):
        require(('Ldev/spike/codex/'+name+';').encode() in dex,'missing theme API')
    for vector in (root/'app/src/main/res/drawable').glob('*.xml'):
        require('res/drawable/'+vector.name in z.namelist(),vector.name)
    require(z.testzip() is None,'ZIP CRC')
    receipt.update(dexSha256=hashlib.sha256(dex).hexdigest(),entries=len(z.namelist()),integrity=True)
print(json.dumps(receipt,indent=2))
