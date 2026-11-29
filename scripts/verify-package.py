#!/usr/bin/env python3
"""Verify the release archive, then start its launcher using only the bundled JVM."""
import hashlib
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess
import zipfile

root = Path(__file__).resolve().parent.parent
archives = sorted((root / "build/releases").glob("HookStudio-*"))
archives = [p for p in archives if p.name.endswith((".zip", ".tar.gz"))]
if len(archives) != 1:
    raise SystemExit(f"Expected one release archive, found: {archives}")
archive = archives[0]
expected = archive.with_name(archive.name + ".sha256").read_text().split()[0]
digest = hashlib.sha256()
with archive.open("rb") as stream:
    for block in iter(lambda: stream.read(1024 * 1024), b""):
        digest.update(block)
assert digest.hexdigest() == expected, "Release checksum mismatch"
# Exercise real Unicode, whitespace and shell metacharacters in installation paths.
destination = root / "build/package-check/安装 目录 & %PATH% !"
if destination.exists():
    shutil.rmtree(destination)
destination.mkdir(parents=True)
if archive.suffix == ".zip":
    with zipfile.ZipFile(archive) as bundle:
        assert bundle.testzip() is None, "Corrupt ZIP entry"
    if platform.system() == "Darwin":
        subprocess.run(["ditto", "-x", "-k", str(archive), str(destination)], check=True)
    else:
        with zipfile.ZipFile(archive) as bundle:
            bundle.extractall(destination)
else:
    subprocess.run(["tar", "-xzf", str(archive), "-C", str(destination)], check=True)
image = destination / ("HookStudio.app" if platform.system() == "Darwin" else "HookStudio")
if platform.system() == "Darwin":
    launcher = image / "Contents/MacOS/HookStudio"
elif platform.system() == "Windows":
    launcher = image / "HookStudio.exe"
else:
    launcher = image / "bin/HookStudio"
report = root / "build/package-check/report.json"
report.unlink(missing_ok=True)
environment = os.environ.copy()
for key in ("JAVA_HOME", "JDK_HOME", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"):
    environment.pop(key, None)
result = subprocess.run([str(launcher), "--smoke-test", str(report)], env=environment, timeout=120)
assert result.returncode == 0, f"Packaged launcher exited with {result.returncode}"
assert report.is_file(), "Packaged application did not write a smoke report"
data = json.loads(report.read_text(encoding="utf-8"))
assert data["status"] == "passed" and data["assertions"] >= 20, data
assert data["version"] == (root / "VERSION").read_text().strip(), "Bundled version is incorrect"
assert Path(data["javaHome"]).resolve().is_relative_to(image.resolve()), "Application used an external JVM"
print(json.dumps(data, ensure_ascii=False, indent=2))
print(f"Verified archive and native launcher: {archive.name}")
