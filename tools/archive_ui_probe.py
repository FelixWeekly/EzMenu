"""Exercise recovery after accepting a valid but unintended archive, through Android DocumentsUI."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import subprocess
import time
import uuid
import xml.etree.ElementTree as ET
import zipfile

p = argparse.ArgumentParser()
p.add_argument("--adb", required=True)
p.add_argument("--serial", required=True)
p.add_argument("--fixture", type=Path, required=True)
p.add_argument("--output", type=Path, required=True)
args = p.parse_args()
if not args.serial.startswith("emulator-"):
    raise SystemExit("Use a dedicated emulator with disposable app data")
adb = [args.adb, "-s", args.serial]
pkg = "com.ezmenu.app"
prefix = "Kitchen" + uuid.uuid4().hex[:8]
root = "/sdcard/Download/"
xml = "/data/local/tmp/" + prefix + ".xml"
out = args.output.parent
out.mkdir(parents=True, exist_ok=True)

def run(*parts, check=True):
    return subprocess.run(adb + list(parts), capture_output=True, check=check, timeout=75).stdout

def shell(*parts):
    return run("shell", *parts).decode("utf-8", "replace").strip()

def tree():
    if "dumped to:" not in shell("uiautomator", "dump", xml):
        return []
    return list(ET.fromstring(run("exec-out", "cat", xml)).iter("node"))

def find(*names, scroll=False, timeout=35):
    end = time.monotonic() + timeout
    nodes = []
    while time.monotonic() < end:
        nodes = tree()
        for n in nodes:
            if n.get("text") in names or n.get("content-desc") in names:
                return n
        if scroll:
            shell("input", "swipe", "350", "1200", "350", "560", "300")
    raise AssertionError(ascii((names,[n.get("text") or n.get("content-desc") for n in nodes])))

def tap(node):
    a,b,c,d = map(int,re.findall(r"\d+",node.get("bounds")))
    shell("input", "tap", str((a+c)//2), str((b+d)//2))
    time.sleep(.8)

def downloads():
    deadline = time.monotonic() + 35
    nodes = tree()
    while not any("documentsui" in n.get("package", "").lower() for n in nodes):
        if time.monotonic() >= deadline:
            raise AssertionError("Android document picker did not open")
        nodes = tree()
    names = ("Downloads", "下载", "下载内容")
    def root_entry(nodes):
        return next((n for n in nodes if n.get("text") in names and n.get("resource-id") == "android:id/title"), None)
    choice = root_entry(nodes)
    if choice is None:
        tap(find("Show roots", "显示根目录", "打开抽屉"))
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline and choice is None:
            choice = root_entry(tree())
    if choice is None:
        raise RuntimeError("Downloads root did not appear in the system picker")
    tap(choice)

def restore(name, records):
    print("Selecting", name, "expecting", records, "journal entries", flush=True)
    tap(find("选择备份文件", scroll=True))
    downloads()
    tap(find(name))
    find("恢复这份档案？", timeout=100)
    assert any(str(records) + " 条手记" in n.get("text","") for n in tree())
    tap(find("确认恢复"))
    find("档案已恢复", scroll=True, timeout=110)
    print("Confirmed restore of", records, "journal entries", flush=True)

def contents(data):
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        parsed = json.loads(z.read("data.json"))
        return parsed, {n:hashlib.sha256(z.read(n)).hexdigest() for n in z.namelist() if n.startswith("covers/")}

fixture = args.fixture.read_bytes()
original, media = contents(fixture)
logs = original["tables"]["cook_logs"]
assert len(logs) == 400 and len(media) == 403
wrong_name = prefix + "B.ezmenu"
good_name = prefix + "A.ezmenu"
empty = {"settings":{"nickname":prefix},"tables":{t:[] for t in original["tables"]}}
empty_bytes = json.dumps(empty).encode()
wrong = out / wrong_name
with zipfile.ZipFile(wrong,"w",zipfile.ZIP_DEFLATED) as z:
    z.writestr("data.json",empty_bytes)
    z.writestr("manifest.json",json.dumps({"format":2,"checksums":{"data.json":hashlib.sha256(empty_bytes).hexdigest()}}))
old_density = shell("wm","density")
previous = None
try:
    shell("wm","density","200")
    run("push",str(args.fixture),root+good_name)
    run("push",str(wrong),root+wrong_name)
    for name in (good_name, wrong_name):
        shell("am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d","file://" + root + name)
    shell("am","start","-n",pkg+"/.MainActivity")
    tap(find("我的"))
    tap(find("备份与恢复",scroll=True))
    restore(good_name,400)
    restore(wrong_name,0)
    before = set(shell("ls","-1",root).splitlines())
    tap(find("导出恢复前副本",scroll=True))
    downloads()
    tap(find("SAVE","Save","保存"))
    end = time.monotonic() + 60
    while time.monotonic() < end:
        added = set(shell("ls","-1",root).splitlines()) - before
        previous = next((n for n in added if "恢复前副本" in n), None)
        if previous:
            break
        time.sleep(.3)
    assert previous, "DocumentsUI did not create the selected recovery copy"
    find("选择备份文件", scroll=True, timeout=35)
    copy = run("exec-out","cat",root+previous)
    recovered, photos = contents(copy)
    assert recovered["tables"] == original["tables"] and recovered["settings"] == original["settings"] and photos == media
    restore(previous,400)
    args.output.write_text(json.dumps({"device":args.serial,"journalCounts":[400,0,400],"sharedPicker":True,
        "exportedPreviousSha256":hashlib.sha256(copy).hexdigest(),"recoveredPhotoHashes":len(photos),
        "allTablesAndSettingsMatch":True},indent=2),encoding="utf-8")
    print("Archive recovery from DocumentsUI passed")
finally:
    shell("wm","density",old_density.split("Override density: ")[1] if "Override density:" in old_density else "reset")
    for name in (good_name,wrong_name,previous):
        if name:
            run("shell","rm","-f",root+name,check=False)
    run("shell","rm","-f",xml,check=False)
    wrong.unlink(missing_ok=True)
