"""Check visible focus in the 16:9 captures from tests/tv_emulator.py.

Run with HOSTIA_TV_SHELF=1 and HOSTIA_TV_SHELF_SHOTS set to a fresh folder.
Then use python tests/tv_music_focus.py FOLDER (requires Pillow). Android can
report the right focused view while omitting the selection on the screen.
"""
import sys
from pathlib import Path

from PIL import Image


def mint_fraction(image, rect):
    # The test layout scales from a 1280 by 720 canvas. Ignore minor colour
    # differences between renderers and avoid the record sleeve and labels.
    scale = image.width / 1280
    area = image.crop(tuple(round(value * scale) for value in rect))
    colours = area.getcolors(area.width * area.height)
    mint = sum(count for count, (r, g, b) in colours
               if g >= 210 and g - r >= 72 and b >= 155)
    return mint / (area.width * area.height)


def verify(folder):
    regions = {
        "Artists": (651, 33, 751, 62),
        "Genres": (905, 33, 1008, 62),
        "Search": (1010, 96, 1228, 126),
        "Card": (60, 141, 248, 150),
    }
    for name, expected in [
        ("filtered-folder", "Card"),
        ("artists-over-folders", "Artists"),
        ("filtered-artist", "Card"),
        ("artists-focused", "Artists"),
        ("empty-genres", "Genres"),
        ("filter-focused", "Search"),
        ("back-to-folder", "Card"),
    ]:
        with Image.open(folder / (name + ".png")) as source:
            if source.width * 9 != source.height * 16:
                raise ValueError("Use a 16:9 TV emulator")
            image = source.convert("RGB")
        visible = [label for label, rect in regions.items()
                   if mint_fraction(image, rect) > (0.23 if label == "Card" else 0.55)]
        if visible != [expected]:
            raise AssertionError(f"{name}: expected {expected} highlight, saw {visible}")
    print("All seven Music screenshots have one visible highlight in the expected position.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
