"""从官方源码构建 Android 接入层，只从校验过的发行包取引擎和资源。"""
import hashlib
from pathlib import Path
import subprocess
import sys
import zipfile

abi, output = sys.argv[1:]
out = Path(output)
rev = "4eb1f060b6fff3543c6d1f8a4b1b2417964b389c"
digest = {
    "x86_64": "504935efb27ae6507ed3824c0e1b1d58397e6438874a753dad897cd434b1b81c",
    "arm64-v8a": "3df867baa5b6b89ea540ddf09b0211a71e9b57149b1b8e503fa58ed0ef160b60",
}[abi]
cache = Path.home() / ".gradle" / "deskone-office"
cache.mkdir(parents=True, exist_ok=True)
repo = cache / rev
if not (repo / ".git").exists():
    subprocess.run(["git", "init", str(repo)], check=True)
git = ["git", "-C", str(repo)]
if subprocess.run(git + ["cat-file", "-e", rev], stderr=subprocess.DEVNULL).returncode:
    subprocess.run(git + ["fetch", "--depth=1", "https://gerrit.collaboraoffice.com/online", rev], check=True)
apk = cache / (digest + ".apk")
if not apk.exists():
    url = "https://www.collaboraoffice.com/downloads/Collabora-Office-Android-Snapshot/"
    url += f"collabora-office-mobile-26.04.7.0-1023-snapshot-{abi}-2026-12-11.apk"
    subprocess.run(["curl", "-fLsS", "--retry", "2", url, "-o", str(apk.with_suffix(".part"))], check=True)
    apk.with_suffix(".part").replace(apk)
with apk.open("rb") as stream:
    sha = hashlib.sha256()
    for part in iter(lambda: stream.read(1024 * 1024), b""):
        sha.update(part)
    if sha.hexdigest() != digest:
        raise ValueError("Collabora 包校验失败")
out.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(apk) as z:
    for name in z.namelist():
        if name.startswith(("lib/" + abi + "/", "assets/")) and not name.startswith("assets/dexopt/"):
            z.extract(name, out)
with subprocess.Popen(git + ["archive", "--format=zip", rev + ":android/lib/src/main", "java", "res"], stdout=subprocess.PIPE) as proc:
    import io
    with zipfile.ZipFile(io.BytesIO(proc.stdout.read())) as z:
        z.extractall(out)
    if proc.wait():
        raise RuntimeError("无法提取 Collabora Android 源码")
# 使用模块保留规则保护 JNI，替代上游独立编译器注解。
for file in (out / "java").rglob("*.java"):
    lines = file.read_text(encoding="utf8").splitlines()
    file.write_text("\n".join(line for line in lines if not line.strip().startswith(
        ("import com.android.tools.r8.keepanno.", "@UsedByNative"))) + "\n", encoding="utf8")
(out / "res/values/deskone.xml").write_text('<resources><string name="app_name">DeskOne</string></resources>')
