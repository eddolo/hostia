"""Check app visibility and permission changes on a disposable local hub."""
import argparse
import http.client
import json
import os
from pathlib import Path
import socket
import subprocess
import tempfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--exe", type=Path, default=Path("target/debug/hostia-hub" + (".exe" if os.name == "nt" else "")))
parser.add_argument("--port", type=int, default=47831, help="loopback port compiled into the test build")
parser.add_argument("--baseline", type=Path, help="optional extracted 0.54.0 executable")
parser.add_argument("--version", help="expected version of the candidate on upgrade")
args = parser.parse_args()
if args.baseline and not args.version:
    parser.error("--baseline requires --version")
if not __debug__:
    parser.error("Run with assertions enabled")
origin = f"http://127.0.0.1:{args.port}"


def api(path, token="", body=None, status=200, raw=False):
    assert hub.poll() is None
    conn = http.client.HTTPConnection("127.0.0.1", args.port, timeout=15)
    headers = {"Origin": origin, "Authorization": "Bearer " + token}
    if isinstance(body, dict):
        headers["Content-Type"] = "application/json"
        body = json.dumps(body)
    try:
        conn.request("GET" if body is None else "POST", "/api/" + path, body, headers)
        response = conn.getresponse()
        data = response.read()
        assert response.status == status, (path, response.status, status)
        if status == 200:
            return data if raw else json.loads(data)
    finally:
        conn.close()


def check_apps(*, legacy):
    password = "test account only"
    owner = api("setup", body=dict(user="owner", password=password, name="Disposable"))["token"]

    def add(user, role):
        api("accounts", owner, dict(user=user, role=role, enabled=True, password=password), 204)
        return api("login", body=dict(user=user, password=password))["token"]

    member = add("river", "member")
    guest = add("fern", "member")
    viewer = add("sky", "viewer")

    folder = api("drive", member, dict(action="create", name="Private photos"))["id"]
    photo = dict(action="photo-backup", folder=folder, name="Image.png", size=8)
    part = "drive/{}/0".format(api("drive", member, photo)["id"])
    content = b"\x89PNG\r\n\x1a\n"
    api(part, member, content, 204)
    for other in (owner, guest, viewer):
        assert not api("drive", other)["folders"]
        api(part, other, status=404)
    api("drive", member, dict(action="read", folder=folder, user="fern"))
    assert api(part, guest, raw=True) == content
    api("drive", member, photo, 403)
    api("drive", guest, photo, 403)
    api("drive", member, dict(action="revoke", folder=folder, user="fern"))
    api(part, guest, status=404)
    assert api(part, member, raw=True) == content

    dm = dict(peer="fern", body="Private", nonce="a"*32)
    receipt = api("chat", member, dm)
    assert api("chat", member, dm) == receipt
    assert [m["body"] for m in api("chat?peer=river", guest)["messages"]] == ["Private"]
    assert not api("chat?peer=river", owner)["messages"]
    api("chat?peer=river", viewer, status=403)
    message = dict(room=1, body="For everyone", nonce="b"*32)
    api("chat", viewer, message, 403)
    api("chat", member, message)
    for user in (viewer, owner, guest):
        assert [m["body"] for m in api("chat?room=1", user)["messages"]] == ["For everyone"]

    upload = "sites/upload?title=Library"
    first = b"<p>First edition</p>"
    api(upload, member, first, 403)
    api(upload, owner, first, 201)
    site, = api("sites", owner)
    sid = site["id"]
    live = f"sites/{sid}/live"
    draft = f"sites/{sid}/draft"
    assert not api("sites", guest)
    api(draft, guest, status=404)
    publish = dict(id=sid, revision=site["revision"], action="publish")
    api("sites/edit", owner, publish, 204)
    api("sites/edit", owner, publish, 409)
    revision = api("sites", owner)[0]["revision"]
    api(f"sites/upload?id={sid}&revision={revision}", owner, b"<p>New draft</p>", 201)
    for user in (member, guest, viewer):
        assert api(live, user, raw=True) == first
        assert api("sites", user)[0]["draft"] is None
        api(draft, user, status=404)
    hide = dict(id=sid, revision=api("sites", owner)[0]["revision"], action="hide")
    api("sites/edit", owner, hide, 204)
    assert not api("sites", viewer)
    api(live, guest, status=404)

    api("files?name=Shared.mp4", viewer, b"read only", 403)
    api("files?name=Shared.mp4", member, b"shared", 201)
    item, = api("library", viewer)["files"]
    fid = item["id"]
    for user in (owner, guest, viewer):
        assert api(f"files/{fid}", user, raw=True) == b"shared"
    movie = dict(source="files", id=fid)
    api("cinema", owner, movie)
    api("cinema", guest, movie)
    code = api("party", owner, dict(action="create", position=2100))["code"]

    def party(user, action, status=200, **fields):
        return api("party", user, dict(code=code, action=action, **fields), status)

    initial = party(guest, "join")
    assert initial["position"] == 2100
    party(guest, "leave")
    party(guest, "poll", 403)
    party(owner, "control", position=7300)
    returned = party(guest, "join")
    assert returned["position"] == 7300 and returned["me"] != initial["me"]
    assert len(returned["people"]) == 2
    # The baseline seeds app data before an upgrade and has only control.
    if not legacy:
        for action in ("forward","rewind","pause","play"):
            party(guest, action, 403)
        party(owner, "pause")
        party(owner, "forward", playing=True, position=0)
        party(owner, "sync", revision=returned["revision"], playing=True, position=0)
        paused=party(guest, "poll")
        assert paused["position"]==17300 and not paused["playing"]
        party(owner,"share")
        assert party(guest,"rewind")["position"]==7300
        assert party(guest,"rewind")["position"]==0
        assert party(guest,"play")["playing"]
        assert party(guest,"forward")["playing"]
        assert not party(guest,"pause")["playing"]
        party(owner,"share")
        party(guest,"play",403)

    api("accounts", owner, dict(user="fern", role="member", enabled=False), 204)
    for path in ("drive", "sites", "chat?room=1", "library", f"files/{fid}"):
        api(path, guest, status=403)
    assert len(party(owner, "poll")["people"]) == 1
    party(guest, "poll", 403)
    party(owner, "leave")
    party(owner, "poll", 410)
    print("Party leave, rejoin, position, account removal and shutdown passed")
    api(f"remove/{fid}", owner, {}, 204)
    api(f"files/{fid}", member, status=404)
    print("Drive, photo backup, Chat, Sites, Files and account revocation passed")


with socket.socket() as probe:
    if os.name == "nt":
        probe.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
    else:
        # The previous package smoke test may have left connections in TIME_WAIT.
        probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    probe.bind(("127.0.0.1", args.port))
    probe.listen(1)
with tempfile.TemporaryDirectory(prefix="hostia-apps-") as tmp:
    env = {k:v for k,v in os.environ.items() if not k.upper().startswith("HOSTIA_")}
    env.update(LOCALAPPDATA=tmp, XDG_DATA_HOME=tmp, HOME=tmp)
    builds = [(args.exe, args.version)]
    if args.baseline:
        builds = [(args.baseline, "0.54.0"), *builds, *builds]
    for index, (exe, expected) in enumerate(builds):
        with subprocess.Popen([exe.resolve(strict=True)], env=env, stdout=subprocess.PIPE,
                              creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0)) as hub:
            try:
                assert f"Hostia running at {origin} ".encode() in hub.stdout.readline()
                if expected:
                    assert api("status")["version"] == expected
                if index == 0:
                    check_apps(legacy=args.baseline is not None)
                    continue
                def login(user):
                    return api("login", body=dict(user=user, password="test account only"))["token"]

                owner = login("owner")
                member = login("river")
                viewer = login("sky")
                assert not api("library", owner)["files"]
                assert not api("drive", viewer)["folders"]
                assert not api("sites", viewer)
                site, = api("sites", owner)
                assert api(f"sites/{site['id']}/draft", owner, raw=True) == b"<p>New draft</p>"
                assert api("chat?room=1", viewer)["messages"][0]["body"] == "For everyone"
                folder, = api("drive", member)["folders"]
                photo, = folder["files"]
                assert api(f"drive/{photo['id']}/0", member, raw=True) == b"\x89PNG\r\n\x1a\n"
                print("Verified private and shared app data on candidate launch", index)
            finally:
                hub.terminate()
