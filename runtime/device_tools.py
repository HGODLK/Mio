"""从锁定的 Ubuntu 包生成设备工具，不改变用户的根文件系统。"""
import concurrent.futures, hashlib, io, json, os, subprocess, sys, tarfile, zipfile
from pathlib import Path
from lib.rtbuild import read_deb

base = Path(__file__).resolve().parent
arch = {"x86_64":"amd64","arm64-v8a":"arm64"}[sys.argv[1]]
output = Path(sys.argv[2])
output.mkdir(parents=True,exist_ok=True)
cache = base / ".cache/ubuntu/debs"
cache.mkdir(parents=True,exist_ok=True)
packages = json.loads((base/"locks/devices.json").read_text())[arch]
sources = ["mirrors.huaweicloud.com/ubuntu","archive.ubuntu.com/ubuntu"] if arch=="amd64" else ["mirrors.huaweicloud.com/ubuntu-ports","ports.ubuntu.com/ubuntu-ports"]

def fetch(package):
    path, sha = package
    dest = cache / Path(path).name
    if dest.exists() and hashlib.sha256(dest.read_bytes()).hexdigest()==sha:
        return dest
    for source in sources:
        data = subprocess.run(["curl","-fsSL","--max-time","45","https://"+source+"/"+path],stdout=subprocess.PIPE).stdout
        if hashlib.sha256(data).hexdigest()==sha:
            dest.write_bytes(data)
            return dest
    raise RuntimeError(path)

with concurrent.futures.ThreadPoolExecutor(6) as pool, zipfile.ZipFile(output/"devices.zip","w",zipfile.ZIP_DEFLATED) as z:
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
    clang = sorted((sdk/"ndk").glob("*/toolchains/llvm/prebuilt/*/bin/clang" + (".exe" if os.name=="nt" else "")))[-1]
    target = "x86_64" if arch=="amd64" else "aarch64"
    lib = output.parent/("device-"+arch+".so")
    subprocess.run([str(clang), "--target="+target+"-linux-gnu", "-fuse-ld=lld", "-nostdlib", "-shared", "-fPIC",
                    "-O2", "-o",str(lib),str(base/"device_fd.c")],check=True)
    z.write(lib,"lib/device_fd.so")
    z.write(base/"desk-device.py","bin/desk-device")
    for file in pool.map(fetch, packages):
        with tarfile.open(fileobj=io.BytesIO(read_deb(str(file))[1])) as tar:
            for e in tar:
                path = e.name.removeprefix("./")
                if not (e.isfile() or e.issym()): continue
                if path.startswith("usr/lib/python3/dist-packages/"):
                    name = "python/"+path.split("/",4)[4]
                elif path.startswith(("usr/lib/","lib/")) and ".so" in path:
                    name = "lib/"+e.name.split("/")[-1]
                elif path in ("usr/bin/adb","usr/bin/fastboot","usr/bin/lsusb","usr/bin/dfu-util"):
                    name = "bin/"+path.split("/")[-1]
                elif path.startswith("usr/share/doc/") and path.endswith("/copyright"):
                    name = path[14:]
                else: continue
                if name not in z.namelist(): z.writestr(name,tar.extractfile(e).read())
