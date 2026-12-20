"""从官方源码构建 Android 接入层，只从校验过的发行包取引擎和资源。"""
import hashlib
import io
import tarfile
import shutil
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
# 文档指定字体优先，最后才匹配更纱黑体。
fonts = out / "assets/unpack/etc/fonts/fonts.conf"
config = fonts.read_text(encoding="utf8").replace("/data/data/com.collabora.libreoffice/fontconfig", "/data/data/io.github.shuyunr.mio/fontconfig")
config = config.replace("</fontconfig>", """<dir prefix="relative">../../user/fonts</dir>
<match target="pattern"><edit name="family" mode="append_last"><string>Sarasa UI SC</string></edit></match>
</fontconfig>""")
fonts.write_text(config, encoding="utf8")
# Office 预览允许读取含宏文件，默认禁止执行文档脚本。
registry = out / "assets/share/registry/main.xcd"
xml = registry.read_bytes()
pos = xml.index(b'oor:name="DisableMacrosExecution"')
flag = xml.index(b"<value>", pos)
if not xml.startswith(b"<value>false</value>", flag):
    raise ValueError("请核对 Office 宏安全配置")
registry.write_bytes(xml[:flag] + xml[flag:].replace(b"<value>false</value>", b"<value>true</value>", 1))
with subprocess.Popen(git + ["archive", "--format=zip", rev + ":android/lib/src/main", "java", "res"], stdout=subprocess.PIPE) as proc:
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

# 嵌入预览不弹出独立窗口。仅调整构建时解出的 Android 界面，不改动内核。
android_lib = out / "java/org/libreoffice/androidlib"
for name, before, after in [
    ("ProgressDialog.java", "mProgressDialog.show();", "/* 由宿主显示进度 */"),
    ("LOActivity.java", "showReadOnlyToast();", "{ /* 宿主始终只读 */ }"),
]:
    source = android_lib / name
    text = source.read_text(encoding="utf8")
    if before not in text:
        raise RuntimeError("请重新核对嵌入预览接口 " + name)
    source.write_text(text.replace(before, after), encoding="utf8")

# 在第一次布局前收起工具栏和导航，保留文档画布和放映容器。
# 页面安全策略只允许外部样式，追加到引擎已经引用的样式文件。
css = out / "assets/dist/bundle.css"
style = """
:root { --mio-canvas-only: 1 }
html body * { visibility:hidden!important; pointer-events:none!important }
html body #document-canvas,html body #presenter-container,html body #presenter-container canvas,
html body #presenter-container video { visibility:visible!important }
html body #map { overflow:hidden!important }
html body #document-canvas { pointer-events:none!important }
html body #presenter-container { z-index:2147483646!important;background:black!important }

#main-menu,#toolbar-wrapper,#toolbar-row,#toolbar-up,#formulabar-row,#toolbar-down,
#toolbar-search,#mobile-edit-button,#mobile-progress-bar,#navigation-sidebar,
#navigator-floating-icon,#spreadsheet-toolbar,#sidebar-dock-wrapper,#aichat-dock-wrapper,
#notespanel-dock-wrapper,#navigator-dock-wrapper,#mobile-wizard,#closebuttonwrapper,
#document-titlebar,#main-menu-btn,#toolbar-mobile-back,#toolbar-hamburger,
#toolbar-logo,#viewMode,#presentation-toolbar,#slide-sorter,.leaflet-control-container,
.notebookbar,#notebookbar,#status-bar,#toolbar-bottom,#toolbar-mobile,#menu-bar,
#toolbar-wrapper + .separator,.jsdialog-overlay,.ui-snackbar,.leaflet-cursor {
display:none!important
}
#main-document-content,#document-and-notes,#document-container,#map,#presenter-container {
position:absolute!important; inset:0!important; width:100%!important; height:100%!important;
margin:0!important; padding:0!important; border:0!important
}
body {overflow:hidden!important;user-select:none!important;-webkit-user-select:none!important}
"""
with css.open("a", encoding="utf8") as sheet:
    sheet.write(style)

# 放映层独立于连续预览层，画布按预览窗口的实际尺寸等比居中。
with css.open("a", encoding="utf8") as sheet:
    sheet.write("""
html body.mio-playing #document-canvas { visibility:hidden!important }
html body.mio-playing #presenter-container,html body.mio-playing #slideshow-container {
  position:fixed!important;inset:0!important;width:100%!important;height:100%!important;
  display:block!important;opacity:1!important;visibility:visible!important;transform:none!important;
  overflow:hidden!important;background:#000!important;z-index:2147483646!important
}
html body.mio-playing #slideshow-canvas {
  position:absolute!important;inset:0!important;width:100%!important;height:100%!important;
  display:block!important;opacity:1!important;visibility:visible!important;transform:none!important;
  object-fit:contain!important;object-position:center!important
}
""")
shutil.copyfile("reader.js", css.parent / "mio-reader.js")
html = css.parent / "cool.html"
page = html.read_text(encoding="utf8")
assert "</head>" in page
html.write_text(page.replace("</head>", '<script src="mio-reader.js"></script></head>'), encoding="utf8")

# 技能包独立压缩，运行时仅按任务解开所需目录。
def artifact(name, url, checksum):
    target = cache / name
    if not target.exists():
        subprocess.run(["curl", "-fLsS", "--retry", "2", url, "-o", str(target)], check=True)
    if hashlib.sha256(target.read_bytes()).hexdigest() != checksum:
        raise ValueError(f"{name} 校验失败")
    return target

tools = out / "assets" / "deskone-office"
tools.mkdir(exist_ok=True)
arch = "arm64" if abi == "arm64-v8a" else "x64"
cli = artifact("cli-" + arch, "https://github.com/iOfficeAI/OfficeCLI/releases/download/v1.0.165/officecli-linux-" + arch,
    "c70f153ade9e0a141b5054f6aa9b98b26d2066de121c35da9541cf25f5d30c48" if arch == "arm64" else
    "cd86f8811322388cbc3790f720aa712271182b467b94b21cc4e32b7d124e9396")
shutil.copyfile(cli, tools / "officecli")
packs = [
    ("iOfficeAI/OfficeCLI", "b7f745c47e596795ca699e083dc23a43eed23c88",
     "b908ab19cdcf903dac71234bfa5903e2f58f1e32b7b25efd67767d046666783c",
     ["officecli", "officecli-docx", "officecli-pptx", "officecli-xlsx"]),
    ("hugohe3/ppt-master", "73ced775da71a3d7bf3490ce7f7daefb031da5b5",
     "8b67534422c6d1a8db824a7df19775b41c1583025c514da635329cf016352a07", ["ppt-master"]),
    ("anthropics/skills", "c82f95bc9d46711013adb11f692bcd915f559ce0",
     "65c026a92ff7d26e338efefb8815249233d1d5f25c0d99ffb0bda7a13cc6041c", ["docx", "pptx", "xlsx", "pdf"]),
]
for repo_name, revision, checksum, skills in packs:
    source = artifact(revision + ".zip", f"https://codeload.github.com/{repo_name}/zip/{revision}", checksum)
    with zipfile.ZipFile(source) as z, tarfile.open(tools / (skills[0] + ".tgz"), "w:gz", compresslevel=4) as bundle:
        for entry in z.infolist():
            path = entry.filename.split("/", 1)[-1]
            if entry.is_dir() or ".." in path.split("/") or path.startswith("/"):
                continue
            if path in ("LICENSE", "NOTICE", "THIRD-PARTY-NOTICES.txt", "THIRD_PARTY_NOTICES.md"):
                path = repo_name.replace("/", "-") + "/" + path
            elif any(path.startswith("skills/" + name + "/") for name in skills):
                path = path[7:]
            else:
                continue
            data = z.read(entry)
            info = tarfile.TarInfo(path)
            info.size = len(data)
            info.mode = 0o755 if path.endswith((".py", ".sh")) else 0o644
            bundle.addfile(info, io.BytesIO(data))
