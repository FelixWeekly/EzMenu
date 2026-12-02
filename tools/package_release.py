"""Build both variants together, check their actual Android manifests, then emit a local handoff."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument("--sdk", type=Path, required=True)
parser.add_argument("--java-home", type=Path, required=True)
args = parser.parse_args()
env = dict(os.environ, JAVA_HOME=str(args.java_home))
env["PATH"] = str(args.java_home / "bin") + os.pathsep + env["PATH"]

def run(*cmd):
    return subprocess.check_output(list(map(str, cmd)), cwd=root, env=env, stderr=subprocess.STDOUT).decode("utf-8", "replace")

def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()

def source_digest():
    # Include tracked and newly added build inputs, independent of Git newline conversion.
    paths = run("git", "ls-files", "--cached", "--others", "--exclude-standard", "app/src", "app/build.gradle.kts",
                "app/proguard-rules.pro", "gradle", "gradle.properties", "build.gradle.kts", "settings.gradle.kts").splitlines()
    sha = hashlib.sha256()
    for name in sorted(paths):
        path = root / name
        if path.is_file():
            sha.update(name.encode() + b"\0" + bytes.fromhex(digest(path)))
    return sha.hexdigest()

config = (root / "app/build.gradle.kts").read_text(encoding="utf-8")
version = re.search(r'versionName\s*=\s*"([^"]+)"', config)[1]
code = re.search(r"versionCode\s*=\s*(\d+)", config)[1]
build_tools = args.sdk / "build-tools" / re.search(r'buildToolsVersion\s*=\s*"([^"]+)"', config)[1]
source = source_digest()
subprocess.run([str(root / "gradlew.bat"), "--offline", ":app:assembleDebug", ":app:assembleRelease",
                "--console=plain"], env=env, cwd=root, check=True)
if source != source_digest():
    raise RuntimeError("Build inputs changed during packaging")
variants = [("debug", "app-debug.apk", "preview"), ("release", "app-release-unsigned.apk", "unsigned")]
entries = []
for variant, filename, label in variants:
    apk = root / "app/build/outputs/apk" / variant / filename
    manifest = run(build_tools / "aapt.exe", "dump", "badging", apk).splitlines()[0]
    if not all(part in manifest for part in ("name='com.ezmenu.app'", "versionCode='" + code + "'", "versionName='" + version + "'")):
        raise RuntimeError("APK manifest mismatch: " + manifest)
    signature = subprocess.run([str(args.java_home / "bin/java.exe"), "-jar", str(build_tools / "lib/apksigner.jar"),
                                "verify", "--print-certs", str(apk)], capture_output=True, env=env)
    output = (signature.stdout + signature.stderr).decode("utf-8", "replace")
    if variant == "debug":
        if signature.returncode or "certificate SHA-256 digest:" not in output:
            raise RuntimeError(output)
        signed = next(line.split(": ",1)[1] for line in output.splitlines() if "certificate SHA-256 digest:" in line)
    else:
        if signature.returncode == 0 or not any(word in output for word in ("No JAR signatures", "Missing META-INF/MANIFEST.MF")):
            raise RuntimeError("Unexpected Release signing result: " + output)
        signed = None
    entries.append((apk, {"filename": "EzMenu-" + version + "-" + label + ".apk", "variant": variant,
                          "applicationId": "com.ezmenu.app", "versionName": version, "versionCode": int(code),
                          "signing": "debug-signed" if signed else "unsigned", "signerCertificateSha256": signed,
                          "sha256": digest(apk), "bytes": apk.stat().st_size}))
dest = root / "dist" / version
dest.mkdir(parents=True, exist_ok=True)
for apk, info in entries:
    shutil.copy2(apk, dest / info["filename"])
    if digest(dest / info["filename"]) != info["sha256"]:
        raise IOError("APK handoff checksum mismatch")
manifest = {"baseCommit": run("git", "rev-parse", "HEAD").strip(), "worktreeChanges": run("git","status","--porcelain").splitlines(),
            "buildInputSha256": source, "artifacts": [entry for _, entry in entries]}
(dest / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
(dest / "SHA256SUMS.txt").write_text("".join(i["sha256"] + "  " + i["filename"] + "\n" for _, i in entries), encoding="utf-8")
index = root / "dist/SHA256SUMS.txt"
current = {version + "/" + info["filename"]: info["sha256"] for _, info in entries}
existing = index.read_text(encoding="utf-8").splitlines() if index.exists() else []
lines = [line for line in existing if len(line.split(maxsplit=1)) == 2 and line.split(maxsplit=1)[1] not in current]
lines.extend(value + "  " + name for name, value in current.items())
index.write_text("\n".join(lines) + "\n", encoding="utf-8")
print(dest)
