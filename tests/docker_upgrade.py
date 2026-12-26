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
        print("Verified account and file on", release)
    finally:
        subprocess.run(cmd + ["down"], check=True)
subprocess.run(["docker", "volume", "rm", name], check=True)
