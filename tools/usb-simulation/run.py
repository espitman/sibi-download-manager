"""Run only on the disposable Sim015 Android emulator. It will reboot once."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import collections
import hashlib
import pathlib
import subprocess
import threading
import time
import uuid

ADB = ["adb", "-s", "emulator-5576"]
APP = "com.espitman.sdm"
RUNNER = APP + "/.download.UsbSimulation"
APK = pathlib.Path("app/build/usb-simulation/outputs/apk/debug/app-debug.apk")
payload = bytes(range(256)) * 8192
digest = hashlib.sha256(payload).hexdigest()
requests = collections.Counter()


class Source(BaseHTTPRequestHandler):
    def do_GET(self):
        requests[self.path] += 1
        self.send_response(200)
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)


def adb(*args, timeout=100):
    return subprocess.check_output(ADB + list(args), text=True, timeout=timeout).strip()


def check_emulator():
    if adb("emu", "avd", "name").splitlines()[0] != "Sim015" or adb("shell", "getprop", "ro.boot.qemu") != "1":
        raise RuntimeError("Only the disposable Sim015 emulator is supported")


def boot_id():
    return adb("shell", "cat", "/proc/sys/kernel/random/boot_id")


def run_case(mode):
    key = "usb" + uuid.uuid4().hex
    cmd = ["shell", "am", "instrument", "-w", "-e", "id", key, "-e", "mode"]
    if mode in ("process", "boot"):
        proc = subprocess.Popen(ADB + cmd + [mode, RUNNER], stdout=subprocess.PIPE, text=True)
        for _ in range(90):
            if proc.poll() is not None:
                raise RuntimeError(proc.stdout.read())
            if subprocess.call(ADB + ["shell", "run-as", APP, "test", "-f", "files/" + key + "/checkpoint"]) == 0:
                break
            time.sleep(0.5)
        else:
            raise TimeoutError("Copy never reached midpoint")
        check_emulator()
        if mode == "process":
            adb("shell", "am", "force-stop", APP)
        else:
            before = boot_id()
            adb("reboot")
            for _ in range(150):
                time.sleep(2)
                try:
                    if boot_id() != before and adb("shell", "getprop", "sys.boot_completed") == "1":
                        break
                except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
                    continue
            else:
                raise TimeoutError("Android did not reboot")
            check_emulator()
            print("Android reboot confirmed", before, boot_id(), flush=True)
            adb("reverse", "tcp:18515", "tcp:18515")
        proc.communicate(timeout=30)
        result = adb(*cmd, "recover", "-e", "trigger", mode, RUNNER)
    else:
        result = adb(*cmd, mode, RUNNER)
    offset = {"start": 0, "end": len(payload)}.get(mode, len(payload) // 2)
    expected = f"PASS offset={offset} source={digest} destination={digest}"
    count = requests["/" + key]
    if expected not in result or count != 1:
        raise RuntimeError(f"{mode} requests={count} {result}")
    print(mode, expected, "HTTP", count, flush=True)


if __name__ == "__main__":
    check_emulator()
    print(adb("install", "-r", str(APK), timeout=200))
    with ThreadingHTTPServer(("127.0.0.1", 18515), Source) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        adb("reverse", "tcp:18515", "tcp:18515")
        try:
            for scenario in ("start", "middle", "end", "process", "boot"):
                run_case(scenario)
        finally:
            server.shutdown()
            adb("reverse", "--remove", "tcp:18515")
