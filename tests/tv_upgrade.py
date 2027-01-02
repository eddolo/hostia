"""Rehearse an in-place Hostia TV update on a disposable Windows emulator.

Start a blank AVD separately with -avd NAME -port N -no-window -read-only
-no-snapshot -no-audio. Use trusted release APKs and the Rust test executable
from an isolated checkout built for 127.0.0.1:49231 (cargo test --no-run).
Both that port and 127.0.0.1:47832 must be free. Requires the Android SDK
(platform-tools, build-tools), Java and FFmpeg. No physical device is accepted.

The script uses the synthetic reader account and generated media only. It
leaves the updated app on the read-only AVD for inspection. Close that AVD
to discard its session. No emulator is started, shut down or wiped here.

Use --public-update on an English Android 9 AVD with Internet access to test
the real Pages download, cancellation, package installer and preference
retention. Only use it with the current public APK as --candidate.

Optional --soak requires the extended isolated binary from tests/tv_fixture.py
and space for a synthetic 90-minute MP4. Allow approximately 100 minutes. It
plays in real time, checks the rendered clock via timed subtitles and reads
the same Viewer's saved position from a separate local session.
Use --finish instead to seed a resume point before upgrade and exercise
the final three minutes, including history removal and natural completion.
Use --short to play a complete three-minute film with no seeded progress.
Only --soak qualifies as a 90-minute soak.
"""
import argparse
import hashlib
import http.client
import json
import os
import re
import shutil
import socket
import subprocess as sp
import sys
import tempfile
import threading
import time
import uuid
from pathlib import Path
from xml.etree import ElementTree as ET

PKG = "local.hostia.tv"
FLAGS = getattr(sp, "CREATE_NO_WINDOW", 0)
STAGE = "preflight"
SOAK_SECONDS = 90 * 60
SHORT_SECONDS = 3 * 60
RESUME_AT = SOAK_SECONDS - SHORT_SECONDS


def require(condition, reason):
    if not condition:
        raise RuntimeError(reason)


def step(label):
    global STAGE
    STAGE = label
    print(label, flush=True)


def call(*args, timeout=30, cwd=None):
    result = sp.run(args, cwd=cwd, stdin=sp.DEVNULL, capture_output=True,
                    creationflags=FLAGS, timeout=timeout)
    require(result.returncode == 0, "subprocess failed")
    return result.stdout


def sdk_tools(sdk):
    versions = sorted((p for p in (sdk/"build-tools").iterdir()
                       if re.fullmatch(r"\d+\.\d+\.\d+", p.name)),
                      key=lambda p: tuple(map(int, p.name.split("."))), reverse=True)
    for tools in versions:
        aapt = tools/"aapt.exe"
        if not aapt.is_file():
            aapt = tools/"aapt2.exe"
        signer = tools/"lib/apksigner.jar"
        if aapt.is_file() and signer.is_file():
            return aapt, signer
    raise RuntimeError("Android SDK build-tools with aapt and apksigner required")


def inspect_apk(aapt, signer, apk):
    raw = call(aapt, "dump", "badging", apk).decode("utf-8", "replace")
    row = next((line for line in raw.splitlines() if line.startswith("package: ")), "")
    attrs = dict(re.findall(r"(\w+)='([^']*)'", row))
    require(attrs.get("name") == PKG, "unexpected APK package")
    name = attrs.get("versionName", "")
    require(re.fullmatch(r"\d+\.\d+\.\d+(?:[-+][a-zA-Z0-9.-]+)?", name)
            and attrs.get("versionCode", "").isdigit(), "missing or invalid APK version")
    code = int(attrs["versionCode"])
    require(code > 0, "invalid APK version code")
    report = call("java", "-jar", signer, "verify", "--print-certs", apk, timeout=90)
    keys = re.findall(rb"certificate SHA-256 digest: ([0-9a-fA-F]{64})", report)
    require(len(keys) == 1, "expected one verified APK signing certificate")
    return name, code, keys[0].lower()


def api(path, data=None, token=""):
    con = http.client.HTTPConnection("127.0.0.1", 49231, timeout=10)
    try:
        con.request("GET" if data is None else "POST", "/api/" + path,
                    None if data is None else json.dumps(data),
                    {"Origin": "http://127.0.0.1:49231", "Content-Type": "application/json",
                     "Authorization": "Bearer " + token})
        response = con.getresponse()
        require(response.status in (200, 204), "fixture API status " + str(response.status))
        return json.loads(response.read() or b"null")
    finally:
        con.close()


def login(user):
    require(user in ("owner", "reader"), "unexpected fixture account")
    return api("login", dict(user=user, password="dummy-test-pass"))["token"]


def guard_fixture(exe):
    require(re.fullmatch(r"hostia_hub-[0-9a-f]{16}\.exe", exe.name),
            "pass the Rust unit test executable from cargo test --no-run")
    raw = exe.read_bytes()
    require(all(mark in raw for mark in (b"Browser test ready",b"127.0.0.1:49231",
                b"HOSTIA_TEST_TV_STORE", b"network::browser_fixture", b"dummy-test-pass")), "wrong fixture build")

    for port in (49231, 47832):
        with socket.socket() as sock:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
            sock.bind(("127.0.0.1", port))


def guard_listeners(hub):
    rows = call(Path(os.environ["SystemRoot"])/"System32/netstat.exe", "-ano", "-p", "tcp").splitlines()
    actual = {r.split()[1] for r in rows if len(r.split()) >= 5 and r.split()[-1] == str(hub.pid).encode()
              and r.split()[2] in (b"0.0.0.0:0", b"[::]:0")}
    require(hub.poll() is None and actual == {b"127.0.0.1:49231",b"127.0.0.1:47832"},
            "fixture must own both loopback listeners")


def guard_avd(name, port):
    # A second emulator with the same AVD name must not satisfy this check.
    # Names and ports are validated and passed as data rather than script text.
    require(re.fullmatch(r"[A-Za-z0-9_.-]+", name), "invalid AVD name")
    ps = Path(os.environ["SystemRoot"])/"System32/WindowsPowerShell/v1.0/powershell.exe"
    probe = r"""
    $ErrorActionPreference = 'Stop'
    $name = [regex]::Escape('__AVD__')
    $port = '__PORT__'
    $procs = Get-CimInstance Win32_Process -Filter "Name='emulator.exe' OR Name LIKE 'qemu-system-%'"
    $matchesAvd = @($procs | Where-Object {
        $cmd = $_.CommandLine -replace '"',''
        $cmd -match ('(?:^|\s)(?:-avd\s+|@)' + $name + '(?:\s|$)') -and
        $cmd -match ('(?:^|\s)(?:-port\s+'+$port+'|-ports\s+'+$port+',\d+)(?:\s|$)') -and
        $cmd -match '(?:^|\s)-no-window(?:\s|$)' -and
        $cmd -match '(?:^|\s)-read-only(?:\s|$)'
    })
    if (-not $matchesAvd.Count) { exit 1 }
    $matchesAvd.ProcessId | Sort-Object
    """.replace("__PORT__", str(port)).replace("__AVD__", name)
    try:
        pids = call(ps, "-NoProfile", "-NonInteractive", "-Command", probe).split()
    except RuntimeError:
        raise RuntimeError("expected a headless read-only AVD with matching name and explicit port") from None
    require(pids and all(pid.isdigit() for pid in pids), "AVD process not found")
    return tuple(pids)


def soak_media(media, duration=SOAK_SECONDS):
    # Encode one short silent segment, then remux it into a single continuous
    # timeline. Only the long film needs to exceed the TV's entire cache.
    segment = media.parent / "seed.mp4"
    call("ffmpeg", "-v", "error", "-n", "-nostdin", "-f", "lavfi", "-i",
         "testsrc2=size=320x180:rate=15:duration=15", "-an", "-c:v", "libx264",
         "-preset", "veryfast", "-crf", "30", "-bf", "0", "-g", "30",
         "-pix_fmt", "yuv420p", "-video_track_timescale", "90000", segment, cwd=media)
    copies = duration // 15
    require(shutil.disk_usage(media).free > segment.stat().st_size * copies + 128*1024*1024,
            "insufficient temporary storage for long playback")
    call("ffmpeg", "-v", "error", "-n", "-nostdin", "-stream_loop", str(copies-1),
         "-i", segment, "-map", "0:v:0", "-c:v", "copy", "-t", str(duration),
         "-movflags", "+faststart", "Alpine.mp4", cwd=media, timeout=120)
    if duration==SOAK_SECONDS:
        require((media/"Alpine.mp4").stat().st_size > 16*1024*1024, "soak title fits in cache")

    def stamp(s):
        return f"{s//3600:02}:{s//60%60:02}:{s%60:02}"

    # Screen.updateSubtitles reads the decoder position. Distinct clock cues
    # remain observable via UI Automator with the transport overlay hidden.
    with (media/"Alpine.srt").open("x", encoding="utf-8") as out:
        for s in range(0, duration, 10):
            out.write(f"{s//10+1}\n{stamp(s)},000 --> {stamp(s+10)},000\nSOAK {stamp(s)}\n\n")


def soak_playback(hub, reader, avd, device, previous, shell, tap, ui, expect, offset=0,
                  duration=SOAK_SECONDS):
    short = duration==SHORT_SECONDS
    # Match Library.resumeAt. On a three-minute film the last nine seconds
    # are excluded from history and the final save can coincide with the end.
    tail = max(1,min(120,duration/20))
    step("Resuming final three minutes after upgrade" if offset else
         f"Starting {duration//60}-minute playback after upgrade, without seeking")
    guard_listeners(hub)
    require(avd(), "AVD changed before long playback")
    shell("input", "keyevent", "4")  # Return from Music.
    tap("Home")
    expect("Alpine")
    film, = [f for f in api("cinema/media", token=reader)["items"] if f["name"] == "Alpine.mp4"]
    key = "disk" + str(film["id"])
    history = api("cinema/progress", token=reader)
    if offset:
        require(len(history)==1 and history[0]["key"]==key and history[0]["seconds"]==offset,
                "missing initial resume point")
        tap("▶   Resume")
    else:
        require(not history, "unexpected initial history")
        tap("▶   Play")
    # Do not send any further keys. UI snapshots are passive and the spectator
    # only reads history. No pause, seek, keepalive or synthetic checkpoints.
    start = time.monotonic()
    count = 0
    last = cue = offset
    renewed = cleared = False
    next_sample = 10 if short else 15
    deadline = duration - offset + 90
    while time.monotonic()-start < deadline:
        elapsed = time.monotonic()-start
        require(hub.poll() is None, "isolated fixture exited during soak")
        if not renewed and elapsed >= 45*60:
            # Only local reader sessions expire after one hour. The trusted
            # TV must survive the hour boundary on its original session.
            guard_listeners(hub)
            reader = login("reader")
            renewed = True
            print("Renewed local spectator only", flush=True)
        rows = api("cinema/progress", token=reader)
        if rows:
            require(len(rows)==1 and rows[0]["key"]==key, "other title in Viewer history")
            row = rows[0]
            require(abs(row["length"]-duration) < .25, "wrong playback duration")
            seconds = row["seconds"]
            require(not cleared and last <= seconds < row["length"]-tail, "checkpoint moved back or reappeared")
            require(-5 <= elapsed + offset - seconds <= 45, f"checkpoint {seconds:.1f}s at wall {elapsed:.1f}s")
            if seconds > last:
                count += 1
                last = seconds
        elif last:
            require(last >= duration-tail-30 and elapsed+offset >= duration-tail-5,
                    f"history cleared too early at {last:.1f}s")
            if not cleared:
                print(f"History cleared after {last:.1f}s, {count} distinct checkpoints", flush=True)
                cleared = True
                next_sample = elapsed
        else:
            require(elapsed < 45, "no Viewer checkpoints during playback")

        if elapsed >= next_sample:
            guard_listeners(hub)
            require(avd(), "AVD changed during long playback")
            texts = [n.get("text", "") for n in ui().iter("node") if n.get("package")==PKG]
            elapsed = time.monotonic()-start
            clocks = [re.fullmatch(r"SOAK (\d{2}):(\d{2}):(\d{2})", t) for t in texts]
            clocks = [sum(v*w for v,w in zip(map(int,m.groups()),(3600,60,1))) for m in clocks if m]
            if not clocks and "▶   Play" in texts:
                require("Alpine" in texts and "＋  Watchlist" in texts, "did not reach title details")
                # The normal Details header includes a Playback settings button.
                require(not any(t != "Playback settings" and t.startswith(("Playback ", "Connection interrupted", "The TV ",
                                               "Secure connection", "Video unavailable", "Video range",
                                               "The hub is busy")) for t in texts), "playback error on return")
                if short:
                    require(count>=6 and last>=duration-tail-30, "insufficient short-film checkpoints")
                    require(any(re.match(rf"{duration//60}:{duration%60:02}\s+·\s+MP4\b", t, re.I) for t in texts),
                            "wrong final short-film duration in Details")
                # Playback can finish during the final UI dump. In short mode
                # the history query below may be our first observation of removal.
                final_cue = duration-(10 if short else 20)
                require((cleared or short) and cue >= final_cue and elapsed + offset >= duration-5,
                        f"premature end at wall {elapsed:.1f}s, last cue {cue}s, last save {last:.1f}s")
                require(not api("cinema/progress", token=reader), "finished title still in history")
                row = device()
                require(row["id"] == previous and row["remembered"], "TV session changed during playback")
                print(f"PASS natural end at {elapsed:.1f}s, final cue {cue}s, last save {last:.1f}s, "
                      f"{count} distinct checkpoints, same TV", flush=True)
                return
            require(len(clocks)==1, f"missing timed TV cue at wall {elapsed:.1f}s")
            shown = clocks[0]
            require(shown < duration and shown%10==0, "invalid subtitle clock marker")
            require(cue <= shown and -5 <= elapsed + offset - shown <= 55, f"TV cue {shown}s at wall {elapsed:.1f}s")
            require(cleared or not last or abs(shown-last) <= 30, "TV cue and saved progress disagree")
            cue = shown
            print(f"TV clock cue {cue}s, wall {elapsed:.1f}s, saved {last:.1f}s, samples {count}", flush=True)
            # Watch the last minute closely, including the last two cue
            # intervals, so a cleared history alone can never pass the test.
            next_sample = elapsed + (1 if cue >= duration-50 else 15 if cleared or offset or short else 300)
        time.sleep(min(15, max(.5, next_sample-(time.monotonic()-start))))
    raise RuntimeError(f"no natural end, final cue {cue}s, last save {last:.1f}s")


def run(args, tmp):
    require(os.name == "nt" and re.fullmatch(r"emulator-[0-9]{4,5}", args.serial),
            "Windows emulator serial required")
    port = int(args.serial.split("-")[1])
    require(5554 <= port <= 5682 and port % 2 == 0, "use an even emulator console port")
    exe = args.fixture.resolve(strict=True)
    sdk = args.sdk.resolve(strict=True)
    adb_bin = sdk/"platform-tools/adb.exe"
    aapt, signer = sdk_tools(sdk)
    xml = "/sdcard/hostia-upgrade-" + uuid.uuid4().hex + ".xml"
    require(not any(os.getenv(key) for key in ("ADB_SERVER_SOCKET","ANDROID_ADB_SERVER_ADDRESS",
            "ANDROID_ADB_SERVER_PORT","ADB_SERVER_PORT")), "unexpected ADB server override")
    def adb(*cmd, timeout=30):
        return call(adb_bin, "-s", args.serial, *cmd, timeout=timeout).decode("utf-8","replace").strip()
    def shell(*cmd):
        return adb("shell", *cmd)
    def avd():
        return (guard_avd(args.avd, port) == pids and
                adb("emu", "avd", "name").splitlines()[0] == args.avd)
    def ui():
        for _ in range(9):
            if "dumped to" in shell("uiautomator","dump",xml):
                try:
                    tree = ET.fromstring(shell("cat",xml))
                    if tree.find(".//node") is not None:
                        return tree
                except ET.ParseError:
                    pass
            time.sleep(.3)
        raise RuntimeError("no UI tree")
    def expect(label):
        for _ in range(6):
            tree = ui()
            for node in tree.iter("node"):
                if node.get("package") == PKG and label in (node.get("text"),node.get("content-desc")):
                    return tree,node
            time.sleep(.35)
        raise RuntimeError("missing TV control " + label)
    def tap(label):
        _,node = expect(label)
        x,y,r,b = map(int,re.findall(r"\d+",node.get("bounds")))
        shell("input","tap",str((x+r)//2),str((y+b)//2))
        time.sleep(.45)
    def install(apk, version, code, replace=False):
        require(avd(), "AVD changed")
        cmd = ["install","--no-incremental"]
        if replace:
            cmd.append("-r")
        require("Success" in adb(*cmd,str(apk),timeout=100), "APK installation failed")
        verify_start(version,code)
    def verify_start(version,code):
        package = shell("dumpsys","package",PKG)
        require(re.search(r"(?m)^\s*versionName="+re.escape(version)+r"\s*$", package)
                and re.search(r"\bversionCode="+str(code)+r"\b", package), "wrong installed version")
        shell("am","force-stop",PKG)
        shell("am","start","-W","-n",PKG+"/.Cinema")
    def wake_retry():
        nonlocal routed
        component, route = PKG+"/.Cinema", "tcp:47832"
        # UI Automator can take longer than the first 1.5s retry. On a cold
        # start with saved credentials the editor only appears after failure.
        def activity(resumed, editor=False):
            until = time.monotonic()+8
            while time.monotonic()<until:
                state = shell("dumpsys","activity",component)
                record = re.search(r"ACTIVITY local\.hostia\.tv/\S+ \w+ pid=\d+",state)
                if (record and "mResumed="+str(resumed).lower() in state and
                        (not editor or "android.widget.EditText{" in state)):
                    return record.group()
                time.sleep(.08)
            raise RuntimeError("missing offline Connect editor" if editor else "unexpected TV lifecycle state")

        for edit in (True,False):
            step("Checking address edits cancel retries" if edit else "Backgrounding during remembered retry")
            require(avd() and routed and any(row.split()[-2:]==[route,route]
                    for row in adb("reverse","--list").splitlines()), "missing test reverse mapping")
            adb("reverse","--remove",route)
            routed = False
            try:
                shell("am","force-stop",PKG)
                shell("am","start","-n",component)
                instance = activity(True,editor=True)
                if edit:
                    shell("input","keyevent","67")  # Edit the last digit, never submit.
                else:
                    shell("input","keyevent","3")
                    require(activity(False)==instance, "Home did not pause the original activity")
                    time.sleep(3.2)  # Covers even a 3s retry on a slow AVD.
                    require(activity(False)==instance, "activity lost during paused retry")
            finally:
                require(avd(), "AVD changed during offline retry")
                guard_listeners(hub)
                adb("reverse","--no-rebind",route,route)
                routed = True
            if edit:
                time.sleep(1.7)
                tree,_ = expect("https://127.0.0.1:4783")
                require(not any(n.get("text","").startswith("Reconnecting automatically")
                                for n in tree.iter("node")), "retry notice survived address edit")
                continue
            shell("am","start","-W","--activity-reorder-to-front","--activity-single-top","-n",component)
            expect("Home")
            expect("Alpine")
            require(activity(True)==instance, "a cold launch masked the wake retry")
            row = device()
            require(row["id"]==previous and row["remembered"] and not api("tv/requests",token=owner)["rows"],
                    "wake changed pairing or session")
            print("PASS edit cancelled retry, same activity and viewer reconnected automatically",flush=True)
    def public_upgrade():
        require(avd() and shell("getprop","ro.build.version.sdk")=="28", "use a disposable Android 9 AVD")
        require("allow" not in shell("appops","get",PKG,"REQUEST_INSTALL_PACKAGES"), "installer already allowed")
        tap("More")
        tree,_ = expect("Back to Home")
        choices = ("Motion previews · Off", "Motion previews · On")
        original, = [n.get("text") for n in tree.iter("node") if n.get("text") in choices]
        changed = choices[1] if original==choices[0] else choices[0]
        tap(original)
        tree,_ = expect(changed)
        if any(n.get("text")=="Updates" for n in tree.iter("node")):
            tap("Updates")
        tap("Update")
        expect("Allow Hostia TV to update")
        tap("CANCEL")
        expect("Update")
        require("versionName="+before in shell("dumpsys","package",PKG), "version changed after cancel")
        step("Checking installer cancellation and retry with the actual public download")
        def installer_button(label):
            nodes = [n for n in ui().iter("node") if n.get("package") in
                     ("com.android.packageinstaller","com.google.android.packageinstaller")]
            require(nodes and any("Hostia TV" in n.get("text","") for n in nodes),
                    "unexpected Android installer target")
            buttons = [n for n in nodes if n.get("text","").lower()==label and n.get("enabled")=="true"]
            require(len(buttons)==1, "installer missing "+label)
            x,y,r,b = map(int,re.findall(r"\d+",buttons[0].get("bounds")))
            shell("input","tap",str((x+r)//2),str((y+b)//2))
        # This is a blank read-only test emulator. Restore the package-specific
        # permission even if a later installer assertion fails.
        require(avd(), "AVD changed before installer")
        try:
            shell("appops","set",PKG,"REQUEST_INSTALL_PACKAGES","allow")
            tap("Update")
            installer_button("cancel")
            expect("Update")
            require("versionName="+before in shell("dumpsys","package",PKG), "installer cancel failed")
            tap("Update")
            installer_button("install")
            for _ in range(45):
                if "versionName="+after in shell("dumpsys","package",PKG):break
                time.sleep(1)
            else:raise RuntimeError("installer did not install the public update")
        finally:
            if avd():
                shell("appops","set",PKG,"REQUEST_INSTALL_PACKAGES","default")
        require("allow" not in shell("appops","get",PKG,"REQUEST_INSTALL_PACKAGES"),"test permission remained active")
        location = shell("pm","path",PKG)
        require(re.fullmatch(r"package:/data/app/[A-Za-z0-9_+.=~/-]+/base\.apk",location), "unexpected package path")
        copy = tmp/"installed.apk"
        adb("pull",location.split(":",1)[1],str(copy))
        require(hashlib.sha256(copy.read_bytes()).digest()==hashlib.sha256(current.read_bytes()).digest(),
                "installed package differs from the signed release")
        verify_start(after,new_code)
        expect("Music")
        tap("More")
        expect(changed)
        tap("Back to Home")
        print("PASS public update, both cancellations, installed APK hash and changed motion preference",flush=True)
    def device():
        rows = api("devices",token=owner)
        require(len(rows)==1 and rows[0]["user"]=="reader" and rows[0]["sessions"]==1
                and rows[0]["paired"] and rows[0]["trusted"], "expected exactly one trusted TV viewer")
        return rows[0]

    step("Checking isolated fixture and both APKs")
    guard_fixture(exe)
    if args.soak or args.finish:
        require(b"HOSTIA_TEST_TV_SOAK" in exe.read_bytes(), "rebuild with tests/tv_fixture.py for --soak")
    old, current = tmp/"published.apk", tmp/"candidate.apk"
    shutil.copyfile(args.published.resolve(strict=True), old)
    shutil.copyfile(args.candidate.resolve(strict=True), current)
    before, old_code, old_cert = inspect_apk(aapt, signer, old)
    after, new_code, new_cert = inspect_apk(aapt, signer, current)
    require(old_cert == new_cert, "APK signing certificates differ")
    require(new_code > old_code, "candidate versionCode must exceed published versionCode")
    def version(value):
        return tuple(map(int, re.split("[-+]", value)[0].split(".")))
    require(version(after) > version(before), "candidate versionName must exceed published versionName")
    print("Published",before,old_code,"SHA-256",hashlib.sha256(old.read_bytes()).hexdigest(),flush=True)
    print("Candidate",after,new_code,"SHA-256",hashlib.sha256(current.read_bytes()).hexdigest(),flush=True)
    step("Checking blank, headless, read-only emulator")
    pids = guard_avd(args.avd, port)
    require(avd() and shell("getprop","ro.kernel.qemu")=="1"
            and shell("getprop","sys.boot_completed")=="1", "wrong or unready emulator")
    require("package:"+PKG not in shell("pm","list","packages",PKG), "TV app already installed")
    require(not adb("reverse","--list"), "existing reverse mapping")
    media = tmp/"media"
    (media/"Music"/"Records").mkdir(parents=True)
    duration = SHORT_SECONDS if args.short else SOAK_SECONDS
    if args.soak or args.finish or args.short:
        soak_media(media, duration)
    else:
        call("ffmpeg","-v","error","-n","-nostdin","-f","lavfi","-i","testsrc2=size=320x180:rate=15:duration=10",
             "-c:v","libx264","-preset","ultrafast","Alpine.mp4",cwd=media)
    call("ffmpeg","-v","error","-n","-nostdin","-f","lavfi","-i","anullsrc=r=44100:cl=stereo",
         "-t","20","-metadata","artist=North","-metadata","album=Journey","-c:a","libmp3lame",
         "Music/Records/First.mp3",cwd=media)
    if args.stress:
        call("ffmpeg","-v","error","-n","-nostdin","-f","lavfi","-i","color=s=96x54:r=1:d=1",
             "-c:v","libx264","-preset","ultrafast","tile.mp4",cwd=tmp)
        sample = (tmp/"tile.mp4").read_bytes()
        for folder in range(128):
            group = media / ("Shelf %03d" % folder)
            group.mkdir()
            for n in range(16):
                (group/("View %04d.mp4" % (folder*16+n))).write_bytes(sample)
    env = {k:v for k,v in os.environ.items() if not k.upper().startswith("HOSTIA_")}
    env.update(HOSTIA_TEST_TV="1",HOSTIA_TEST_TV_STORE=str(tmp/"store"),HOSTIA_MEDIA_DIR=str(media),
               HOSTIA_MEDIA_GUEST="reader",LOCALAPPDATA=str(tmp),XDG_DATA_HOME=str(tmp))
    if args.soak or args.finish:
        env["HOSTIA_TEST_TV_SOAK"] = "1"
    guard_fixture(exe)
    hub = sp.Popen([exe,"--ignored","--exact","network::browser_fixture","--nocapture"],cwd=tmp,env=env,
                   creationflags=FLAGS,stdin=sp.DEVNULL,stdout=sp.PIPE,stderr=sp.STDOUT)
    routed = False
    try:
        ready = threading.Event()
        def monitor():
            for line in hub.stdout:
                if b"Browser test ready" in line:
                    ready.set()
        threading.Thread(target=monitor,daemon=True).start()
        require(ready.wait(25), "fixture startup timeout")
        guard_listeners(hub)
        owner = login("owner")
        info = api("library",token=owner)["network"]
        require(info["url"].rstrip("/")=="https://127.0.0.1:47832", "wrong TV listener")
        require(avd(), "AVD changed")
        adb("reverse","--no-rebind","tcp:47832","tcp:47832")
        routed = True
        step("Installing " + before + " and approving one synthetic viewer")
        install(old,before,old_code)
        tap("Enter hub IP or temporary link")
        shell("input","text","127.0.0.1:47832")
        if "mInputShown=true" in shell("dumpsys","input_method"):
            shell("input","keyevent","4")
        tap("Connect")
        tree,_ = expect("Fingerprints match")
        text = "".join(n.get("text","") for n in tree.iter("node") if n.get("package")==PKG)
        fp = info["fingerprint"]
        require(len(fp)==95 and all(fp[i:i+23] in text for i in range(0,96,24)), "fingerprint mismatch")
        tap("Fingerprints match")
        _,check = expect("Stay signed in on this TV · turn off on shared screens")
        require(check.get("checked")=="true","home session saving disabled")
        tap("Request access")
        tree,_ = expect("Approve on the owner dashboard")
        digits, = [n.get("text") for n in tree.iter("node") if n.get("package")==PKG and re.fullmatch(r"\d{3} \d{3}",n.get("text",""))]
        request, = api("tv/requests",token=owner)["rows"]
        require(request["digits"]==digits.replace(" ",""),"pairing mismatch")
        api("tv/requests",dict(**request,action="approve",user="reader",hour=False),owner)
        expect("Music")
        expect("Alpine")
        previous = device()["id"]
        api("trust-viewer",dict(id=previous,remember=True),owner)
        require(device()["remembered"], "viewer was not remembered")
        if args.finish:
            viewer = login("reader")
            film, = [f for f in api("cinema/media", token=viewer)["items"] if f["name"] == "Alpine.mp4"]
            playback = api("cinema", dict(source="disk", id=film["id"]), viewer)
            try:
                api("cinema/progress", dict(key=playback, seconds=RESUME_AT, length=SOAK_SECONDS), viewer)
            finally:
                api("cinema/stop/"+playback, {}, viewer)
        step("Installing " + after + " in place and cold-starting the TV app")
        guard_listeners(hub)
        if args.public_update:public_upgrade()
        else:install(current,after,new_code,replace=True)
        expect("Music")
        expect("Alpine")
        step("Checking fresh private playlist access without signing in again")
        reader = login("reader")
        song, = [f for f in api("cinema/media",token=reader)["items"] if f["name"].endswith(".mp3")]
        api("cinema/playlists",dict(action="create",name="After upgrade",tracks=[song["id"]]),reader)
        tap("Music")
        expect("First")
        tap("Refresh")
        expect("First")
        tap("Playlists")
        expect("After upgrade")
        row = device()
        require(row["id"]==previous and row["remembered"] and not api("tv/requests",token=owner)["rows"],
                "pairing or session changed")
        if args.wake:
            wake_retry()
        if args.soak or args.finish or args.short:
            soak_playback(hub, reader, avd, device, previous, shell, tap, ui, expect,
                          RESUME_AT if args.finish else 0, duration)
        if args.stress:
            step("Checking 2,049 videos and folder navigation on the upgraded app")
            def press(key, count=1):
                shell("input","keyevent",*([str(key)]*count))
                time.sleep(.4)
            press(4)
            tap("Home")
            expect("Alpine")
            tap("More")
            _,tab=expect("More")
            require(tab.get("focused")=="true","More lost focus")
            press(21)
            press(23)
            expect("Find videos")
            _,tab=expect("Search")
            require(tab.get("focused")=="true","Search lost focus")
            press(22)
            press(23)
            _,tab=expect("More")
            require(tab.get("focused")=="true","Search to More lost focus")
            # Geometry alone used to skip the left-hand Cast button.
            for label in ("All videos", "Cast", "Autoplay next video", "Motion previews"):
                press(20)
                focused, = [n.get("text","") for n in ui().iter("node") if n.get("focused")=="true"]
                require(focused.startswith(label), "Down skipped "+label)
                if " · " in focused:
                    for expected in (label+" · "+("Off" if focused.endswith("On") else "On"), focused):
                        press(23)
                        _, switch = expect(expected)
                        require(switch.get("focused")=="true", label+" lost focus after OK")
            press(19,4)
            _,tab=expect("More")
            require(tab.get("focused")=="true","Up did not return to More")
            tap("Connection check")
            tree,_ = expect("Check again")
            require(any(n.get("text","").startswith("2049 videos") for n in tree.iter("node")), "missing videos")
            tap("Done")
            tap("Back to Home")
            tap("Folders")
            expect("Shelf 000")
            press(20,12)
            tree=ui()
            require(any(n.get("text","").startswith("Shelf ") for n in tree.iter("node"))
                    and not any(n.get("text")=="Shelf 000" for n in tree.iter("node")),"folder grid did not advance")
            press(23)
            expect("Movies")
            require(any(n.get("text","").startswith("View ") for n in ui().iter("node")),"folder did not open")
            press(4)
            require(not any(n.get("text")=="Shelf 000" for n in ui().iter("node")), "folder position lost")
            tap("Home")
            step("Checking a second, unshared viewer and returning to the first")
            api("accounts",dict(user="other",password=uuid.uuid4().hex,enabled=True,role="viewer"),owner)
            tap("More")
            tap("Switch profile")
            tap("Add profile")
            tap("Connect")
            tap("Fingerprints match")
            tap("Request access")
            tree,_=expect("Approve on the owner dashboard")
            request,=api("tv/requests",token=owner)["rows"]
            require(any(n.get("text","").replace(" ","")==request["digits"] for n in tree.iter("node")), "second TV code")
            api("tv/requests",dict(**request,action="approve",user="other",hour=False),owner)
            tree,_=expect("No videos yet. Ask the owner to share videos with this account.")
            require(not any(n.get("text","").startswith(("Alpine","View ")) for n in tree.iter("node")), "another viewer visible")
            tap("More")
            tap("Switch profile")
            tree,_=expect("Add profile")
            saved,=[n.get("text") for n in tree.iter("node") if n.get("text","").startswith("reader ")]
            tap(saved)
            expect("Alpine")
            rows=api("devices",token=owner)
            require(any(r["id"]==previous and r["sessions"]==1 and r["remembered"] for r in rows), "original viewer session lost")
            print("PASS large folder grid, two profiles and return to original library",flush=True)
        print("PASS",before,"to",after,"with the same remembered viewer, one TV session and a fresh playlist",flush=True)
    finally:
        try:
            if routed and avd():
                try:
                    shell("rm","-f",xml)
                finally:
                    adb("reverse","--remove","tcp:47832")
        finally:
            if hub.poll() is None:
                hub.terminate()
            hub.wait(timeout=10)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--public-update", action="store_true", help="Exercise More → Updates with the live Pages APK on API 28")
    mode.add_argument("--wake", action="store_true", help="Check address edits and automatic reconnect after a backgrounded retry")
    mode.add_argument("--stress", action="store_true", help="Also test two viewers and 2,049 videos across 128 subfolders")
    mode.add_argument("--finish", action="store_true", help="Resume and verify the final three minutes of a synthetic film")
    mode.add_argument("--short", action="store_true", help="Play a complete three-minute synthetic film after upgrading")
    mode.add_argument("--soak", action="store_true", help="Play a real-time 90-minute synthetic film after upgrading")
    parser.add_argument("--serial", required=True, help="emulator-N, matching its explicit -port N")
    parser.add_argument("--avd", required=True, help="exact disposable AVD name")
    parser.add_argument("--fixture", type=Path, required=True, help="isolated hostia_hub-<hash>.exe test binary")
    parser.add_argument("--published", type=Path, required=True, help="published signed TV APK")
    parser.add_argument("--candidate", type=Path, required=True, help="newer signed TV APK to install in place")
    parser.add_argument("--sdk", type=Path, default=Path(os.getenv("ANDROID_HOME") or
                        os.getenv("ANDROID_SDK_ROOT") or Path(os.getenv("LOCALAPPDATA",""))/"Android/Sdk"),
                        help="Android SDK folder (defaults to environment or standard Windows location)")
    options = parser.parse_args()
    try:
        with tempfile.TemporaryDirectory(prefix="hostia-tv-upgrade-") as root:
            run(options,Path(root))
    except Exception as exc:
        # Avoid printing captured adb screen contents, login values, tokens or hub output.
        why = str(exc) if type(exc) is RuntimeError else type(exc).__name__
        print("FAIL during", STAGE, "-", why, file=sys.stderr)
        sys.exit(1)
