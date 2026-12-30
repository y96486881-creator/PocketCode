"""Compile production callbacks against recording widgets. Never run or package these fakes on Android."""
import json, os, re, subprocess, tempfile, xml.etree.ElementTree as ET
from pathlib import Path
root=Path(__file__).resolve().parents[1]
os.chdir(root)
src=Path('app/src/main/java/dev/spike/codex')
fixture=Path('tests/framework160')
def methods(file, names):
    text=(src/(file+'.java')).read_text()
    out=[]
    for name in names:
        pattern=r'^    (?:(?:private|public) )?[\w<>.]+ '+re.escape(name)+r'\(.*?^    \}'
        parts=re.findall(pattern,text,re.S|re.M)
        if not parts:raise ValueError('Missing '+name)
        out+=parts
    return '\n'.join(out)
def run(*argv):
    subprocess.run(list(map(str,argv)),check=True)
with tempfile.TemporaryDirectory() as d:
    work=Path(d)
    build=work/'app'
    run('bash','tools/resources.sh',work)
    r=work/'gen/dev/spike/codex/R.java'
    cp='libs/*:'+os.environ['ANDROID_JAR']
    run('javac','-J-Xmixed','-J-XX:+TieredCompilation','-J-XX:TieredStopAtLevel=1','--release','11','-cp',cp,'-d',build,r,*src.glob('*.java'))
    xml=ET.parse('app/src/main/res/values/strings.xml')
    strings=['strings.put(R.string.'+e.get('name')+','+json.dumps((e.text or '').strip('"'),ensure_ascii=False)+');' for e in xml.findall('string')]
    (work/'Values.java').write_text('package dev.spike.codex; class Values extends android.content.Context { static void load(){\n'+'\n'.join(strings)+'\n}}')
    main=(src/'MainActivity.java').read_text()
    start=main.index('        attachBtn = composeAction')
    host=(fixture/'Host.java.in').read_text()
    host=host.replace('// ENGINE_METHODS', methods('SessionRunner', [
        'autoHealth','allowTermuxSu','busyNow','configured','setPlan','permissions','permissionSource','applyOverride',
        'savePermissions','overridePermissions','switchModel','setEffort','route','runningMode']))
    host=host.replace('// ACTIVITY_METHODS',methods('MainActivity',[
        'metricMask','metricOptions','confirmStop','updateComposerCounter','val','allow','chip','field','composeAction','send','submitValidated','connectionInput','buildOnboardingCard','toggleOracle',
        'openModelPicker','permissionDialog','projects','settingsMenu','decorateSender']))
    # Exercise the real account fields, fold/unfold callback and secure window.
    # Omit the unrelated picker widgets and all save/network callbacks.
    editor=methods('MainActivity',['editProviderAt'])
    editor=(editor[:editor.index('        Spinner path =')]
            +editor[editor.index('        TextView err ='):editor.index('        View[] jump =')]+'    }')
    paste=methods('MainActivity',['pasteButtons'])
    paste=paste.replace('android.content.ClipboardManager','ClipData').replace(
        'android.text.method.PasswordTransformationMethod.getInstance()', 'new Object()')
    host=host.replace('// PROVIDER_FORM',methods('MainActivity',['check']).replace('android.content.res.ColorStateList','ColorStateList')+paste+editor)
    enable=main.index('        submit.setEnabled((e.configured()')
    host=host.replace('// SUBMIT_READY',main[enable:main.index('        submit.setAlpha',enable)])
    host=host.replace('// CONTROLS',main[start:main.index('        submit.setEnabled(false);',start)])
    host=host.replace('// SETTINGS_METHODS',methods('SettingsSheet',[
        'start','confirm','card','group','entry','projectPage','exportPage','maintenance','open','position','refresh','populate','launch','link','info','action','tools','workspace',
        'rootCard','security','longTasks','model','extensions','enabled','preferences']))
    # Stand in for the platform file and installation grant checks. No OS grants in this test.
    host=host.replace('StorageAccess.granted(ui)', 'false').replace('GroupChecks.installs(ui)', 'false')
    (work/'Host.java').write_text(host)
    # Keep layout and callbacks from production. Motion and display metrics are platform fakes.
    sheet=(src/'QuickSheet.java').read_text().replace('import android.app.Dialog;', '').replace('import android.graphics.drawable.ColorDrawable;', '')
    (work/'QuickSheet.java').write_text(sheet)
    (work/'PocketDialog.java').write_text((src/'PocketDialog.java').read_text().replace('import android.view.View;', ''))
    bottom=(src/'BottomSheet.java').read_text().replace('import android.app.Dialog;', '').replace('import android.graphics.drawable.ColorDrawable;', '')
    (work/'BottomSheet.java').write_text(bottom)
    callbacks=methods('InspectionPanel' ,['launch','work']).replace('engine.net','net').replace('engine.rules()','rules()')
    retry=(fixture/'InspectionRetry.java.in').read_text().replace('// PANEL_METHODS',callbacks)
    (work/'InspectionRetry.java').write_text(retry)
    adapter=(src/'TimelineAdapter.java').read_text()
    rows=methods('TimelineAdapter',['getCount','getItem','getItemViewType','getView','update'])
    (work/'ReplyRows.java').write_text((fixture/'ReplyRows.java.in').read_text().replace('// ADAPTER_METHODS',rows))
    start=adapter.index('        void clock() {')
    end=adapter.index('        boolean bind(String id)',start)
    card=(fixture/'CommandCard.java.in').read_text().replace('// HOLDER_METHODS',adapter[start:end])
    (work/'CommandCard.java').write_text(card)
    question=(src/'QuestionCard.java').read_text()
    (work/'QuestionCard.java').write_text(question)
    mock=work/'mock'
    cp=str(build)+':'+cp
    run('javac','-J-Xmixed','-J-XX:+TieredCompilation','-J-XX:TieredStopAtLevel=1','--release','11','-cp',cp,'-d',mock,*fixture.glob('*.java'),*work.glob('*.java'))
    run('java','-Xmixed','-ea','-cp',str(mock)+':'+cp,'dev.spike.codex.Framework160')
