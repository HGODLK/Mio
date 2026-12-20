"""在当前进程把 pySerial 的指定端口连接到 DeskOne 私有串口。"""
import os
import runpy
import socket
import sys

class LocalSerial(socket.socket):
    def setsockopt(self, level, key, *args):
        if (level, key) != (socket.IPPROTO_TCP, socket.TCP_NODELAY):
            return super().setsockopt(level, key, *args)

def main():
    if len(sys.argv) < 3 or not sys.argv[1].isalnum():
        sys.exit("用法：python3 /opt/deskone/desk-usb.py 设备码 esptool [参数] 或 脚本.py")
    name, program, *args = sys.argv[1:]
    port = "rfc2217://deskone.local:2217"
    os.environ["DESKONE_SERIAL"] = port
    connect = socket.create_connection
    def local(address, *a, **kw):
        if address != ("deskone.local", 2217):
            return connect(address, *a, **kw)
        stream = LocalSerial(socket.AF_UNIX, socket.SOCK_STREAM)
        try:
            stream.settimeout(60)
            stream.connect("\0deskone-usb-" + name)
            if stream.recv(1) != b"\x01":
                raise PermissionError("DeskOne 未授权本次串口连接")
            stream.settimeout(5)
            return stream
        except BaseException:
            stream.close()
            raise
    socket.create_connection = local
    if program == "esptool":
        sys.argv = ["esptool", "--port", port, *args]
        runpy.run_module("esptool", run_name="__main__", alter_sys=True)
    else:
        sys.argv = [program, *args]
        sys.path.insert(0, os.path.dirname(os.path.abspath(program)))
        runpy.run_path(program, run_name="__main__")

if __name__ == "__main__":
    main()
