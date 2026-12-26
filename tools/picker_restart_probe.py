"""Test photo delivery across process death on a dedicated emulator.

Use --image FILE for DocumentsUI or --camera for an already configured AOSP Camera2.
"""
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
source = cli.add_mutually_exclusive_group(required=True)
source.add_argument("--image", type=pathlib.Path)
source.add_argument("--camera", action="store_true")
cli.add_argument("--output", type=pathlib.Path, required=True)
args = cli.parse_args()
pkg = "com.ezmenu.app"
if not args.serial.startswith("emulator-"):
    raise SystemExit("Use a dedicated test emulator")
base = [args.adb, "-s", args.serial]
title = ("Camera" if args.camera else "Picker") + uuid.uuid4().hex[:8]
filename = title + ".png"
remote = "/sdcard/Download/" + filename
window = "/sdcard/ezmenu-" + title + ".xml"

def adb(*parts, check=True):
    return subprocess.run(base + list(parts), capture_output=True, check=check, timeout=45).stdout

def shell(*parts):
    return adb("shell", *parts).decode("utf-8", "replace").strip()

def tree():
    for _ in range(6):
        result = shell("uiautomator", "dump", window)
        if "dumped to:" in result:
            return ET.fromstring(adb("exec-out", "cat", window))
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
            shell("input", "swipe", str(width//2), str(height*6//10), str(width//2), str(height*2//10), "350")
        time.sleep(.15)
    raise RuntimeError("Cannot find " + value + " in " + str([(n.get("text"), n.get("content-desc")) for n in nodes]))

def read_draft():
    # Each new editor has a unique key. Select only this run's alphanumeric title.
    sql = f"SELECT payload FROM editor_drafts WHERE recipeId IS NULL AND title='{title}'"
    data = adb("shell", "run-as", pkg, "sqlite3", "databases/ezmenu.db", '"' + sql + '"')
    return json.loads(data) if data.strip() else {}

def camera_control(confirm=False):
    ids = {"done_button", "capture_review_done", "btn_done", "done"} if confirm else {"shutter_button", "shutter"}
    labels = {"done", "ok", "confirm", "accept", "完成", "确定", "确认"} if confirm else {
        "shutter", "take photo", "take picture", "快门", "拍摄", "拍照", "拍摄照片"
    }
    deadline = time.monotonic() + 25
    while time.monotonic() < deadline:
        nodes = list(tree().iter("node"))
        if confirm and any(n.get("package") == pkg for n in nodes):
            return None  # Some camera apps return immediately after capture.
        for n in nodes:
            if "camera" not in n.get("package", "").lower() or n.get("enabled") != "true":
                continue
            resource = n.get("resource-id", "").rsplit("/", 1)[-1]
            if resource in ids or any(n.get(key, "").lower() in labels for key in ("text", "content-desc")):
                return n
        time.sleep(.25)
    controls = [(n.get("package"), n.get("resource-id"), n.get("content-desc")) for n in nodes if n.get("clickable") == "true"]
    raise RuntimeError(f"Camera2 control missing. Complete initial setup on the test emulator. Controls: {controls}")

def select_file():
    nodes = list(tree().iter("node"))
    if not any(filename in (n.get("text"), n.get("content-desc")) for n in nodes):
        tap(next(n for n in nodes if n.get("content-desc") in ("Show roots", "Open from", "显示根目录")))
        tap(find("Downloads"))
    tap(find(filename))

width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm", "size"))[-1])
old_density = shell("wm", "density")
try:
    shell("wm", "density", "200")
    if args.image:
        adb("push", str(args.image), remote)
        shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://" + remote)
    shell("am", "start", "-n", pkg + "/.MainActivity")
    tap(find("新建食谱"))
    find("食谱名称")
    fields = [n for n in tree().iter("node") if n.get("class") == "android.widget.EditText"]
    tap(fields[0])
    shell("input", "text", title)
    if "mInputShown=true" in shell("dumpsys", "input_method"):
        shell("input", "keyevent", "4")
    tap(find("跳到烹饪步骤"))
    for _ in range(2):
        tap(find("＋ 添加步骤", scroll=True))
    find("第 2 步", scroll=True)
    find("＋ 添加步骤", scroll=True)
    def covers():
        return set(adb("shell", "run-as", pkg, "ls", "files/covers", check=False).decode().splitlines())

    existing = covers()
    tap(find("拍照" if args.camera else "相册", last=True))
    if args.camera:
        camera_control()
    else:
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            if any(n.get("package", "").endswith(".documentsui") for n in tree().iter("node")):
                break
        else:
            raise RuntimeError("System document picker did not open")
    assert len(read_draft().get("steps", [])) == 2, "Both steps must be saved before launch"
    first_pid = shell("pidof", pkg)
    assert first_pid.isdigit(), "Expected exactly one debug app process"
    shell("run-as", pkg, "kill", "-9", first_pid)
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline and adb("shell", "pidof", pkg, check=False).strip():
        time.sleep(.3)
    assert first_pid and not adb("shell", "pidof", pkg, check=False).strip(), "Process must actually exit"
    if args.camera:
        tap(camera_control())
        done = camera_control(confirm=True)
        if done is not None:
            tap(done)
    else:
        select_file()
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
    ref = steps[1]["image"]
    assert re.fullmatch(r"cover:cover_[\w-]+\.jpg", ref), ref
    assert covers() - existing == {ref.split(":", 1)[1]}, "Expected one imported photo"
    photo = adb("exec-out", "run-as", pkg, "cat", "files/covers/" + ref.split(":", 1)[1])
    assert photo.startswith(b"\xff\xd8") and photo.endswith(b"\xff\xd9"), "Missing JPEG photo"
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps({"processBefore": first_pid, "processAfter": second_pid,
        "source": "camera" if args.camera else "gallery", "bytes": len(photo),
        "title": title, "cover": draft.get("cover"), "firstStep": steps[0].get("image"),
        "secondStep": steps[1]["image"]}, indent=2), encoding="utf-8")
    # Discard only the draft created on this dedicated emulator.
    tap(find("放弃编辑", scroll=True))
    tap(find("放弃编辑", last=True))
finally:
    shell("wm", "density", old_density.split("Override density: ")[1] if "Override density:" in old_density else "reset")
    adb("shell", "rm", window, *([remote] if args.image else []), check=False)
