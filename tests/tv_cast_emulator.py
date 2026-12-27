"""Optional Windows integration test for the signed Hostia TV Cast receiver.

Use a blank disposable AVD already started with -avd NAME -port N -no-window
-read-only -no-snapshot -no-audio. Supply the trusted APK digest separately
and the isolated Rust test executable built for 127.0.0.1:49231 as described
in tv_upgrade.py. Requires Pillow, the Android SDK, Java and FFmpeg.

Example from the repository root:
  python -B tests/tv_cast_emulator.py --avd Music58 --serial emulator-5580 \
      --fixture PATH_TO_TEST_EXE --candidate PATH_TO_APK --sha256 APK_DIGEST

The test only calls loopback. The unmodified APK can perform its normal
startup update check. The test neither launches nor closes the emulator and
does not change network settings. Close the read-only AVD to discard the app.
Use --self-test to check synthetic data and protocol logic without any device.
"""
import argparse
import hashlib
import http.client
import io
import json
import os
from pathlib import Path
import queue
import re
import secrets
import shutil
import struct
import subprocess as sp
import sys
import tempfile
import threading
import time
import uuid
from xml.etree import ElementTree as ET

from PIL import Image, ImageDraw

import tv_upgrade as upgrade
from tv_upgrade import FLAGS, PKG, api, call, guard_avd, guard_fixture, guard_listeners, require, step


RATE = 20
COLORS = ((225, 44, 86), (20, 150, 220))
PCM = bytes(24000 * 2 // RATE)


def packets(scene):
    """The real tab protocol carries mono signed 16-bit 24 kHz PCM and one JPEG."""
    frames = []
    for n in range(RATE):
        image = Image.new("RGB", (640, 360), COLORS[scene])
        draw = ImageDraw.Draw(image)
        draw.rectangle((0, 0, 639, 40), fill="#092923")
        draw.ellipse((17, 12, 33, 28), fill="#8cf2cf")
        draw.rectangle((24, 288, 616, 306), fill="#092923")
        draw.rectangle((24, 288, 24 + 592 * (n + 1) // RATE, 306), fill="#8cf2cf")
        jpeg = io.BytesIO()
        image.save(jpeg, format="JPEG", quality=86)
        frames.append(b"HTA1" + struct.pack(">I", len(PCM)) + PCM + jpeg.getvalue())
    return frames


def visible(image, scene):
    # Probe both halves of the decoded image, away from pointer and toast overlays.
    # The TV fits the 16:9 picture inside its viewport, including any black bars.
    rgb = image.convert("RGB")
    w, h = rgb.size
    for direction in (-1, 1):
        x = w // 2 + direction * int(min(w, h * 16 / 9) * .23)
        if any(abs(a-b) > 34 for a, b in zip(rgb.getpixel((x, h // 2)), COLORS[scene])):
            return False
    return True


class Bridge:
    """Minimal loopback stand-in for the sender and the Cast Remote extension."""
    def __init__(self, code, owner):
        require(re.fullmatch(r"[a-f0-9]{32}", code), "unexpected receiver identifier")
        self.endpoint = "/api/cast/send/" + code
        self.headers = {"Origin": "http://127.0.0.1:49231", "Authorization": "Bearer " + owner}
        self.connection = http.client.HTTPConnection("127.0.0.1", 49231, timeout=3)
        self.key = ""

    def send(self, packet, enabled=True):
        mime = "application/x-hostia-controls" if enabled else "application/octet-stream"
        self.connection.request("POST", self.endpoint, packet, {**self.headers, "Content-Type": mime})
        response = self.connection.getresponse()
        response.read()
        require(response.status == 204, "hub rejected synthetic frame")
        return response.getheader("X-Hostia-Remote")

    def commands(self, pointer=None, ended=False):
        # The companion never receives the owner token or receiver code.
        if pointer is not None:
            self.key = secrets.token_hex(32)
        headers = {"X-Hostia-Companion": self.key}
        if pointer is not None:
            headers.update({"X-Hostia-Join": "1", "X-Hostia-Pointer": "1" if pointer else "0"})
        self.connection.request("GET", "/api/cast/companion", headers=headers)
        response = self.connection.getresponse()
        data = response.read()
        require(response.status == (410 if ended else 200), "unexpected companion status")
        return [] if ended else json.loads(data)

    def close(self):
        self.connection.close()


class Sender:
    def __init__(self, bridge):
        self.bridge = bridge
        self.frames = [packets(0), packets(1)]
        self.scene = 0
        self.stop = threading.Event()
        self.commands = queue.Queue()
        self.worker = threading.Thread(target=self.pump, daemon=True)
        self.failure = False

    def connect(self, packet, scene):
        if scene:
            # Withdraw the previous grant before pairing a new pointer companion.
            require(self.bridge.send(packet, False) == "off", "controls still granted")
            self.bridge.commands(ended=True)
        require(self.bridge.send(packet) == "waiting", "receiver did not request companion")
        require(self.bridge.commands(pointer=bool(scene)) == [], "unexpected commands on join")

    def pump(self):
        try:
            active = -1
            i = 0
            while not self.stop.is_set():
                started = time.monotonic()
                scene = self.scene
                packet = self.frames[scene][i % RATE]
                if scene != active:
                    self.connect(packet, scene)
                    active = scene
                status = self.bridge.send(packet)
                require(status == ("pointer" if scene else "connected"), "companion lost controls")
                for action in self.bridge.commands():
                    self.commands.put(action)
                i += 1
                self.stop.wait(max(0, started + 1 / RATE - time.monotonic()))
        except Exception:
            self.failure = True

    def wait_for(self, expected):
        try:
            actual = self.commands.get(timeout=5)
        except queue.Empty:
            raise RuntimeError("no command from TV remote") from None
        require(actual == expected, "unexpected TV remote command")

    def finish(self):
        self.stop.set()
        self.worker.join(6)
        require(not self.worker.is_alive() and not self.failure, "Cast sender interrupted")


def self_test():
    class LocalBridge:
        state = "off"

        def send(self, packet, enabled=True):
            if not enabled:
                self.state = "off"
            elif self.state == "off":
                self.state = "waiting"
            return self.state

        def commands(self, pointer=None, ended=False):
            if ended:
                require(self.state == "off", "grant persisted")
            elif pointer is not None:
                require(self.state == "waiting", "unexpected join")
                self.state = "pointer" if pointer else "connected"
            return []

    sender = Sender(LocalBridge())
    for scene, frames in enumerate(sender.frames):
        sender.connect(frames[0], scene)
        require(len(set(frames)) == RATE, "animation does not advance")
        for data in frames:
            magic, n = struct.unpack(">4sI", data[:8])
            require(magic == b"HTA1" and n*RATE == 48000 and data[8:8+n] == PCM, "invalid audio packet")
            with Image.open(io.BytesIO(data[8+n:])) as image:
                require(image.format == "JPEG" and visible(image, scene) and not visible(image, 1-scene),
                        "synthetic scene cannot be distinguished")
    print("PASS synthetic JPEG scenes, silent HTA1 audio and simulated control grants")


def run(args, tmp):
    step("Checking the test fixture and signed APK")
    require(os.name == "nt" and re.fullmatch(r"emulator-\d{4,5}", args.serial), "Windows emulator required")
    port = int(args.serial.split("-")[1])
    require(5554 <= port <= 5682 and port % 2 == 0, "invalid emulator port")
    require(not any(os.getenv(k) for k in ("ADB_SERVER_SOCKET", "ANDROID_ADB_SERVER_ADDRESS",
                "ANDROID_ADB_SERVER_PORT", "ADB_SERVER_PORT")), "unexpected ADB override")
    exe = args.fixture.resolve(strict=True)
    sdk = args.sdk.resolve(strict=True)
    guard_fixture(exe)
    apk = tmp/"candidate.apk"
    shutil.copyfile(args.candidate.resolve(strict=True), apk)
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    require(digest == args.sha256.lower(), "wrong APK digest")
    version, code, _ = upgrade.inspect_apk(*upgrade.sdk_tools(sdk), apk)
    print("Candidate", version, code, "SHA-256", digest, flush=True)
    adb_path = sdk/"platform-tools/adb.exe"
    xml = "/sdcard/hostia-cast-" + uuid.uuid4().hex + ".xml"

    def adb(*cmd, timeout=30):
        return call(adb_path, "-s", args.serial, *cmd, timeout=timeout).decode("utf8", "replace").strip()

    def shell(*cmd):
        return adb("shell", *cmd)

    def same_avd():
        return guard_avd(args.avd, port) == pids and adb("emu", "avd", "name").splitlines()[0] == args.avd

    def expect(label):
        for _ in range(9):
            if "dumped to" in shell("uiautomator", "dump", xml):
                try:
                    nodes = [n for n in ET.fromstring(shell("cat", xml)).iter("node") if n.get("package") == PKG]
                    for node in nodes:
                        if label in (node.get("text"), node.get("content-desc")):
                            return node, [n.get("text", "") for n in nodes]
                except ET.ParseError:
                    pass
            time.sleep(.35)
        raise RuntimeError("expected TV screen or button missing")

    def tap(label):
        node, _ = expect(label)
        x, y, r, b = map(int, re.findall(r"\d+", node.get("bounds")))
        shell("input", "tap", str((x+r)//2), str((y+b)//2))
        time.sleep(.4)

    def rendered(scene):
        # The signed activity uses FLAG_SECURE. Count real UI redraws instead of
        # trying to take screenshots. Remote grants below independently verify
        # the new stream reached the TV. This does not check picture or sound.
        def frames():
            report = shell("dumpsys", "gfxinfo", PKG)
            value = re.search(r"Total frames rendered:\s*(\d+)", report)
            require(value is not None, "missing graphics statistics")
            return int(value[1])
        first = frames()
        for _ in range(16):
            require(not sender.failure, "frame delivery failed")
            time.sleep(.35)
            drawn = frames() - first
            if drawn >= 12:
                print(f"Scene {scene+1} advanced by {drawn} UI frames", flush=True)
                return
        raise RuntimeError("Cast receiver stopped drawing")

    def press(key, command):
        shell("input", "keyevent", str(key))
        sender.wait_for(command)

    step("Checking a blank headless read-only emulator")
    pids = guard_avd(args.avd, port)
    require(same_avd() and shell("getprop", "ro.kernel.qemu") == "1"
            and shell("getprop", "sys.boot_completed") == "1", "wrong or unready emulator")
    require(not adb("reverse", "--list"), "existing reverse mapping")
    require("package:"+PKG not in shell("pm", "list", "packages", PKG), "TV already installed")
    media = tmp/"media"
    media.mkdir()
    call("ffmpeg", "-v", "error", "-n", "-nostdin", "-f", "lavfi", "-i", "color=s=160x90:r=1:d=1",
         "-c:v", "libx264", "-preset", "ultrafast", "Alpine.mp4", cwd=media)
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith("HOSTIA_")}
    env.update(HOSTIA_TEST_TV="1", HOSTIA_TEST_TV_STORE=str(tmp/"store"), HOSTIA_MEDIA_DIR=str(media),
               HOSTIA_MEDIA_GUEST="reader", LOCALAPPDATA=str(tmp), XDG_DATA_HOME=str(tmp))
    guard_fixture(exe)
    hub = sp.Popen([exe, "--ignored", "--exact", "network::browser_fixture", "--nocapture"],
                   cwd=tmp, env=env, creationflags=FLAGS, stdin=sp.DEVNULL, stdout=sp.PIPE, stderr=sp.STDOUT)
    routed = installed = False
    try:
        ready = threading.Event()

        def monitor():
            for line in hub.stdout:
                if b"Browser test ready" in line:
                    ready.set()

        threading.Thread(target=monitor, daemon=True).start()
        require(ready.wait(25), "fixture startup timeout")
        guard_listeners(hub)
        owner = upgrade.login("owner")
        info = api("library", token=owner)["network"]
        require(info["url"].rstrip("/") == "https://127.0.0.1:47832", "wrong test listener")
        require(same_avd(), "AVD changed")
        adb("reverse", "--no-rebind", "tcp:47832", "tcp:47832")
        routed = True
        step("Installing the candidate and approving a synthetic viewer")
        require("Success" in adb("install", "--no-incremental", str(apk), timeout=100), "install failed")
        installed = True
        shell("am", "start", "-W", "-n", PKG+"/.Cinema")
        tap("Enter hub IP or temporary link")
        shell("input", "text", "127.0.0.1:47832")
        if "mInputShown=true" in shell("dumpsys", "input_method"):
            shell("input", "keyevent", "4")
        tap("Connect")
        _, labels = expect("Fingerprints match")
        fp = info["fingerprint"]
        require(len(fp) == 95 and all(fp[i:i+23] in "".join(labels) for i in range(0, 96, 24)),
                "fingerprint mismatch")
        tap("Fingerprints match")
        tap("Request access")
        _, labels = expect("Approve on the owner dashboard")
        digits, = [s for s in labels if re.fullmatch(r"\d{3} \d{3}", s)]
        request, = api("tv/requests", token=owner)["rows"]
        require(request["digits"] == digits.replace(" ", ""), "pairing mismatch")
        api("tv/requests", dict(**request, action="approve", user="reader", hour=False), owner)
        expect("Alpine")
        guard_listeners(hub)
        require(same_avd(), "AVD changed")
        step("Opening Cast on the paired TV")
        tap("More")
        tap("Cast")
        expect("Ready · reader · no Cast code needed")
        receiver, = api("cast/receivers", token=owner)["devices"]
        require(" · reader · " in receiver["name"], "wrong test receiver")
        bridge = Bridge(receiver["id"], owner)
        try:
            sender = Sender(bridge)
            sender.worker.start()
            try:
                step("Checking receiver redraws with silent PCM and playback controls")
                rendered(0)
                time.sleep(.5)
                press(23, "play")
                press(21, "previous10")
                press(22, "next10")
                step("Changing scene, revoking playback grant and connecting page pointer")
                sender.scene = 1
                rendered(1)
                sender.wait_for("move:640:360")
                press(22, "move:648:360")
                press(23, "click:648:360")
                press(90, "down")
                press(89, "up")
            finally:
                sender.finish()
            step("Checking that Back ends the Cast session")
            shell("input", "keyevent", "4")
            expect("Alpine")
            bridge.commands(ended=True)
        finally:
            bridge.close()
        print("PASS synthetic Cast redraws, playback commands, pointer, click, scroll and Back", flush=True)
    finally:
        try:
            if routed and same_avd():
                try:
                    if installed:
                        shell("am", "force-stop", PKG)
                    shell("rm", "-f", xml)
                finally:
                    adb("reverse", "--remove", "tcp:47832")
        finally:
            if hub.poll() is None:
                hub.terminate()
            hub.wait(timeout=10)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--serial")
    parser.add_argument("--avd")
    parser.add_argument("--fixture", type=Path)
    parser.add_argument("--candidate", type=Path)
    parser.add_argument("--sha256")
    parser.add_argument("--sdk", type=Path, default=Path(os.getenv("ANDROID_HOME") or
                        os.getenv("ANDROID_SDK_ROOT") or Path(os.getenv("LOCALAPPDATA", ""))/"Android/Sdk"))
    options = parser.parse_args()
    if options.self_test:
        self_test()
    else:
        if not all((options.serial, options.avd, options.fixture, options.candidate, options.sha256)):
            parser.error("supply --serial, --avd, --fixture, --candidate and --sha256")
        try:
            with tempfile.TemporaryDirectory(prefix="hostia-tv-cast-") as root:
                run(options, Path(root))
        except Exception as exc:
            why = str(exc) if type(exc) is RuntimeError else type(exc).__name__
            print("FAIL during", upgrade.STAGE, "-", why, file=sys.stderr)
            sys.exit(1)
