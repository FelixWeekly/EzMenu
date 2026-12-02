"""Tap real system notifications across a cold start and a background return on a dedicated API 26 emulator."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

p = argparse.ArgumentParser()
p.add_argument("--adb", required=True)
p.add_argument("--serial", required=True)
p.add_argument("--output", type=Path, required=True)
args = p.parse_args()
assert args.serial.startswith("emulator-")
base = [args.adb, "-s", args.serial]
pkg = "com.ezmenu.app"

def shell(*parts, check=True):
    return subprocess.run(base + ["shell", *parts], check=check, capture_output=True).stdout.decode("utf-8","replace").strip()

def nodes():
    result = shell("uiautomator", "dump", "/sdcard/ezmenu-alert.xml")
    if "dumped to:" not in result:
        return []
    return list(ET.fromstring(shell("cat", "/sdcard/ezmenu-alert.xml")).iter("node"))

def find(text, partial=False, scroll=False):
    until = time.monotonic() + 30
    current = []
    while time.monotonic() < until:
        current = nodes()
        for n in current:
            value = n.get("text", "")
            if (text in value if partial else text == value):
                return n
        if scroll:
            shell("input", "swipe", "350", "1180", "350", "460", "300")
        time.sleep(.2)
    raise AssertionError((text,[n.get("text") for n in current if n.get("text")]))

def tap(n):
    x1,y1,x2,y2 = map(int,re.findall(r"\d+",n.get("bounds")))
    shell("input", "tap", str((x1+x2)//2), str((y1+y2)//2))

def notification(step):
    shell("cmd", "statusbar", "expand-notifications")
    tap(find(step, True))

def current_session():
    query = "SELECT id || ':' || stepIndex FROM cooking_sessions WHERE status IN ('ACTIVE','INTERRUPTED')"
    return shell("run-as",pkg,"sqlite3","databases/ezmenu.db",'"'+query+'"')

method = "com.ezmenu.app.CookingAlarmRegressionTest#backgroundReminderOrDeniedPermissionFallback"
component = "com.ezmenu.app.test/androidx.test.runner.AndroidJUnitRunner"
fixture = shell("am","instrument","-w","-e","class",method,"-e","prepareColdReminder","true",component)
assert "OK (1 test)" in fixture, fixture
shell("input", "keyevent", "KEYCODE_SLEEP")
time.sleep(1)
shell("input", "keyevent", "KEYCODE_WAKEUP")
shell("wm","dismiss-keyguard")
shell("input","keyevent","KEYCODE_HOME")
pid = shell("pidof",pkg,check=False)
if pid:
    assert pid.isdigit()
    shell("run-as",pkg,"kill","-9",pid)
time.sleep(.6)
assert not shell("pidof",pkg,check=False), "Cold-start precondition"
notification("冷启动第一步")
find("第 1 / 2 步")
cold = shell("pidof",pkg)
shell("input","keyevent","KEYCODE_HOME")
notification("后台第二步")
find("第 2 / 2 步")
warm = shell("pidof",pkg)
assert cold == warm
old_session, old_step = current_session().split(":")
assert old_step == "1"
tap(find("放弃本次烹饪", scroll=True))
tap(find("确认放弃"))
find("旬食")
assert not current_session()
again = shell("am","instrument","-w","-e","class",method,"-e","prepareColdReminder","true",component)
assert "OK (1 test)" in again, again
new_session, initial_step = current_session().split(":")
assert old_session != new_session and initial_step == "0"
shell("am","start","--activity-clear-top","--activity-single-top","-n",pkg+"/.MainActivity",
      "-a","com.ezmenu.app.OPEN_TIMER","-d","ezmenu://timer/"+old_session+"/1")
find("继续下厨")
assert current_session() == new_session + ":0", "An abandoned reminder changed the current meal"
args.output.parent.mkdir(parents=True,exist_ok=True)
args.output.write_text(json.dumps({"beforeColdTap":None,"afterColdTap":cold,"afterBackgroundTap":warm,
    "firstStep":1,"secondStep":2,"lockWake":True,"abandonedReminderPreservedNewSession":True},indent=2),encoding="utf-8")
print("Notification taps passed")
