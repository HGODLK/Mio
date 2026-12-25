#!/usr/bin/python3
"""通过同 UID 的本地连接访问用户选择的设备。"""
import array, ctypes, json, os, runpy, socket, sys

def request(*args):
    sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    sock.settimeout(60)
    sock.connect("\0" + os.environ["DESK_DEVICE_SOCKET"])
    sock.sendall((" ".join(args) + "\n").encode())
    return sock

def run_usb(key, command, *args):
    if not key.isdecimal(): sys.exit("USB 设备 ID 应为数字")
    with request("usb",key) as sock:
        data, controls, _, _ = sock.recvmsg(128, socket.CMSG_SPACE(4))
        if not controls or controls[0][:2] != (socket.SOL_SOCKET, socket.SCM_RIGHTS):
            sys.exit(data.decode() or "请先在设备面板授权该 USB 设备")
        fd = array.array("i",controls[0][2][:4])[0]
    os.set_inheritable(fd,True)
    if command=="fd":
        os.environ["DESK_USB_FD"]=str(fd)
        os.execvp(args[0],args)
    # adb 和 fastboot 的 usbfs 枚举只展示一个已授权节点。
    root = "/tmp/deskone-usb-"+key
    os.makedirs(root+"/001",mode=0o700,exist_ok=True)
    os.close(os.open(root+"/001/001", os.O_CREAT|os.O_RDONLY|os.O_NOFOLLOW,0o600))
    os.environ.update(DESK_USB_FD=str(fd),DESK_USB_BUS=root,DESK_USB_DIR=root+"/001",
                      LD_PRELOAD="/opt/deskone/devices/lib/device_fd.so",ADB_LIBUSB="0")
    if command=="adb":
        os.environ["ADB_SERVER_SOCKET"]="localfilesystem:/tmp/desk-adb-"+key
    if command=="pyusb":
        os.execv(sys.executable,[sys.executable,__file__,"_pyusb",*args])
    os.execvp(command,[command,*args])

def main(args):
    if args and args[0]=="_pyusb":
        ctypes.CDLL("libusb-1.0.so.0",mode=ctypes.RTLD_GLOBAL)
        import usb.backend.libusb1 as backend
        lib=ctypes.CDLL(None)
        backend._load_library=lambda *a,**kw: lib
        sys.argv=args[1:]
        runpy.run_path(sys.argv[0],run_name="__main__")
    elif len(args)>=3 and args[0]=="usb":
        run_usb(*args[1:])
    elif len(args) in (3,4) and args[:2]==["serial","open"]:
        with request("open",*args[2:]) as sock:
            # 用户可能要依次确认系统授权和应用内权限。
            sock.settimeout(120)
            reply=json.loads(sock.makefile("r",encoding="utf-8").read() or '{"error":"DeskOne 未响应"}')
        if "error" in reply: sys.exit(reply["error"])
        print(json.dumps(reply,ensure_ascii=False))
    elif len(args)>=2 and args[0]=="serial":
        script="/opt/deskone/desk-usb.py"
        os.execv(sys.executable,[sys.executable,script,args[1],*(args[2:] or ["monitor"])])
    elif args and args[0]=="spp":
        import select
        with request(*args) as sock:
            sock.settimeout(None)
            while True:
                for src in select.select([sock,0],[],[])[0]:
                    b=os.read(0,4096) if src==0 else sock.recv(4096)
                    if not b: return
                    if src==0: sock.sendall(b)
                    else: sys.stdout.buffer.write(b);sys.stdout.buffer.flush()
    elif not args or args[0] in ("list","ble"):
        with request(*(args or ["list"])) as sock:
            for line in sock.makefile("r"):
                print(line.rstrip(),flush=True)
    else:
        sys.exit("desk-device list | serial open 端口 [baud] | serial ID monitor/pty [baud] | usb ID lsusb/dfu-util/adb/fastboot/pyusb/命令 | ble list/read/write/notify | spp")

if __name__=="__main__":
    main(sys.argv[1:])
