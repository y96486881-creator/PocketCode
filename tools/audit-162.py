"""Generate a line-addressable inventory of call sites in the four UI entry points."""
from pathlib import Path
from collections import Counter
import hashlib, json, re

root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/spike/codex'
scopes={
    'BROWSE':'浏览', 'HISTORY':'按目标会话绑定', 'DIFF':'只读差异', 'SETTINGS':'打开设置',
    'DIAGNOSTICS':'分组诊断', 'EXPORT':'可导出，删除原件另验目录', 'NEXT':'下一轮偏好',
    'FOLLOW':'本会话引导', 'DRAFT':'当前草稿', 'SESSION':'本会话分叉或交接', 'ENGINE':'本会话引擎',
    'STORAGE':'会话与目录', 'WRITE':'项目写', 'REVERT':'项目回滚', 'PROBE':'会话与项目',
    'RUNTIME':'共享工具链', 'TURN':'会话、目录、两路名额', 'DELETE':'目标会话',
    'busyNow':'当前会话状态', 'sessionBusy':'目标会话', 'providerBusy':'目标服务商',
    'projectBusy':'目标目录', 'canCreateProject':'校验模式，创建时锁定目标目录'
}
busy={
    'MainActivity':['未配置时的发送按钮','导出自动删除原件','手动压缩','确认压缩前核对任务','切换当前连接',
        '旧版浏览入口','旧版浏览回调','离屏自检建议','交接提醒','交接提醒二次核对','标题副行任务状态',
        '修改模式','恢复中断任务','本轮补充','仅文本选择卡等待空闲，原生请求优先',
        '在用连接只暂存兼容选项','已有连接默认保留','思考档位提示','思考档位提示','运行期间走只读差异'],
    'QuickSheet':['下轮生效标记'],'SettingsSheet':['镜像下轮生效提示'],
    'DeliveryPanel':['按目标目录复核删除资格']
}
sites=[]
for name,details in busy.items():
    lines=(src/(name+'.java')).read_text().splitlines()
    count=0
    for i,line in enumerate(lines):
        if re.search(r'boolean (?:allow|canCreateProject)\(',line):continue
        for match in re.finditer(r'\b(allow|busyNow|projectBusy|providerBusy|sessionBusy|canCreateProject)\(',line):
            call=match.group(1)
            if call=='allow':
                expr=' '.join(lines[i:i+12])[match.end():].split(')',1)[0]
                found=re.findall(r'Operation\.([A-Z]+)',expr)
                if not found:raise ValueError((name,i+1))
                scope=' / '.join(scopes[x] for x in found)
                call='|'.join(found)
            elif call=='busyNow':
                scope=details[count]
                count+=1
            else:scope=scopes[call]
            sites.append(dict(file=name+'.java',line=i+1,call=call,scope=scope))
    if count!=len(details):raise ValueError((name,count,len(details)))
clip=[]
for f in sorted(src.glob('*.java')):
    for k,line in enumerate(f.read_text().splitlines(),1):
        if 'getPrimaryClip(' in line:clip.append([f.name,k])
values=(root/'app/src/main/res/values/strings.xml').read_text()
if len(clip)!=2 or '粘贴地址' in values or values.count('粘贴密钥')!=1:raise ValueError('clipboard review')
files=list(busy)+['Operation','SessionRunner','EngineService','RunRegistry','ShadowGit','WorkspaceCleanup']
print(json.dumps(dict(files={n:hashlib.sha256((src/(n+'.java')).read_bytes()).hexdigest() for n in files},
    byFile=Counter(x['file'] for x in sites),count=len(sites),clipboard=clip,sites=sites),ensure_ascii=False,indent=2))
