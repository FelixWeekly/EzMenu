"""Restore the large, checksummed test fixture from a source emulator on a second emulator."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import subprocess
import uuid
import zipfile

parser = argparse.ArgumentParser()
parser.add_argument("--adb", required=True)
parser.add_argument("--source", required=True)
parser.add_argument("--target", required=True)
parser.add_argument("--output", type=Path, required=True)
parser.add_argument("--prepared", action="store_true", help="Use the fixture left by a suite with archiveMode=send")
args = parser.parse_args()
if args.source == args.target or not all(s.startswith("emulator-") for s in (args.source, args.target)):
    raise SystemExit("Choose two different dedicated emulators")
method = "com.ezmenu.app.ArchiveAcceptanceTest#largeArchiveAndPreviousCopyRoundTrip"
component = "com.ezmenu.app.test/androidx.test.runner.AndroidJUnitRunner"

def adb(serial, *parts):
    return subprocess.run([args.adb, "-s", serial, *parts], capture_output=True, check=True).stdout

def test(serial, mode):
    result = adb(serial, "shell", "am", "instrument", "-w", "-e", "class", method, "-e", "archiveMode", mode, component)
    if b"OK (1 test)" not in result:
        raise RuntimeError(result.decode("utf-8", "replace"))
    return result.decode().strip()

def archive(serial):
    return adb(serial, "exec-out", "run-as", "com.ezmenu.app", "cat", "cache/cross-device.ezmenu")

if not args.prepared:
    test(args.source, "send")
data = archive(args.source)
with zipfile.ZipFile(io.BytesIO(data)) as backup:
    count = sum(n.startswith("covers/") for n in backup.namelist())
    size = backup.getinfo("data.json").file_size
assert size > 32 * 1024 * 1024 and count == 403
remote = "/data/local/tmp/ezmenu-" + uuid.uuid4().hex + ".zip"
args.output.parent.mkdir(parents=True, exist_ok=True)
copy = args.output.parent / (uuid.uuid4().hex + ".ezmenu")
try:
    copy.write_bytes(data)
    adb(args.target, "push", str(copy), remote)
    adb(args.target, "shell", "cat " + remote + " | run-as com.ezmenu.app sh -c 'cat > cache/cross-device.ezmenu'")
finally:
    adb(args.target, "shell", "rm", "-f", remote)
    copy.unlink(missing_ok=True)
received = archive(args.target)
source_hash = hashlib.sha256(data).hexdigest()
target_hash = hashlib.sha256(received).hexdigest()
if source_hash != target_hash:
    raise ValueError(f"Transfer mismatch: {len(data)} source bytes, {len(received)} target bytes")
result = test(args.target, "receive")
args.output.parent.mkdir(parents=True, exist_ok=True)
args.output.write_text(json.dumps({"source":args.source, "target":args.target, "archiveSha256":source_hash, "targetSha256":target_hash,
    "archiveBytes":len(data), "dataJsonBytes":size, "photos":count, "receiverResult":result}, indent=2), encoding="utf-8")
print("Cross-device restore passed")
