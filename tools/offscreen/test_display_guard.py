"""Synthetic displays only. Smoke164 executes this against the same parser as the device review."""
import json
import display_guard as guard

pkg = 'dev.spike.codex.preview164'
checks = []


def row(ms, focus='sample.idle', ime='sample.idle', task='sample.back', visible=False, activity='app.other'):
    activities = f"""Display #9 (activities from top to bottom):
    * Task{{u0 A={pkg}}}
      * Hist #0: ActivityRecord{{u0 {pkg}/MainActivity}}
  Display: mDisplayId=9
  mCurrentFocus=Window{{{pkg}/MainActivity}}
  InsetsSource id=1 type=ime visible=true
Display #0 (activities from top to bottom):
    * Task{{u0 A=sample.top}}
    * Task{{u0 A={task}}}
      * Hist #0: ActivityRecord{{u0 {task}/MainActivity}}
  Display: mDisplayId=0
  mCurrentFocus=Window{{u0 {focus}/MainActivity}}
  InsetsSource id=1 type=ime visible={str(visible).lower()}
  Task display areas in top down Z order:
    TaskDisplayArea Default
      * Task{{u0 A=sample.top}}
        * ActivityRecord{{u0 {activity}/MainActivity}}
  rootHomeTask=Task{{}}
    TransitionController:
       ActivityRecord{{u0 {pkg}/MainActivity}}
       Task{{u0 A={pkg}}}
    BLASTSyncEngine:
  KeyguardController:
  VisibleActivityProcess:[ {pkg} ]
"""
    windows = f"""  mTopFocusedDisplayId=0
  imeInputTarget in display# 9 Window{{u0 {pkg}/MainActivity}}
  imeInputTarget in display# 0 Window{{u0 {ime}/MainActivity}}
"""
    return dict(ms=ms, **guard.inspect(activities, windows, pkg))


def check(name, data, accepted):
    try:
        guard.verify(data, pkg)
        result = True
    except ValueError:
        result = False
    if result != accepted:
        raise AssertionError(name)
    checks.append(name)


def record(rows):
    return dict(package=pkg, mainDisplayId=0, samples=rows, **guard.stats(rows))


base = [row(i*10) for i in range(8)]
check('isolated secondary display', record(base), True)
assert base[0]['transitionRefs']==2
check('cross-display transition is not a task', record(base), True)
background=base[:]
background[3]=row(30,activity=pkg)
check('secondary activity in display zero hierarchy denied',record(background),False)
changed = base[:]
changed[2] = row(20, 'app.editor', 'app.editor', visible=True)
changed[3] = row(30, pkg+'0', pkg+'.other', 'other.'+pkg)
info = record(changed)
assert info['focusChanges'] == 3 and info['imeChanges'] == 3
check('switch focus and type with similar package names', info, True)
for key, field in [('focus','focus'), ('ime','ime'), ('task','tasks')]:
    rows = base[:]
    rows[5] = row(50, **{key:pkg})
    evidence = record(rows)
    assert evidence['previewHits'][field] == 1
    check('single preview '+field+' sample denied', evidence, False)
    evidence['previewHits'][field] = 0
    check('forged '+field+' count denied', evidence, False)
check('stale preview receipt denied', dict(info, package=pkg+'1'), False)
check('missing samples denied', record(base[:2]), False)
try:
    guard.inspect('Display #0', '', pkg)
    raise AssertionError('incomplete inventory')
except ValueError:
    checks.append('missing display fields fail closed')
print(json.dumps(checks))
