"""Exercise the packaged Compose services on a fresh Linux CI runner."""
import http.client
import json
from pathlib import Path
import socket
import subprocess
import sys
import time
import uuid

if not __debug__:
    raise RuntimeError("Assertions required")
name = "hostia-test-" + uuid.uuid4().hex
account = dict(user="owner", name="Disposable", password="docker-test-only")
version = sys.argv[1]


def api(path, body=None, token="", expected=200):
    conn = http.client.HTTPConnection("127.0.0.1", 47831, timeout=10)
    try:
        headers = {"Origin":"http://127.0.0.1:47831", "Content-Type":"application/json",
                   "Authorization":"Bearer " + token}
        conn.request("POST" if body is not None else "GET", "/api/" + path,
                     json.dumps(body) if isinstance(body, dict) else body, headers)
        response = conn.getresponse()
        data = response.read()
        assert response.status == expected, (path, response.status)
        return data if path == "files/1" else json.loads(data or b"null")
    finally:
        conn.close()


with socket.socket() as probe:
    probe.bind(("127.0.0.1", 47831))

for folder, release in [("old", "0.54.0"), ("new", version), ("new", version)]:
    compose = Path(folder, "compose.yaml")
    override = compose.with_name("test-volume.json")
    override.write_text(json.dumps({"volumes":{"data":{"name":name}}}))
    cmd = ["docker", "compose", "-p", name, "-f", str(compose), "-f", str(override)]
    config = json.loads(subprocess.check_output(cmd + ["config", "--format", "json"]))
    assert config["volumes"]["data"]["name"] == name
    service = config["services"]["hub"]
    assert service["image"] == "hostia-hub:" + release
    assert service["volumes"][0]["source"] == "data"
    assert service["volumes"][0]["target"] == "/data"
    try:
        subprocess.run(cmd + ["up", "-d", "--no-build"], check=True)
        for attempt in range(60):
            try:
                status = api("status")
                break
            except (ConnectionError, http.client.RemoteDisconnected):
                time.sleep(.25)
        else:
            raise RuntimeError("Hub did not start")
        assert status["version"] == release
        if folder == "old":
            token = api("setup", account)["token"]
            api("files?name=demo.txt", b"original bytes", token, 201)
        token = api("login", account)["token"]
        assert api("files/1", token=token) == b"original bytes"
        if folder == "new" and not api("backups", token=token)["entries"]:
            api("backups", {}, token, 202)
            for _ in range(100):
                report = api("backups", token=token)
                if not report["running"] and report["entries"]:
                    assert not report["error"]
                    break
                time.sleep(.1)
            else:
                raise RuntimeError("No completed backup")
        print("Verified account and file on", release)
    finally:
        subprocess.run(cmd + ["down"], check=True)
# Keep the backup volume read-only. Limit only the temporary destination.
subprocess.run(["docker", "run", "--rm", "--network=none", "--read-only",
                "--cap-drop=ALL", "--security-opt=no-new-privileges",
                "--mount", f"type=volume,source={name},target=/source,readonly",
                "--tmpfs", "/small:size=32k,uid=10001,gid=10001,mode=0700",
                "--tmpfs", "/trial:size=16m,uid=10001,gid=10001,mode=0700",
                "--entrypoint", "/bin/sh", "hostia-hub:"+version, "-ec", """
    set -- /source/hostia/Backups/*.sqlite3
    test -f "$1"
    before=$(sha256sum "$1")
    if message=$(echo RESTORE | XDG_DATA_HOME=/small hostia-hub --restore-backup "$1" 2>&1); then
        exit 1
    fi
    echo "$message" | grep 'No space left on device'
    test ! -e /small/hostia/hub.sqlite3
    test ! -e /small/hostia/restore-backup.part
    echo RESTORE | XDG_DATA_HOME=/trial hostia-hub --restore-backup "$1"
    test -s /trial/hostia/hub.sqlite3
    echo /trial/hostia/hub.sqlite3 | hostia-hub --check-backup
    test "$before" = "$(sha256sum "$1")"
    echo 'Docker full disk, cleanup, retry and backup hash passed'
"""],check=True,timeout=60)
subprocess.run(["docker", "volume", "rm", name], check=True)
