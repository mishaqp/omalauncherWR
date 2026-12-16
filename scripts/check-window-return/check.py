import os
import re
import subprocess as sp
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path


adb = ['adb', '-s', 'emulator-5554']
launcher = 'dev.omalauncher.oml'
evidence = Path(sys.argv[2])


def shell(line):
    return sp.check_output(adb + ['shell', line], text=True, timeout=22).strip()


def logs():
    return sp.check_output(adb + ['logcat', '-d', '-v', 'brief', '-s', 'WRCheck:I', 'WRGuest:I'], text=True, timeout=15)


def wait(check, message, seconds=15):
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        result = check()
        if result:
            return result
        time.sleep(.28)
    raise RuntimeError(message)


def command(action):
    token = f'{action} {time.time_ns()}'
    shell(f"echo '{token}' | run-as {launcher} sh -c 'cat >files/wr-command'")
    result = wait(lambda: re.search(token + r' => (.+)', logs()), action + ' timed out')[1]
    if action != 'state':
        print(action, result)
    assert 'FAILED' not in result, result
    return result


def tap(x, y):
    assert 0 < x < 720 and 0 < y < 1280
    shell(f'input -d 0 tap {x} {y}')
    time.sleep(.8)


def consent():
    if 'moe.shizuku.privileged.api' not in shell('dumpsys window | grep mCurrentFocus || true'):
        return False
    shell('uiautomator dump /data/local/tmp/wr.xml')
    xml = shell('cat /data/local/tmp/wr.xml')
    assert 'omalauncher' in xml.lower()
    for node in ET.fromstring(xml).iter('node'):
        if node.get('package') == 'moe.shizuku.privileged.api' and node.get('text','').lower() == 'allow all the time':
            x, y, a, b = map(int, re.findall('[0-9]+', node.get('bounds')))
            tap((x + a) // 2, (y + b) // 2)
            return True


def shot(name):
    (evidence / (name + '.png')).write_bytes(sp.check_output(adb + ['exec-out', 'screencap', '-p'], timeout=15))


def controls(name, detail, embedded):
    matches = re.findall(r'test\.wr\.' + name + r' task=(\d+) pid=(\d+) display=(\d+) controls=(\d+),(\d+),(\d+)', logs())
    if not matches:
        return None
    task, pid, display, edit, button, width = map(int, matches[-1])
    if not width or bool(edit) != detail or bool(display) != embedded:
        return None
    return task, pid, display, edit, button, width


def stack(display):
    output = shell('dumpsys activity activities')
    return next((s for s in re.split('^Display #', output, flags=re.M) if s.startswith(str(display) + ' ')), '')


def picker(display):
    return any('* Hist' in row and 'documentsui/' in row.lower() for row in stack(display).splitlines())


def verify(name, task, display):
    items = [row.strip() for row in stack(display).splitlines() if '* Hist' in row and 'test.wr.' + name + '/' in row]
    print('Display', display, items)
    for activity in ('Notes', 'Read'):
        assert sum(f'/.{activity} t{task}' in row for row in items) == 1, (name, activity, task)


def tile():
    result = wait(lambda: re.search(r'live=true error=null texture=(\d+),(\d+),(\d+),(\d+)', command('state')), 'guest missing', 25)
    return tuple(map(int, result.groups()))


def test_return(name, draft, existing=None):
    tile()
    time.sleep(1.3)
    x, y, w, h = tile()
    if not existing:
        row = wait(lambda: controls(name, False, True), 'fresh task')
        tap(x + w // 2, y + round(row[4] * w / row[5]))
    row = wait(lambda: controls(name, True, True), 'editor')
    task, pid, display, _, button, width = row
    if existing:
        assert existing == (task, pid)
    verify(name, task, display)
    tap(x + w // 2, y + round(button * w / width))
    wait(lambda: picker(display), 'no system document picker in guest')
    prefix = f'test.wr.{name} task={task} pid={pid} display='
    assert prefix + f'{display} picker draft={draft}' in logs()
    time.sleep(1)
    shot(name + '-picker')
    assert 'same=true' in command('restore')
    wait(lambda: 'same=true live=true error=TASK_RESTORE' in command('state'), 'task not retained')
    assert picker(display)
    print('REFUSAL_RETAINED', name, task, pid, display)
    shot(name + '-refused')
    command('retry')
    tile()
    command('dismiss')
    wait(lambda: prefix + f'{display} pickerResult=0 draft={draft}' in logs(), 'editor lost draft')
    wait(lambda: not picker(display), 'picker still open')
    verify(name, task, display)
    tile()
    shot(name + '-editor')
    assert 'same=true' in command('restore')
    wait(lambda: command('state') == 'empty' and 'OML Hyprland' not in shell('cmd display get-displays'), 'display not released')
    verify(name, task, 0)
    marker = len(logs())
    shell(f'am task focus {task}')
    wait(lambda: prefix + f'0 focus=true draft={draft}' in logs()[marker:] and controls(name, True, False), 'primary draft lost')
    print('PRIMARY_DRAFT', name, task, pid, draft)
    shot(name + '-returned')
    shell(f'am start -W -f 0x10200000 -n {launcher}/dev.omalauncher.MainActivity')
    time.sleep(1.3)


def run():
    assert __debug__ and sys.argv[1].startswith('wr61_')
    assert sp.check_output(adb + ['emu', 'avd', 'name'], text=True).splitlines()[0] == sys.argv[1]
    assert shell('getprop ro.kernel.qemu') == '1' and shell('getprop ro.build.version.sdk') == '37'
    shell('am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n test.wr.notes/.Notes')
    time.sleep(.8)
    tap(360, wait(lambda: controls('notes', False, False), 'ordinary activity')[4])
    row = wait(lambda: controls('notes', True, False), 'ordinary editor')
    tap(360, row[3])
    shell('input -d 0 text draft61')
    if 'mInputShown=true' in shell('dumpsys input_method | grep mInputShown || true'):
        shell('input -d 0 keyevent BACK')
    time.sleep(.65)
    shell('input -d 0 keyevent HOME')
    wait(lambda: 'pause draft=draft61' in logs(), 'draft not entered')
    verify('notes', row[0], 0)
    runner = sp.Popen(adb + ['shell', 'am', 'instrument', '-w', 'test.wr.probe/.Check'], stdout=sp.DEVNULL)
    wait(lambda: 'started' in logs(), 'launcher initialization', 35)
    wait(lambda: command('init') == 'loading', 'launcher not ready')
    wait(consent, 'Shizuku permission', 25)
    wait(lambda: command('recent') == 'task=' + str(row[0]), 'recent task', 24)
    test_return('notes', 'draft61', row[:2])
    assert command('fresh') == 'open=true'
    test_return('fresh', 'FreshDraft')
    shell(f"echo exit | run-as {launcher} sh -c 'cat >files/wr-command'")
    assert runner.wait(timeout=12) == 0
    print('PASS verified picker rejection, retry, task ID, PID, both activities, unsaved drafts, no virtual displays')


if __name__ == '__main__':
    if not __debug__ or os.environ.get('ANDROID_SERIAL') != adb[-1]:
        raise SystemExit('Use the disposable emulator runner with Python assertions enabled.')
    try:
        run()
    except Exception:
        print(logs()[-2400:])
        print(shell('dumpsys activity activities | grep -E "Display #|\\* Hist" | head -24'))
        print(shell('logcat -d -s WRCheck:E AndroidRuntime:E WindowDisplay:W WindowEndpoint:W | tail -65'))
        shot('failure')
        raise
