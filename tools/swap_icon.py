#!/usr/bin/env python3
"""Take the BotMonkey monkey head out of the apps, for people sharing their own version.

    python3 tools/swap_icon.py              put in a plain speech bubble
    python3 tools/swap_icon.py my-path.txt  put in your own shape

The monkey head isn't covered by the open license (see ART-LICENSE.md). Every app icon draws it as one
path in the same coordinates, so one new path replaces them all.

Your own shape: one SVG path (the text inside d="..."), drawn to fill a circle centered on 948,648 with
a radius of about 800. Parts that overlap an odd number of times are filled. Keep it under 30,000
characters, because Android can't read longer ones.

It also deletes docs/brand/ and the Windows PNG icons. Afterward, run `node tools/make-icons.js` in the
windows folder to draw new PNGs.
"""
import re
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FILES = [ROOT / "android/app/src/main/res/drawable" / f"{n}.xml" for n in (
    "ic_claude_bubble", "ic_claude_bubble_screen", "ic_claude_bubble_talk",
    "ic_claude_shortcut_fg", "ic_claude_spark", "ic_launcher_foreground")]
FILES += [ROOT / "windows/assets" / f"{n}.svg" for n in ("monkeybot", "monkeybot-plain")]
PNGS = [ROOT / "windows/assets" / n for n in ("icon.png", "tray.png", "tray@1.5x.png", "tray@2x.png")]

# A speech bubble with three round holes for dots.
PLAIN = ("M548 248H1348A150 150 0 0 1 1498 398V798A150 150 0 0 1 1348 948H948L698 1198V948H548"
         "A150 150 0 0 1 398 798V398A150 150 0 0 1 548 248Z"
         + "".join(f"M{x - 70} 598A70 70 0 1 0 {x + 70} 598A70 70 0 1 0 {x - 70} 598Z" for x in (698, 948, 1198)))
# The monkey head is the only path this long in these files.
MARK = re.compile(r'((?:android:pathData|\sd)=")([^"]{2000,})(")')


def main():
    path = Path(sys.argv[1]).read_text().strip() if len(sys.argv) > 1 else PLAIN
    if not re.fullmatch(r"[MmZzLlHhVvCcSsQqTtAa0-9eE.,+\-\s]+", path) or len(path) > 30000:
        sys.exit("That isn't one SVG path of at most 30,000 characters.")
    marks = {f: MARK.findall(f.read_text(encoding="utf-8")) for f in FILES}
    bad = [str(f.relative_to(ROOT)) for f, found in marks.items() if len(found) != 1]
    if bad:
        sys.exit("Nothing was changed. The monkey head wasn't found once in: " + ", ".join(bad))
    for f in FILES:
        f.write_text(MARK.sub(lambda m: m[1] + path + m[3], f.read_text(encoding="utf-8")), encoding="utf-8")
    for p in PNGS:
        p.unlink(missing_ok=True)
    shutil.rmtree(ROOT / "docs/brand", ignore_errors=True)
    print(f"Swapped the icon in {len(FILES)} files. Next: run node tools/make-icons.js in the windows folder.")
    print("ART-LICENSE.md has the last step.")


if __name__ == "__main__":
    main()
