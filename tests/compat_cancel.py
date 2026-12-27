"""Exercise real FFmpeg cancellation against a disposable, alternate-port build.

In a temporary copy of the source, change 47831 to 49233 in src/main.rs, then
build that copy with cargo build --locked --offline. Use the resulting binary:
    python tests/compat_cancel.py --exe /path/to/test/target/debug/hostia-hub
On Windows pass the .exe and optionally --ffmpeg-bin C:/path/to/ffmpeg/bin.
Requires FFmpeg with fd input and libx264, ffprobe, and Python's psutil package.
No running hub is used. Only synthetic, silent test patterns enter the library.
"""
import argparse
from contextlib import contextmanager
import hashlib
import http.client
import json
import mmap
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import subprocess
import tempfile
import time

import psutil

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--exe", type=Path, required=True)
parser.add_argument("--port", type=int, default=49233)
parser.add_argument("--ffmpeg-bin", type=Path)
args = parser.parse_args()
if not __debug__ or not 49152 <= args.port <= 65535 or args.port == 49231:
    parser.error("Use Python assertions and a dedicated test port such as 49233.")
address = f"127.0.0.1:{args.port}"
origin = "http://" + address
exe = args.exe.resolve(strict=True)
with exe.open("rb") as f, mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ) as binary:
    if binary.find(address.encode()) == -1:
        parser.error("Build a disposable binary with the specified test port first.")
flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
password = secrets.token_hex(18)
prepare = "cinema/compatible"
cancel = prepare + "/cancel"


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").digest()


def api(path, token="", body=None, status=200):
    assert hub.poll() is None, "The disposable hub exited."
    conn = http.client.HTTPConnection("127.0.0.1", args.port, timeout=12)
    try:
        headers = {"Origin": origin, "Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        data = None if body is None else json.dumps(body)
        conn.request("GET" if body is None else "POST", "/api/" + path, data, headers)
        reply = conn.getresponse()
        payload = reply.read()
        assert reply.status == status, (path, reply.status, status)
        if status == 200:
            return json.loads(payload)
    finally:
        conn.close()


def wait_for(check, label, timeout=15):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        result = check()
        if result:
            return result
        time.sleep(0.05)
    raise AssertionError(label)


def encoders():
    return [p for p in psutil.Process(hub.pid).children(recursive=True)
            if p.name().lower() in ("ffmpeg", "ffmpeg.exe")]


@contextmanager
def disposable():
    global hub
    with socket.socket() as probe:
        if os.name == "nt":
            probe.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        else:
            probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        probe.bind(("127.0.0.1", args.port))
        probe.listen(1)
    with subprocess.Popen([exe], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                          cwd=root, env=env, creationflags=flags) as hub:
        watched = []
        try:
            assert f"Hostia running at {origin} ".encode() in hub.stdout.readline()
            state = api("status")
            assert state["pid"] == hub.pid and not state["sharing"]
            yield watched
        finally:
            if hub.poll() is None:
                watched.extend(encoders())
                hub.kill()
                hub.wait(timeout=10)
            # Only reap descendants of this test process. psutil checks PID reuse.
            for child in watched:
                try:
                    if child.is_running():
                        child.kill()
                        child.wait(timeout=8)
                except psutil.NoSuchProcess:
                    pass


def login(user):
    return api("login", body={"user": user, "password": password})["token"]


def library(owner):
    def scanned():
        info = api("cinema/media", owner)
        if not info["scanning"] and len(info["items"]) == 2:
            return {item["name"]: dict(source="disk", id=item["id"]) for item in info["items"]}
    return wait_for(scanned, "Library not indexed")


def running(viewer, watched):
    pending = api(prepare, viewer, dict(movie, start=True))
    assert not pending["waiting"] and not pending["key"]
    handle = pending["cancelToken"]
    assert re.fullmatch("[0-9a-f]{64}", handle)
    wait_for(lambda: partial.is_file() and partial.stat().st_size > 0, "No FFmpeg output")
    processes = encoders()
    watched.extend(processes)
    assert processes, "Expected an active encoder"
    return dict(movie, cancelToken=handle), processes


def stop(viewer, request, processes):
    started = time.monotonic()
    api(cancel, viewer, request, 204)
    elapsed = time.monotonic() - started
    assert not partial.exists() and not converted.exists()
    wait_for(lambda: all(not p.is_running() for p in processes),
             "Decoder still running after cancellation", 1)
    assert digest(source) == original
    print(f"Cancelled in {elapsed:.2f}s, {len(processes)} encoder process(es) exited, partial removed, original intact.")


def complete(viewer, title):
    result = api(prepare, viewer, dict(title, start=True))
    deadline = time.monotonic() + 120
    while not result["key"]:
        assert time.monotonic() < deadline, "Conversion did not finish"
        time.sleep(0.25)
        result = api(prepare, viewer, title)
    assert "cancelToken" not in result and result["percent"] == 100
    path = cache / f"{title['id']}.mp4"
    assert result["size"] == path.stat().st_size > 0
    probe = subprocess.check_output([ffprobe, "-v", "error", "-select_streams", "v:0",
        "-show_entries", "stream=codec_name", "-of", "csv=p=0", path],
        env=env, cwd=root, timeout=10, creationflags=flags)
    assert probe.strip() == b"h264", "Expected playable H.264 output"
    return digest(path)


with tempfile.TemporaryDirectory(prefix="hostia-compat-") as folder:
    root = Path(folder).resolve()
    media = root / "library"
    media.mkdir()
    cache = root / ("Hostia" if os.name == "nt" else "hostia") / "cinema-cache"
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith("HOSTIA_")}
    env.update(LOCALAPPDATA=str(root), XDG_DATA_HOME=str(root), HOME=str(root),
               TMP=str(root), TEMP=str(root), TMPDIR=str(root),
               HOSTIA_MEDIA_DIR=str(media), HOSTIA_MEDIA_GUEST="viewer")
    if args.ffmpeg_bin:
        env["PATH"] = str(args.ffmpeg_bin.resolve(strict=True)) + os.pathsep + env["PATH"]
    ffmpeg = shutil.which("ffmpeg", path=env["PATH"])
    ffprobe = shutil.which("ffprobe", path=env["PATH"])
    assert ffmpeg and ffprobe, "Install FFmpeg and ffprobe first"
    source = media / "Pattern.avi"
    for name, size, seconds in [(source, "1280x720", 32), (media / "Small.avi", "320x180", 1)]:
        subprocess.run([ffmpeg, "-nostdin", "-v", "error", "-f", "lavfi", "-i",
            f"testsrc2=size={size}:rate=30:duration={seconds}", "-an", "-c:v", "mpeg4",
            "-q:v", "6", "-threads", "2", "-n", name], cwd=root, env=env, check=True,
            timeout=90, creationflags=flags)
    original = digest(source)
    with disposable() as watched:
        owner = api("setup", body=dict(name="Test", user="owner", password=password))["token"]
        for user in ("viewer", "other"):
            api("accounts", owner, dict(user=user, role="viewer", enabled=True, password=password), 204)
        first, second, other = login("viewer"), login("viewer"), login("other")
        movies = library(owner)
        movie, small = movies["Pattern.avi"], movies["Small.avi"]
        partial = cache / f"{movie['id']}.partial"
        converted = cache / f"{movie['id']}.mp4"
        api("cinema/compatibility", owner, {"enabled": True}, 204)
        completed = complete(owner, small)
        job, decoders = running(first, watched)
        assert api(prepare, owner, movie)["cancelToken"] == job["cancelToken"]
        assert "cancelToken" not in api(prepare, second, movie)
        api(cancel, second, job, 403)
        api(cancel, other, job, 404)
        api(cancel, owner, dict(job, id=small["id"]), 409)
        api(cancel, first, dict(job, cancelToken="0"*64), 409)
        assert api(prepare, first, movie)["cancelToken"] == job["cancelToken"]
        stop(first, job, decoders)
        api(prepare, second, movie, 410)
        api(prepare, first, movie, 410)
        api(cancel, first, job, 409)
        print("Second session denied, unrelated viewer denied, stale polls returned 410.")
        retry, decoders = running(first, watched)
        assert retry["cancelToken"] != job["cancelToken"]
        api(cancel, owner, job, 409)
        stop(owner, retry, decoders)
        assert complete(owner, small) == completed
        print("Explicit restart, owner cancellation and existing output preservation passed.")
        if os.name == "nt":
            # A Windows Job must also release downstream encoders on parent loss.
            retry, decoders = running(first, watched)
            hub.kill()
            hub.wait(timeout=10)
            wait_for(lambda: all(not p.is_running() for p in decoders),
                     "Encoder survived sudden hub exit", 3)
            assert not converted.exists() and digest(source) == original
            print("Sudden hub exit during conversion stopped the encoder tree.")
    # The test process was killed, so all memory-only jobs and sessions are gone.
    with disposable() as watched:
        owner, viewer = login("owner"), login("viewer")
        assert library(owner) == movies
        api(cancel, owner, retry, 409)
        # A hard stop can leave an incomplete file. It must never be published.
        assert not converted.exists()
        final = complete(viewer, movie)
        api(cancel, owner, retry, 409)
        assert digest(converted) == final and digest(source) == original
        assert complete(owner, small) == completed
        assert not list(cache.glob("*.partial"))
        print("Abrupt hub restart passed, original re-encoded to H.264 and no stale partials remained.")
