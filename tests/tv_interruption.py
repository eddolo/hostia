"""Drop an active TV video response and verify automatic recovery and Resume.

Optional Windows integration test. Use a blank disposable emulator started with
-avd NAME -port N -no-window -read-only -no-snapshot -no-audio. Requires the
same isolated Rust browser_fixture binary (127.0.0.1:49231), Android SDK,
Java and FFmpeg as tv_upgrade.py. Both 49231 and 47832 must be free.

Only the synthetic reader and a generated silent test pattern are used. The
proxy relays pinned TLS unchanged. It never logs or decrypts network contents.
The signed candidate remains installed on the read-only AVD until it exits.
"""
import argparse
import hashlib
import os
import re
import select
import shutil
import socket
import socketserver
import subprocess as sp
import sys
import tempfile
import threading
import time
import uuid
from pathlib import Path
from xml.etree import ElementTree as ET

import tv_upgrade as qa
from tv_upgrade import PKG, api, call, require, step


def playback(texts):
    """Only report numeric diagnostics and fixed player labels, never a UI dump."""
    labels = ("Now playing", "Paused", "Buffering…", "Reconnecting…", "Seeking…",
              "▶   Resume", "▶   Play")
    state = next((label for label in labels if label in texts), "unknown")
    ui = "\n".join(texts)
    clock = re.search(r"\b(\d+):(\d{2})\s+/\s+3:00\b", ui)
    elapsed = int(clock[1])*60 + int(clock[2]) if clock else None
    stats = re.search(r"\bRetries (\d+)\b", ui)
    retries = int(stats[1]) if stats else None
    cache = re.search(r"\bCache (\d+(?:\.\d+)?) MiB\b", ui)
    rate = re.search(r"\bLast read (\d+(?:\.\d+)?) Mb/s\b", ui)
    title = "Alpine" in texts
    summary = (f"state={state} title={title} clock_s={elapsed} retries={retries} "
               f"cache_MiB={cache[1] if cache else '-'} last_Mbps={rate[1] if rate else '-'}")
    return title, elapsed, retries, summary


class Relay(socketserver.BaseRequestHandler):
    def handle(self):
        client, proxy = self.request, self.server
        try:
            if proxy.hub.poll() is not None:
                return
            with socket.create_connection(("127.0.0.1", 47832), 3) as upstream:
                client.settimeout(5)
                received = 0
                armed = after_cut = False
                while proxy.hub.poll() is None:
                    ready, _, _ = select.select([client, upstream], [], [], .3)
                    for source in ready:
                        block = source.recv(16384)
                        if not block:
                            return
                        if source is client:
                            # Count only bytes following a fresh request. This
                            # also works if Android reuses a TLS connection.
                            armed, after_cut = proxy.armed.is_set(), proxy.cut.is_set()
                            received = 0
                            upstream.sendall(block)
                            continue
                        # A short outage also delays new handshakes and traffic
                        # on pooled connections, without corrupting TLS records.
                        delay = proxy.offline_until - time.monotonic()
                        if delay > 0:
                            time.sleep(delay)
                        client.sendall(block)
                        received += len(block)
                        if armed and not after_cut and received >= 128 * 1024:
                            # The single video is the only large response.
                            # Its smallest full range is 256 KiB. Close both
                            # ends mid-body, leaving the listener in place.
                            with proxy.lock:
                                if not proxy.cut.is_set():
                                    proxy.interrupted = received
                                    proxy.cut_at = time.monotonic()
                                    proxy.offline_until = proxy.cut_at + 1.5
                                    proxy.cut.set()
                                    client.shutdown(socket.SHUT_RDWR)
                                    return
                        if after_cut:
                            with proxy.lock:
                                proxy.largest = max(proxy.largest, received)
                                if received-len(block) < 256 * 1024 <= received:
                                    proxy.ranges += 1
                                    if not proxy.recovered.is_set():
                                        proxy.recovered_at = time.monotonic()
                                        proxy.recovered.set()
        except OSError:
            # Closing media/preview connections is normal. Progress and a
            # post-outage media response are independently required below.
            return


class Proxy(socketserver.ThreadingTCPServer):
    daemon_threads = True

    def __init__(self, hub):
        self.hub = hub
        self.armed = threading.Event()
        self.cut = threading.Event()
        self.recovered = threading.Event()
        self.lock = threading.Lock()
        self.offline_until = 0
        self.cut_at = self.recovered_at = None
        self.largest = self.ranges = 0
        super().__init__(("127.0.0.1", 0), Relay)

    def report(self):
        with self.lock:
            if self.cut_at is None:
                return "no cut yet"
            first = f"{self.recovered_at-self.cut_at:.2f}" if self.recovered_at is not None else "-"
            return (f"since_cut_s={time.monotonic()-self.cut_at:.2f} first_256KiB_s={first} "
                    f"large_responses={self.ranges} largest_bytes={self.largest}")


def run(args, tmp):
    require(os.name == "nt" and re.fullmatch(r"emulator-[0-9]{4,5}", args.serial),
            "Windows emulator serial required")
    port = int(args.serial.split("-")[1])
    require(5554 <= port <= 5682 and port % 2 == 0, "use an even emulator console port")
    require(not any(os.getenv(k) for k in ("ADB_SERVER_SOCKET", "ANDROID_ADB_SERVER_ADDRESS",
                "ANDROID_ADB_SERVER_PORT", "ADB_SERVER_PORT")), "unexpected ADB server override")
    sdk = args.sdk.resolve(strict=True)
    exe = args.fixture.resolve(strict=True)
    xml = "/sdcard/hostia-interruption-" + uuid.uuid4().hex + ".xml"

    def adb(*cmd, timeout=30):
        return call(sdk/"platform-tools/adb.exe", "-s", args.serial, *cmd,
                    timeout=timeout).decode("utf-8", "replace").strip()

    def shell(*cmd):
        return adb("shell", *cmd)

    def avd():
        return (qa.guard_avd(args.avd, port) == pids and
                adb("emu", "avd", "name").splitlines()[0] == args.avd)

    def key(*codes):
        shell("input", "keyevent", *map(str, codes))
        time.sleep(.3)

    def snapshot():
        if "dumped to" in shell("uiautomator", "dump", xml):
            try:
                tree = ET.fromstring(shell("cat", xml))
            except ET.ParseError:
                return []
            return [n for n in tree.iter("node") if n.get("package") == PKG]
        return []

    def expect(label, refresh=None):
        texts = []
        for _ in range(9):
            if refresh:
                refresh()
            nodes = snapshot()
            if nodes:
                texts = [n.get("text", "") for n in nodes]
            for node in nodes:
                if label in (node.get("text"), node.get("content-desc")):
                    return texts, node
            time.sleep(.35)
        if refresh:
            print("Last visible TV state", playback(texts)[-1], proxy.report(), flush=True)
        raise RuntimeError("missing TV control " + label)

    def tap(label):
        _, node = expect(label)
        x, y, r, b = map(int, re.findall(r"\d+", node.get("bounds")))
        shell("input", "tap", str((x+r)//2), str((y+b)//2))
        time.sleep(.45)

    def paused(phase, *, already_paused=False):
        # Explicit Pause, never toggle when the decoder may still be warming.
        for _ in range(3):
            texts, _ = expect("Paused", lambda: key(19) if already_paused else key(127, 19))
            title, elapsed, retries, summary = playback(texts)
            print(phase, summary, proxy.report(), flush=True)
            if title and elapsed is not None and retries is not None:
                return elapsed, retries
        raise RuntimeError("missing playback clock or buffer diagnostics")

    def viewer():
        rows = api("devices", token=owner)
        require(len(rows) == 1 and rows[0]["user"] == "reader" and rows[0]["sessions"] == 1
                and rows[0]["paired"] and rows[0]["trusted"], "expected one active Viewer device")
        require(not api("tv/requests", token=owner)["rows"], "unexpected pairing request")
        return rows[0]["id"]

    step("Checking isolated fixture, signed TV app and blank read-only emulator")
    qa.guard_fixture(exe)
    apk = tmp/"candidate.apk"
    shutil.copyfile(args.candidate.resolve(strict=True), apk)
    version, code, _ = qa.inspect_apk(*qa.sdk_tools(sdk), apk)
    print("Candidate", version, code, "SHA-256", hashlib.sha256(apk.read_bytes()).hexdigest(), flush=True)
    pids = qa.guard_avd(args.avd, port)
    require(avd() and shell("getprop", "ro.kernel.qemu") == "1" and
            shell("getprop", "sys.boot_completed") == "1", "wrong or unready emulator")
    require("package:"+PKG not in shell("pm", "list", "packages", PKG), "TV app already installed")
    require(not adb("reverse", "--list"), "existing reverse mapping")
    media = tmp/"media"
    media.mkdir()
    # Exceed the largest TV cache (16 MiB) so playback must read more ranges.
    call("ffmpeg", "-v", "error", "-n", "-nostdin", "-f", "lavfi", "-i",
         "testsrc2=size=320x180:rate=20:duration=180", "-c:v", "libx264", "-preset", "ultrafast",
         "-g", "40", "-b:v", "2M", "-minrate", "2M", "-maxrate", "2M", "-bufsize", "4M",
         "-x264-params", "nal-hrd=cbr", "-pix_fmt", "yuv420p", "-movflags", "+faststart",
         "Alpine.mp4", cwd=media, timeout=90)
    require((media/"Alpine.mp4").stat().st_size > 32*1024*1024, "test video is too small")
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith("HOSTIA_")}
    env.update(HOSTIA_TEST_TV="1", HOSTIA_TEST_TV_STORE=str(tmp/"store"), HOSTIA_MEDIA_DIR=str(media),
               HOSTIA_MEDIA_GUEST="reader", LOCALAPPDATA=str(tmp), XDG_DATA_HOME=str(tmp))
    qa.guard_fixture(exe)
    hub = sp.Popen([exe, "--ignored", "--exact", "network::browser_fixture", "--nocapture"],
                   cwd=tmp, env=env, creationflags=qa.FLAGS, stdin=sp.DEVNULL,
                   stdout=sp.PIPE, stderr=sp.STDOUT)
    routed = installed = False
    proxy = None
    try:
        ready = threading.Event()

        def monitor():
            for line in hub.stdout:
                if b"Browser test ready" in line:
                    ready.set()

        threading.Thread(target=monitor, daemon=True).start()
        require(ready.wait(25), "fixture startup timeout")
        qa.guard_listeners(hub)
        owner = qa.login("owner")
        info = api("library", token=owner)["network"]
        require(info["url"].rstrip("/") == "https://127.0.0.1:47832", "wrong TV listener")
        proxy = Proxy(hub)
        threading.Thread(target=proxy.serve_forever, daemon=True).start()
        target = "tcp:" + str(proxy.server_address[1])
        require(avd(), "AVD changed")
        adb("reverse", "--no-rebind", "tcp:47832", target)
        routed = True
        step("Installing and pairing the synthetic Viewer over pinned TLS")
        require("Success" in adb("install", "--no-incremental", str(apk), timeout=100), "APK install failed")
        installed = True
        shell("am", "start", "-W", "-n", PKG+"/.Cinema")
        tap("Enter hub IP or temporary link")
        shell("input", "text", "127.0.0.1:47832")
        if "mInputShown=true" in shell("dumpsys", "input_method"):
            key(4)
        tap("Connect")
        texts, _ = expect("Fingerprints match")
        fp = info["fingerprint"]
        require(len(fp) == 95 and all(fp[i:i+23] in "".join(texts) for i in range(0, 96, 24)),
                "fingerprint mismatch")
        tap("Fingerprints match")
        tap("Request access")
        texts, _ = expect("Approve on the owner dashboard")
        digits, = [text for text in texts if re.fullmatch(r"\d{3} \d{3}", text)]
        request, = api("tv/requests", token=owner)["rows"]
        require(request["digits"] == digits.replace(" ", ""), "pairing mismatch")
        api("tv/requests", dict(**request, action="approve", user="reader", hour=False), owner)
        expect("Alpine")
        device = viewer()
        step("Starting synthetic H.264 playback and checking pre-interruption progress")
        tap("▶   Play")
        time.sleep(5)
        before, retries = paused("Before cut")
        require(before >= 2 and retries == 0, "expected steady playback before interruption")
        qa.guard_listeners(hub)
        require(avd(), "AVD changed")
        step("Cutting the next active video response and holding traffic for 1.5 seconds")
        proxy.armed.set()
        started = time.monotonic()
        key(126)  # Play. No further input until a fresh media response comes through.
        require(proxy.cut.wait(35), "no active video range to interrupt")
        print("Interrupted after", proxy.interrupted, "bytes in flight",
              f"{proxy.cut_at-started:.2f}s from Play", flush=True)
        if not proxy.recovered.wait(50):
            print("Recovery timed out", proxy.report(), flush=True)
            key(19)  # Only show diagnostics. Never manually restart playback.
            print("Last visible TV state", playback([n.get("text", "") for n in snapshot()])[-1], flush=True)
            raise RuntimeError("no fresh video range after interruption")
        print("Fresh video response", proxy.report(), flush=True)
        # A resumed speculative fetch or Android's own transport retry may
        # never hit the demand-only backoff counter. Require the decoder to
        # play beyond even a completely full 16 MiB cache at 2 Mbit/s (67s).
        deadline = proxy.cut_at + 78
        time.sleep(max(0, deadline-time.monotonic()))
        after, retries = paused("After recovery")
        if after < before + 3 or retries == 0:
            # Screen.showStats caches one second and current() uses the last
            # position during a blocked read. Refresh only the paused overlay.
            time.sleep(1.2)
            after, retries = paused("Paused recheck", already_paused=True)
        require(after >= before + 70 + int(proxy.cut_at-started),
                f"clock failed to advance past full cache after cut, {after-before}s elapsed, retries={retries}")
        require(proxy.ranges >= 2, "did not fetch multiple replacement ranges after cut")
        require(viewer() == device, "Viewer device changed during interruption")
        print("Recovered at", after, "seconds from", before, "with", retries, "retries", flush=True)
        step("Checking Viewer checkpoint and opening Resume on the same TV")
        key(4)
        key(4)
        expect("▶   Resume")
        reader = qa.login("reader")
        for _ in range(20):
            rows = api("cinema/progress", token=reader)
            if len(rows) == 1 and abs(rows[0]["seconds"] - after) < 2:
                break
            time.sleep(.25)
        else:
            raise RuntimeError("missing Viewer progress after reconnection")
        tap("▶   Resume")
        time.sleep(5)
        resumed, _ = paused("After Resume")
        require(after < resumed <= after + 15, "Resume did not continue from the checkpoint")
        require(viewer() == device, "Viewer device changed on Resume")
        print("PASS active range cut, fresh ranges beyond cache and Viewer Resume at", resumed, "seconds", flush=True)
    finally:
        try:
            if routed and avd():
                try:
                    if installed:
                        shell("am", "force-stop", PKG)
                    shell("rm", "-f", xml)
                finally:
                    if any(row.split()[-2:] == ["tcp:47832", target]
                           for row in adb("reverse", "--list").splitlines()):
                        adb("reverse", "--remove", "tcp:47832")
        finally:
            if proxy:
                proxy.shutdown()
                proxy.server_close()
            if hub.poll() is None:
                hub.terminate()
            hub.wait(timeout=10)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--serial", required=True, help="emulator-N matching its explicit -port N")
    parser.add_argument("--avd", required=True, help="exact disposable AVD name")
    parser.add_argument("--fixture", type=Path, required=True, help="isolated hostia_hub-<hash>.exe test binary")
    parser.add_argument("--candidate", "--apk", type=Path, required=True, help="signed Hostia TV APK")
    parser.add_argument("--sdk", type=Path, default=Path(os.getenv("ANDROID_HOME") or
                        os.getenv("ANDROID_SDK_ROOT") or Path(os.getenv("LOCALAPPDATA", ""))/"Android/Sdk"))
    options = parser.parse_args()
    try:
        with tempfile.TemporaryDirectory(prefix="hostia-tv-interruption-") as root:
            run(options, Path(root))
    except Exception as exc:
        why = str(exc) if type(exc) is RuntimeError else type(exc).__name__
        print("FAIL during", qa.STAGE, "-", why, file=sys.stderr)
        sys.exit(1)
