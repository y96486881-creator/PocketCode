"""Display 0 only. Retain anonymized activity samples, never window names or typed text."""
import hashlib
import re

DISPLAY = re.compile(r'(?m)^[ \t]*Display: mDisplayId=(\d+)\b')
STACK = re.compile(r'(?m)^Display #(\d+)\b')
TARGET = re.compile(r'(?im)^[ \t]*ime(?:Input|Layering|Control)Target in display#\s*(\d+)\b(.*)$')
FIELDS = ('focus', 'ime', 'tasks')


def primary(text, pattern):
    headers = list(pattern.finditer(text))
    blocks = [text[m.end():headers[i+1].start() if i+1 < len(headers) else len(text)]
              for i, m in enumerate(headers) if m[1] == '0']
    if len(blocks) != 1:
        raise ValueError('incomplete display 0 inventory')
    return blocks[0]


def fingerprint(value):
    return hashlib.sha256(value.encode()).hexdigest()[:16]


def inspect(activities, windows, preview):
    if not re.fullmatch(r'dev\.spike\.codex\.(preview\d+|uiprobe)', preview):
        raise ValueError('unexpected preview package')
    if 'Permission Denial' in activities or 'Permission Denial' in windows:
        raise ValueError('display inventory unavailable')
    owner = re.compile(r'(?<![\w.])' + re.escape(preview) + r'(?![\w.])')
    # ActivityTaskManager includes both the ActivityRecord hierarchy and window display dump.
    tasks = primary(activities, STACK).split('Display: mDisplayId=', 1)[0]
    display = primary(activities, DISPLAY).split('KeyguardController:', 1)[0]
    focus = re.search(r'(?m)^\s*mCurrentFocus=(.+)$', display)
    visible = re.search(r'\btype=ime\b.*?\bvisible=(true|false)', display)
    if not focus or not visible or not re.search(r'\bTask\{', tasks):
        raise ValueError('missing focus, IME visibility or activity stack')
    if 'mTopFocusedDisplayId=' not in windows:
        raise ValueError('missing WindowManager targets')
    focus_rows = [s for s in display.splitlines() if re.match(r'\s*m(CurrentFocus|FocusedApp|FocusedWindow)=', s)]
    # IME target records are global with an explicit display number. During a transition
    # there may be no IME client. Do not attribute another display's client to display 0.
    ime_rows = [m[0] for m in TARGET.finditer(windows) if m[1] == '0']
    ime_rows.extend(s for s in display.splitlines()
                    if re.match(r'\s*(?:m(?:Ime\w*Target|InputMethod\w*|ControlTarget)|ime\w*Target)=', s))
    # Android 36 also dumps shared animation participants (TransitionController)
    # under DisplayContent. Only the task hierarchy describes stack membership.
    # Check BOTH the full activity history and the window manager task display areas.
    area = re.search(r'(?m)^([ \t]*)Task display areas in top down Z order.*$', display)
    hierarchy = []
    if area:
        for line in display[area.end():].splitlines():
            if not line.strip(): continue
            if len(line) - len(line.lstrip()) <= len(area[1]): break
            hierarchy.append(line)
        if not any('Task{' in line for line in hierarchy):
            raise ValueError('empty primary task hierarchy')
    else:
        hierarchy = display.split('TransitionController:', 1)[0].splitlines()
    history = tasks.split('ActivityTaskSupervisor state:', 1)[0].splitlines()
    task_rows = [s for s in history + hierarchy
                 if re.match(r'\s*(?:\*\s*)?(?:Task\{|Hist\s+#|ActivityRecord\{|(?:realActivity|origActivity|mResumedActivity|topResumedActivity|affinity)=)', s)]
    hits = {field: any(owner.search(line) for line in lines)
            for field, lines in zip(FIELDS, (focus_rows, ime_rows, task_rows))}
    transition = display.partition('TransitionController:')[2].split('BLASTSyncEngine:',1)[0]
    participants = sum(bool(owner.search(line)) for line in transition.splitlines())
    return dict(focus=fingerprint(focus[1]), ime=fingerprint('\n'.join(ime_rows)),
                visible=visible[1] == 'true', tasks=len(task_rows), hits=hits, transitionRefs=participants)


def stats(samples):
    pairs = list(zip(samples, samples[1:]))
    return dict(focusSamples=len(samples),
                focusChanges=sum(a['focus'] != b['focus'] for a, b in pairs),
                imeChanges=sum((a['ime'], a['visible']) != (b['ime'], b['visible']) for a, b in pairs),
                maxSampleGapMs=max((b['ms'] - a['ms'] for a, b in pairs), default=0),
                previewHits={key: sum(row['hits'][key] for row in samples) for key in FIELDS})


def verify(record, preview):
    rows = record['samples']
    if record['mainDisplayId'] != 0 or record['package'] != preview or len(rows) <= 5:
        raise ValueError('wrong display, package or sample count')
    previous = -1
    for row in rows:
        if (type(row['ms']) is not int or row['ms'] < previous or row['tasks'] < 1
                or type(row['visible']) is not bool
                or not all(re.fullmatch('[0-9a-f]{16}', row[k]) for k in ('focus', 'ime'))
                or set(row['hits']) != set(FIELDS) or any(v is not False for v in row['hits'].values())):
            raise ValueError('invalid sample or preview on primary display')
        previous = row['ms']
    if any(record.get(k) != v for k, v in stats(rows).items()):
        raise ValueError('inconsistent sample counters')
