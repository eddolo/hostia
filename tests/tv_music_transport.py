"""TV Music transport regression for the disposable tests/tv_emulator.py hub.

Rebuild with tests/tv_fixture.py. Set HOSTIA_TV_MUSIC_TRANSPORT=1 alone
and run tests/tv_emulator.py on a blank emulator with the candidate APK.
The fixture holds the first audio open for up to eight seconds. Send the
pause key during that hold without waiting for another UI dump.
"""
import re
import time
from pathlib import Path


def _gate(library):
    return Path(library).parent/"music-transport"


def enable(library, env):
    """Use a fresh signal directory outside the disposable media scan."""
    gate = _gate(library)
    gate.mkdir(exist_ok=False)
    env["HOSTIA_TEST_TV_MUSIC_GATE"] = str(gate)


def check(library, adb, ui, expect, tap, key):
    gate = _gate(library)
    toggle, next_song, previous, play, pause, back = 85, 87, 88, 126, 127, 4

    def signal(name):
        end = time.monotonic()+10
        while not (gate/name).is_file():
            if time.monotonic() >= end:
                raise AssertionError(f"Missing {name} signal. Check the test hub build and gate.")
            time.sleep(.025)

    def opens(count):
        seen = {p.name for p in gate.glob("open-*")}
        assert seen == {f"open-{i+1}" for i in range(count)}, \
            f"expected {count} audio opens, observed {len(seen)}"

    def state(song, playing, minimum=0):
        # The two library rows each show one title. Only Now playing repeats
        # the current title. Require a real duration to exclude the loading UI.
        for _ in range(5):
            nodes = list(ui().iter("node"))
            labels = [n.get("text", "") for n in nodes]
            times = [60*int(m)+int(s) for label in labels
                     for m, s in re.findall(r"^(\d+):(\d\d)$", label)]
            action = "Pause" if playing else "Play"
            if (labels.count(song)==2 and len(times)==2 and times[1]>=175 and
                    times[0]>=minimum and any(n.get("content-desc")==action for n in nodes)):
                return times[0]
            time.sleep(.25)
        raise AssertionError(f"expected {song}, playing={playing}, at least {minimum}s, observed clocks {times}")

    def in_folders(code):
        # Both the Cinema header and the Music sidebar say Folders.
        sidebar, = [n for n in ui().iter("node") if n.get("content-desc")=="Folders"]
        x,y,r,b = map(int,re.findall(r"\d+",sidebar.get("bounds")))
        adb("shell","input","tap",str((x+r)//2),str((y+b)//2))
        expect("Filter library")
        key(code)
        expect("Filter library")  # A media key must leave the dialog open.
        key(back)

    tap("Music")
    tap("First")
    try:
        signal("open-1")
        key(toggle)
    finally:
        (gate/"release").touch(exist_ok=False)
    signal("released")
    assert state("First",False)==0, "song started despite a pending pause"
    opens(1)
    print("Delayed Music open paused at 0:00 without a duplicate request",flush=True)

    key(play)
    key(play)
    state("First",True,1)
    key(pause)
    key(pause)
    stopped = state("First",False,1)
    time.sleep(1.2)
    assert state("First",False)==stopped, "paused playback advanced"
    opens(1)
    print("Repeated explicit Play and Pause kept their requested state",flush=True)

    in_folders(play)
    state("First",True,stopped+1)
    in_folders(pause)
    state("First",False,stopped+1)
    in_folders(toggle)
    state("First",True,stopped+1)
    opens(1)
    in_folders(next_song)
    state("Second",True,1)
    opens(2)
    in_folders(previous)
    state("First",True,1)
    opens(3)
    tap("Stop")
    expect("Choose a song")
    print("Folders stayed open for Play, Pause, Play/Pause, Next and Previous",flush=True)
