"""Wait until something new lands in the BotMonkey inbox, print it, and stop.

Claude Code runs this in the background on the computer that holds the inbox.
Claude is told when a background command ends, so ending is the wake-up call.
Claude then opens the files, marks them done and starts this again.

    python3 wait_for_shot.py                 wait for the next item
    python3 wait_for_shot.py --now           print what is waiting, don't wait
    python3 wait_for_shot.py --done <stamp>  everything up to this item is handled

Each line printed is one item, oldest first, as JSON:
    {"stamp": "...", "kind": "screenshot", "picture": "/path.jpg", "words": "..."}

A screenshot with no words may be an accidental tap, so it never ends the wait.
It is still listed, marked "plain_tap": true, next to the items that did.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import time
from pathlib import Path

SHOTS_DIR = Path(os.environ.get("SCREENS_DIR", Path.home() / ".local/share/botmonkey/shots"))
DONE_FILE = Path(os.environ.get("SCREENS_DONE_FILE", Path.home() / ".local/state/botmonkey/done"))
STAMP = re.compile(r"\d{8}-\d{6}-\d{3}")
QUIET = 5.0  # wait for this many quiet seconds, so a burst of shots is one wake-up
POLL = 1.0


def done_until(done_file: Path) -> str:
    try:
        return done_file.read_text().strip()
    except OSError:
        return ""


def mark_done(stamp: str, done_file: Path) -> None:
    """Stamps sort by time, so one stamp says everything up to it is handled.
    An older stamp never moves the mark back."""
    if not STAMP.fullmatch(stamp):
        raise SystemExit(f"{stamp!r} is not an item's stamp, for example 20270102-091500-123")
    if stamp > done_until(done_file):
        done_file.parent.mkdir(parents=True, exist_ok=True)
        done_file.write_text(stamp + "\n")


def read(path: Path) -> str:
    try:
        return path.read_text().strip()
    except OSError:
        return ""


def waiting(shots: Path, after: str) -> list[dict]:
    """Every item newer than `after`, oldest first."""
    stamps = {p.stem for p in shots.glob("*.*") if STAMP.fullmatch(p.stem) and p.stem > after}
    items = []
    for stamp in sorted(stamps):
        picture = shots / f"{stamp}.jpg"
        words = read(shots / f"{stamp}.txt")
        try:
            kind = json.loads(read(shots / f"{stamp}.json") or "{}").get("kind", "screenshot")
        except (ValueError, AttributeError):
            kind = "screenshot"
        item = {"stamp": stamp, "kind": kind}
        if picture.exists():
            item["picture"] = str(picture)
        elif kind != "words":
            continue  # half-written, or a picture that was cleared out
        if words:
            item["words"] = words
        elif kind == "screenshot":
            item["plain_tap"] = True
        items.append(item)
    return items


def wait(shots: Path, done_file: Path, quiet: float = QUIET, poll: float = POLL) -> list[dict]:
    seen, since = None, 0.0
    while True:
        items = waiting(shots, done_until(done_file))
        if any(not i.get("plain_tap") for i in items):
            if items != seen:
                seen, since = items, time.monotonic()
            elif time.monotonic() - since >= quiet:
                return items
        time.sleep(poll)


def main() -> None:
    parser = argparse.ArgumentParser(description="Wait for the next BotMonkey item.")
    parser.add_argument("--now", action="store_true", help="print what is waiting and stop")
    parser.add_argument("--done", metavar="STAMP", help="mark everything up to this item as handled")
    args = parser.parse_args()
    if args.done:
        mark_done(args.done, DONE_FILE)
        return
    items = waiting(SHOTS_DIR, done_until(DONE_FILE)) if args.now else wait(SHOTS_DIR, DONE_FILE)
    for item in items:
        print(json.dumps(item, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
