"""Verify a real DocumentsUI selection delivered to a new EzMenu process on a dedicated emulator."""
import argparse
import json
import pathlib
import re
import subprocess
import time
import uuid
import xml.etree.ElementTree as ET

cli = argparse.ArgumentParser()
cli.add_argument("--adb", required=True)
cli.add_argument("--serial", required=True)
cli.add_argument("--image", type=pathlib.Path, required=True)
cli.add_argument("--output", type=pathlib.Path, required=True)
args = cli.parse_args()
pkg = "com.ezmenu.app"
if not args.serial.startswith("emulator-"):
    raise SystemExit("Use a dedicated test emulator")
base = [args.adb, "-s", args.serial]
title = "Picker" + uuid.uuid4().hex[:8]
filename = title + ".png"
remote = "/sdcard/Download/" + filename

def adb(*parts, check=True):
    return subprocess.run(base + list(parts), capture_output=True, check=check, timeout=45).stdout

def shell(*parts):
    return adb("shell", *parts).decode("utf-8", "replace").strip()

def tree():
    for _ in range(6):
        result = shell("uiautomator", "dump", "/sdcard/ezmenu-picker-window.xml")
        if "dumped to:" in result:
            return ET.fromstring(adb("exec-out", "cat", "/sdcard/ezmenu-picker-window.xml"))
        time.sleep(.4)
    raise RuntimeError("Android did not return a window hierarchy: " + result)

def tap(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    shell("input", "tap", str((x1+x2)//2), str((y1+y2)//2))

def find(value, scroll=False, last=False):
    for _ in range(18):
        nodes = list(tree().iter("node"))
        found = [n for n in nodes if value in (n.get("text"), n.get("content-desc"))]
        if found:
            return found[-1] if last else found[0]
        if scroll:
            shell("input", "swipe", "350", "1190", "350", "460", "350")
        time.sleep(.15)
    raise RuntimeError("Cannot find " + value + " in " + str([(n.get("text"), n.get("content-desc")) for n in nodes]))

def read_draft():
    sql = "SELECT payload FROM editor_drafts WHERE key='new'"
    data = adb("shell", "run-as", pkg, "sqlite3", "databases/ezmenu.db", '"' + sql + '"')
    return json.loads(data) if data.strip() else {}

old_density = shell("wm", "density")
try:
    shell("wm", "density", "200")
    adb("push", str(args.image), remote)
    shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://" + remote)
    shell("am", "start", "-n", pkg + "/.MainActivity")
    tap(find("新建食谱"))
    find("食谱名称")
    fields = [n for n in tree().iter("node") if n.get("class") == "android.widget.EditText"]
    tap(fields[0])
    shell("input", "text", title)
    shell("input", "keyevent", "4")
    tap(find("＋ 添加步骤", scroll=True))
    find("第 2 步", scroll=True)
    find("＋ 添加步骤", scroll=True)
    tap(find("步骤配图", last=True))
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        if any(n.get("package") == "com.android.documentsui" for n in tree().iter("node")):
            break
    else:
        raise RuntimeError("System document picker did not open")
    first_pid = shell("pidof", pkg)
    assert first_pid.isdigit(), "Expected exactly one debug app process"
    shell("run-as", pkg, "kill", "-9", first_pid)
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline and adb("shell", "pidof", pkg, check=False).strip():
        time.sleep(.3)
    assert first_pid and not adb("shell", "pidof", pkg, check=False).strip(), "Process must actually exit"
    nodes = list(tree().iter("node"))
    if not any(filename in (n.get("text"), n.get("content-desc")) for n in nodes):
        tap(next(n for n in nodes if n.get("content-desc") in ("Show roots", "Open from", "显示根目录")))
        tap(find("Downloads"))
    tap(find(filename))
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        draft = read_draft()
        steps = draft.get("steps", [])
        if len(steps) == 2 and steps[1].get("image"):
            break
        time.sleep(.5)
    else:
        raise AssertionError("Picker result did not reach the second persisted step")
    second_pid = shell("pidof", pkg)
    assert first_pid != second_pid and draft["title"] == title
    assert draft.get("cover") is None and steps[0].get("image") is None
    assert steps[1]["image"].startswith("cover:")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps({"processBefore": first_pid, "processAfter": second_pid,
        "title": title, "cover": draft.get("cover"), "firstStep": steps[0].get("image"),
        "secondStep": steps[1]["image"]}, indent=2), encoding="utf-8")
    # Discard only the draft created on this dedicated emulator.
    tap(find("放弃编辑", scroll=True))
    tap(find("放弃编辑", last=True))
finally:
    shell("wm", "density", old_density.split("Override density: ")[1] if "Override density:" in old_density else "reset")
    adb("shell", "rm", remote, "/sdcard/ezmenu-picker-window.xml", check=False)
