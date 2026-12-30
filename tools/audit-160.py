"""Measure the two trees using the same static scopes. Counts are for navigation, not command aliases."""
import re,json,hashlib,zipfile,sys
from pathlib import Path
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]

java='app/src/main/java/dev/spike/codex/'
def method(code,name):
    return '\n'.join(re.findall(r'^    (?:private |protected |public )?[\w<>.]+ '+name+r'\(.*?^    \}',code,re.M|re.S))
def audit(read):
    m,s,w,d,u=[read(java+x+'.java') for x in ('MainActivity','SettingsSheet','WorkspacePanel','DiagnosticsPanel','UiOptions')]
    strings=read('app/src/main/res/values/strings.xml')
    ids={i.get('name'):(i.text or '').strip('"') for i in ET.fromstring(strings).findall('string')}
    first=method(m,'onCreate')
    controls=first.split('LinearLayout controls = row();')[1].split('submit.setEnabled(false)')[0]
    main='\n'.join(method(m,n) for n in ('onCreate','render','renderChips','buildDrawer','updateDrawerHeader',
        'updateDrawerFilterStyle','refreshDrawerList','buildOnboardingCard','welcome','welcomeHeader',
        'renderImageBar','pasteButtons','approval','grantActions'))
    home=re.search(r'    void open\(\) \{.*?^    \}',s,re.M|re.S)[0]
    legacy='open(null)' in home and 'card(' not in home
    if not legacy:
        effort="default none minimal low medium high xhigh max ultra persistent".split()
        attrs={x.get("name"):x.get("translatable") for x in ET.fromstring(strings).findall("string")}
        for word in effort:
            key="effort_"+word
            assert ids[key]==word and attrs[key]=="false",key
        assert re.findall(r'R.string.effort_(\w+)',u.split("int[] EFFORT = {")[1].split("};")[0])==effort
    sheet='' if legacy else read(java+'QuickSheet.java')
    visible=main+'\n'+(method(s,'summary') if legacy else home)
    visible=re.sub(r'msg\.matches\(".*?"\)','',visible)
    res=set(re.findall(r'R\.string\s*\.\s*(\w+)',visible))
    labels=set(re.findall(r'"((?:\\.|[^"\\\n])*)"',visible))|{ids[name] for name in res}
    labels={t for t in labels if t not in {'workflow100','defaultPlan140','speed','profiles_v1','@terminal','@diff','@map'}}
    terms=r'(?<![a-z_])(?:wire_api|NoNewPrivs|Shadow\s?Git|ELF|R8|Oracle|Termux|Root|Fast|WSS|SSE|WebSocket|Plan|Act|Token|SDK)(?![a-z_])'
    hits=sorted({term for label in labels for term in re.findall(terms,label,re.I)})
    # Each matcher identifies a distinct redundant control, excluding its retained destination.
    aliases=[
       ('侧栏新建',method(m,'buildDrawer'),'engine.newChat('),
       ('侧栏设置',method(m,'buildDrawer'),'settingsMenu()'),
       ('侧栏管理账号',method(m,'buildDrawer'),'main_build_drawer_04'),
       ('侧栏工具',method(m,'buildDrawer'),'main_build_drawer_06'),
       ('欢迎页完整设置',method(m,'welcome'),'main_welcome_02'),
       ('欢迎页运行检查',method(m,'welcome'),'main_welcome_03'),
       ('欢迎页浏览',method(m,'welcome'),'main_welcome_14'),
       ('欢迎页导入',method(m,'welcome'),'main_welcome_13'),
       ('欢迎页存储',method(m,'welcomeHeader'),'.storage()'),
       ('欢迎页指南',method(m,'welcomeHeader'),'.guide()'),
       ('顶部文件夹',first,'this::openFileExplorer'),
       ('附件导入压缩包',method(m,'attachmentMenu'),'requestName(true)'),
       ('快捷条崩溃日志',method(m,'renderChips'),'this::crashMenu'),
       ('快捷条编辑',method(m,'renderChips'),'this::editChips'),
       ('设置项目管理',s,'ui::projects'),
       ('设置导出成品',s,'ui::chooseOutputs'),
       ('设置导出对话',s,'ui::exportCurrentSession'),
       ('设置用量重复',s.replace('ui::showContextSheet','',1),'ui::showContextSheet'),
       ('设置压缩',s,'压缩当前会话'),
       ('设置选择模型重复',s.replace('ui::openModelPicker','',1),'ui::openModelPicker'),
       ('设置选择档位',s,'ui.pickEffort()'),
       ('设置迁移',method(s,'workspace'),'this::migrate'),
       ('文件面板批量导出',w,'ui.chooseOutputs()'),
       ('文件面板引用改动',w,'reference("@diff")'),
       ('安全组通知',method(s,'longTasks'),'this::notifications'),
       ('风险确认偏好',method(s,'security'),'ui::preferences'),
       ('队列内发送方式',method(m,'showQueue'),'sendMode()'),
       ('工具组转接',method(s,'tools'),'open(Group.SECURITY)'),
       ('常驻组件入口',first,'sdkText.setOnClickListener'),
       ('模式长按',first,'modeBtn.setOnLongClickListener'),
    ]
    dup=[label for label,code,token in aliases if token in code]
    opens=len(re.findall(r'\bsettings\((?:Group\.\w+|page)\)',m))
    if not legacy:
        opens+=len(re.findall(r'new SettingsSheet\(this\)\.open\([^)]',m))
        assert m.count('new SettingsSheet(this).open()')==1 and m.count('this::settingsMenu')==1
        assert 'new SettingsSheet' not in sheet and 'AlertDialog' not in sheet
        assert 'requestPermissions(' not in m and 'confirm(' not in method(m,'send')
        assert 'ui::openCheckpoints' in s and 'ui::sdkMenu' in s and 'ui::ruleDialog' in s
        assert 'setOnItemLongClickListener' in w and 'row.setOnLongClickListener' in m
        assert 'ui.allow(Operation.PROBE)' in d and '排障详情' in d
        assert 'new BottomSheet' in sheet and 'setCanceledOnTouchOutside(true)' in read(java+'BottomSheet.java')
        assert 'this::showContextSheet' in first and 'this::permissionDialog' in controls
        assert 'this::projects' in controls and 'this::openModelPicker' in controls
        assert 'this::send' in controls
    buttons=re.findall(r'(\w+)\s*=\s*(?:composeAction|iconButton|chip)\(',controls)
    tops=re.findall(r'card\(R.drawable.\w+, "([^"]+)", "([^"]+)"',home)
    if not legacy:
        tops=re.findall(r'LinearLayout (\w+) = group\("([^"]+)"\);', home)
        assert [name for _,name in tops]==['连接与模型','工作区与权限','外观与交互','维护与诊断']
        assert [home.count('entry('+var+',') for var,_ in tops]==[3,3,3,2]
        assert len(re.findall(r'entry\(\w+, R.drawable.\w+, "', home))==11
        assert s.count('ui::showContextSheet')==s.count('ui::openModelPicker')==1
        assert set(hits)=={'Root','Fast','WebSocket'},hits
    assert all(len(h)<=15 for _,h in tops)
    return dict(unintendedSettings=opens,controls=buttons,controlCount=len(buttons),
        homeCount=len(re.findall(r'^        [A-Z]+\("',read(java+'GroupChecks.java').split('enum Group {')[1].split(';')[0],re.M)) if legacy else len(tops),
        home=tops,duplicateCount=len(dup),redundant=dup,uniqueJargon=hits,labelsScanned=len(labels),
        sourceSha256=hashlib.sha256((m+s+w+d+u+strings+sheet).encode()).hexdigest())
after=audit(lambda p:(root/p).read_text())
print(json.dumps(after, ensure_ascii=False, indent=2))
assert after['unintendedSettings']==after['duplicateCount']==0
assert after['controlCount']==after['homeCount']==4
