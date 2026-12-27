"""Production TV Music capacity check, invoked by HOSTIA_TV_LARGE_MUSIC=1.

Use tests/tv_emulator.py with its disposable reader, isolated hub and blank
emulator. This module never starts a hub, installs an APK or selects a device.
"""
from collections import Counter
from pathlib import Path
import re
import tempfile
import time


ALBUMS = 512
TRACKS = 8
LONG_NAME = "01 The long road from the harbour through the hills and back to the old station at sunrise"
DUPLICATE = "Summertime"


def _folder(i):
    return f"Archive {i:03d}"


def _title(i, n):
    if i == 0 and n == 1:
        return LONG_NAME
    if i >= ALBUMS-2:
        return f"Twin {n:02d}"
    return f"Take {i:03d} {n:02d}"


def prepare(library, ff):
    """Create only 512 × 8 audio entries. Keep both seed files outside the scan."""
    library = Path(library)
    assert not any(p.is_file() for p in library.rglob("*")), "use an empty disposable media root"
    started = time.monotonic()
    with tempfile.TemporaryDirectory(dir=library.parent, prefix="music-seeds-") as temp:
        def seed(name, *tags):
            out = Path(temp).resolve()/name
            ff("-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono", "-t", "2",
               "-c:a", "libmp3lame", "-b:a", "24k", "-id3v2_version", "4",
               "-write_id3v1", "0", *tags, str(out))
            return out.read_bytes()

        bare = seed("bare.mp3")
        tagged = seed("tagged.mp3", "-metadata", "artist=Studio 000",
                      "-metadata", "album=Record 000", "-metadata", "genre=Jazz")
        # Replace equal-length ASCII strings inside the generated ID3 tag.
        # The frame lengths, audio bytes and album identity all stay consistent.
        assert tagged.startswith(b"ID3")
        assert tagged.count(b"Studio 000")==tagged.count(b"Record 000")==1
        for i in range(ALBUMS):
            folder = library/"Music"/_folder(i)
            folder.mkdir(parents=True)
            album = DUPLICATE if i >= ALBUMS-2 else f"Record {i:03d}"
            assert len(album)==len("Record 000")
            data = bare if i==0 else tagged.replace(
                b"Studio 000", f"Studio {i:03d}".encode("ascii")
            ).replace(b"Record 000", album.encode("ascii"))
            for n in range(1, TRACKS+1):
                # Separate files are intentional. Hostia rejects hard links.
                with (folder/(_title(i,n)+".mp3")).open("xb") as out:
                    out.write(data)
    print(f"Generated {ALBUMS * TRACKS} silent MP3 files in {time.monotonic()-started:.1f}s",flush=True)


def _validate(songs):
    assert len(songs)==ALBUMS*TRACKS, "expected a full 4,096-song scan"
    assert len({f["id"] for f in songs})==len(songs), "duplicate linked file IDs"
    items = {(f["folder"],f["name"]):f for f in songs}
    groups = Counter()
    for i in range(ALBUMS):
        path = "Music/"+_folder(i)
        for n in range(1,TRACKS+1):
            tags = items[path,_title(i,n)+".mp3"].get("tags")
            if i==0:
                assert not tags, "expected a folder-only album"
                groups[path] += 1
            else:
                album = DUPLICATE if i>=ALBUMS-2 else f"Record {i:03d}"
                assert tags and tags["artist"]==f"Studio {i:03d}" and tags["album"]==album, \
                    f"unexpected linked metadata in archive {i}"
                groups[tags["artist"],tags["album"]] += 1
    assert len(groups)==ALBUMS and set(groups.values())=={TRACKS}
    return [items["Music/"+_folder(ALBUMS-1),_title(ALBUMS-1,n)+".mp3"]["id"] for n in (1,2)]


def check(songs, reader, adb, ui, expect, tap, key, api):
    first, second = _validate(songs)
    started = time.monotonic()

    def nodes(tree=None):
        if tree is None:
            tree = ui()
        return [n for n in tree.iter("node") if n.get("package")=="local.hostia.tv"]

    def hit(node):
        x,y,r,b = map(int,re.findall(r"\d+",node.get("bounds")))
        adb("shell","input","tap",str((x+r)//2),str((y+b)//2))
        time.sleep(.4)

    def focus(label, selected=None):
        for _ in range(4):
            visible = nodes()
            focused = [n for n in visible if n.get("focused")=="true"]
            if len(focused)==1 and focused[0].get("content-desc")==label and (
                    selected is None or focused[0].get("selected")==str(selected).lower()):
                return visible
            time.sleep(.25)
        raise AssertionError(f"expected focus on {label}, selected={selected}")

    def albums(artist=None):
        visible = nodes()
        assert any(n.get("content-desc")=="Albums" and n.get("selected")=="true" for n in visible)
        grid, = [n for n in visible if n.get("class")=="android.widget.GridView"]
        assert grid.get("focused")=="true", "album shelf lost remote focus"
        cards = set(grid.iter("node"))
        labels = [n.get("text") for n in cards]
        if artist is None:
            assert _folder(0) in labels, "missing untagged folder on Albums"
            return
        assert any(n.get("content-desc")=="Filter library" and n.get("text")=="sum" for n in visible)
        assert labels.count(DUPLICATE)==2 and labels.count("8 tracks")==2, "duplicate albums merged"
        assert "Studio 510" in labels and "Studio 511" in labels
        # Both cards are on-screen. Only the status above the grid identifies
        # which one the remote would open on Fire OS builds without selected.
        assert any(n not in cards and n.get("text","").split()==[DUPLICATE,"·","Studio",str(artist)]
                   for n in visible), f"expected Studio {artist} as the selected duplicate"

    tap("Music")
    expect("4096 tracks")
    tap("Albums")
    key(21)  # Leave Android touch mode at the first album before pressing OK.
    albums()
    key(23)
    expect("8 tracks")
    focus(LONG_NAME)
    key(4)
    albums()
    print("TV loaded 4,096 tracks, untagged album and long song name passed",flush=True)

    key(82)  # Menu opens the current shelf's search.
    expect("Search Albums")
    edit, = [n for n in nodes() if n.get("class")=="android.widget.EditText"]
    assert edit.get("focused")=="true", "Menu must give focus to the search field"
    adb("shell","input","text","sum")
    if "mInputShown=true" in adb("shell","dumpsys","input_method"):
        key(4)
    submit, = [n for n in nodes() if n.get("text","").lower()=="search" and n.get("clickable")=="true"]
    hit(submit)
    key(21)
    albums(510)
    key(22)
    albums(511)
    key(23)
    expect("8 tracks")
    focus("Twin 01")
    for _ in range(3):
        key(22)
    focus("Like Twin 01",False)
    key(23)
    focus("Like Twin 01",True)
    assert api("cinema/watchlist",token=reader)==["disk"+str(first)], "liked the wrong duplicate"
    print("Album search, duplicate artist selection and Like focus passed",flush=True)

    # An update from the other reader session proves Refresh fetched the
    # new data. Redisplaying stale controls cannot satisfy this assertion.
    api("cinema/watchlist",dict(source="disk",id=second,saved=True),reader)
    tap("Refresh")
    expect("8 tracks")
    visible = focus("Refresh")
    assert any(n.get("content-desc")=="Like Twin 02" and n.get("selected")=="true" for n in visible)
    key(20)
    focus("Like Twin 01",True)
    key(4)
    albums(511)
    key(23)
    focus("Like Twin 01",True)
    print(f"PASS full Music library, Refresh, Back and remembered Like in {time.monotonic()-started:.1f}s",flush=True)
