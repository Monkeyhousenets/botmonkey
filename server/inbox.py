"""BotMonkey inbox: receives screenshots, photos and words from the BotMonkey
app and keeps them in a folder on your own computer.

It listens on 127.0.0.1 only, so nothing outside this computer can reach it
until you put an HTTPS address in front of it (see
docs/setup-server.md). On top of that, every upload must carry your key in the
X-Screens-Token header. The key is made the first time this runs.

Python standard library only, plus ffmpeg for resizing. Pictures are stored as
JPEG with a long side of at most 1568 px, so an agent opens them quickly.

    POST /upload   body = image/jpeg or image/png (max 8 MB)
                   X-Screens-Token: <key>            required
                   X-Screens-Note: <words>           optional, percent-encoded
                   X-Screens-Kind: photo             optional, a camera photo
                   X-Screens-Lens: 1x                optional, with a photo
                   X-Screens-Lens-Used: lens 7, ...  optional, the real lens
                   X-Screens-Kind: words             no picture: the body is
                                                     the words, UTF-8 text
    POST /pair     body = a one-time code from --pair. Answers with the key.
    GET  /health   -> ok

To connect a phone without copying the key anywhere:
    python3 inbox.py --pair https://your-address
prints a line to paste into the app. It works once, for 10 minutes.

What lands in the folder, named by the time it arrived:
    <stamp>.jpg    the picture
    <stamp>.txt    the words, when there are any
    <stamp>.json   {"kind": "photo", ...} or {"kind": "words"}; plain
                   screenshots have none
"""

from __future__ import annotations

import hmac
import json
import os
import re
import secrets
import subprocess
import sys
import tempfile
import time
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import unquote

PORT = int(os.environ.get("SCREENS_PORT", "8930"))
SHOTS_DIR = Path(os.environ.get("SCREENS_DIR", Path.home() / ".local/share/botmonkey/shots"))
TOKEN_FILE = Path(os.environ.get("SCREENS_TOKEN_FILE", Path.home() / ".config/botmonkey/key"))
PAIR_FILE = TOKEN_FILE.with_name("pair")
PAIR_SECONDS = 600
MAX_BYTES = 8 * 1024 * 1024
# Screenshots to keep (the oldest go first). Photos and words are never deleted.
KEEP = int(os.environ.get("SCREENS_KEEP", "50"))
LONG_SIDE = 1568
NOTE_MAX = 4000
LENSES = ("0.6x", "1x", "3x", "10x")
# What the phone says it really used, e.g. "lens 7, 10.0x glass, zoom 10.0" (0.6.3).
LENS_USED = re.compile(r"[A-Za-z0-9 .,]{1,80}")
JPEG_MAGIC = b"\xff\xd8\xff"
PNG_MAGIC = b"\x89PNG\r\n\x1a\n"


def load_token() -> str:
    """Your key. Made on the first run, readable only by you."""
    if not TOKEN_FILE.exists():
        TOKEN_FILE.parent.mkdir(parents=True, exist_ok=True)
        fd = os.open(TOKEN_FILE, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "w") as f:
            f.write(secrets.token_urlsafe(32) + "\n")
        print(f"made a new key in {TOKEN_FILE}", flush=True)
    token = TOKEN_FILE.read_text().strip()
    if len(token) < 32:
        raise SystemExit(f"{TOKEN_FILE} holds no usable key (at least 32 characters)")
    return token


def new_pair_line(address: str, now: float | None = None) -> str:
    """The line to paste into the app. It carries a one-time code, not the key.
    Making a new line cancels the one before it."""
    if not re.fullmatch(r"https://[A-Za-z0-9.-]+(:\d+)?/?", address):
        raise SystemExit("Give the https:// address of this inbox, with nothing after it.")
    code = secrets.token_urlsafe(16)
    ends = (time.time() if now is None else now) + PAIR_SECONDS
    PAIR_FILE.parent.mkdir(parents=True, exist_ok=True)
    tmp = PAIR_FILE.with_name(".pair.tmp")
    tmp.unlink(missing_ok=True)
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as f:
        json.dump({"code": code, "ends": ends}, f)
    tmp.replace(PAIR_FILE)
    return f"botmonkey://server/{address.removeprefix('https://').rstrip('/')}/{code}"


def use_pair_code(given: str, now: float | None = None) -> bool:
    """True once for the right code while it is fresh. The file is deleted
    before the answer goes out, so two phones can't use the same line."""
    try:
        pair = json.loads(PAIR_FILE.read_text())
        fresh = (time.time() if now is None else now) < pair["ends"]
        right = hmac.compare_digest(given.encode(), pair["code"].encode())
        if fresh and not right:
            return False  # a wrong guess doesn't cancel the real line
        PAIR_FILE.unlink()  # raises if another request got here first
    except (OSError, ValueError, KeyError):
        return False
    return fresh and right


def shrink_to_jpeg(src: Path, dst: Path) -> None:
    """Re-encode any JPEG/PNG as a JPEG whose long side is at most LONG_SIDE.
    The scale expression only ever shrinks (min(1, ...)), and -2 keeps the
    other side even, which the JPEG encoder wants."""
    scale = (
        f"scale='if(gte(iw,ih),min({LONG_SIDE},iw),-2)':"
        f"'if(gte(iw,ih),-2,min({LONG_SIDE},ih))'"
    )
    subprocess.run(
        ["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", str(src),
         "-vf", scale, "-q:v", "4", "-frames:v", "1", str(dst)],
        check=True, timeout=30,
    )


def new_stem(now: float) -> str:
    """YYYYMMDD-HHMMSS-mmm in this computer's local time. Sorting these
    names sorts the shots by time, so the last name is the newest."""
    local = datetime.fromtimestamp(now)
    return local.strftime("%Y%m%d-%H%M%S-") + f"{int(now * 1000) % 1000:03d}"


def save_words(text: str, folder: Path = SHOTS_DIR, now: float | None = None) -> dict:
    """Store words sent with no picture (Talk mode): <stamp>.txt with the words
    and <stamp>.json {"kind": "words"}, then update latest.json. Raises
    ValueError when there are no words. Never pruned (prune only looks at
    .jpg files)."""
    text = text.strip()[:NOTE_MAX]
    if not text:
        raise ValueError("no words to save")
    now = time.time() if now is None else now
    folder.mkdir(parents=True, exist_ok=True)
    stem = new_stem(now)
    # The .json goes last: an item counts as words once its .json is there, so
    # the .txt must already be complete by then.
    for suffix, content in ((".txt", text + "\n"), (".json", json.dumps({"kind": "words"}) + "\n")):
        tmp = folder / f".{stem}{suffix}.tmp"
        tmp.write_text(content)
        tmp.chmod(0o600)
        tmp.replace(folder / f"{stem}{suffix}")
    taken_at = datetime.fromtimestamp(now).astimezone().isoformat(timespec="seconds")
    latest = {"file": f"{stem}.txt", "taken_at": taken_at, "kind": "words", "note": text}
    tmp_latest = folder / ".latest.json.tmp"
    tmp_latest.write_text(json.dumps(latest) + "\n")
    tmp_latest.chmod(0o600)
    tmp_latest.replace(folder / "latest.json")
    return latest


def is_photo(jpg: Path) -> bool:
    """True when the shot has a .json marker saying it's a camera photo."""
    try:
        return json.loads(jpg.with_suffix(".json").read_text()).get("kind") == "photo"
    except (OSError, ValueError, AttributeError):
        return False


def prune(folder: Path, keep: int = KEEP) -> None:
    """Keep the newest `keep` SCREENSHOTS. Photos are never deleted, so they
    don't count."""
    shots = sorted(p for p in folder.glob("*.jpg") if not is_photo(p))
    for old in shots[:-keep] if keep else shots:
        old.unlink(missing_ok=True)
        old.with_suffix(".txt").unlink(missing_ok=True)
        old.with_suffix(".json").unlink(missing_ok=True)


def save_shot(body: bytes, note: str, folder: Path = SHOTS_DIR, now: float | None = None,
              kind: str = "", lens: str = "", lens_used: str = "") -> dict:
    """Store one screenshot or photo (plus its note), update latest.json, prune.
    Raises ValueError for anything that isn't a JPEG/PNG. kind "photo" (with
    an optional lens from LENSES) writes the .json marker; anything else is a
    screenshot."""
    if not (body.startswith(JPEG_MAGIC) or body.startswith(PNG_MAGIC)):
        raise ValueError("body is not a JPEG or PNG image")
    now = time.time() if now is None else now
    folder.mkdir(parents=True, exist_ok=True)
    stem = new_stem(now)
    final = folder / f"{stem}.jpg"
    # Work in a temp folder beside the inbox, then rename, so nothing reading
    # the folder ever sees half a file.
    with tempfile.TemporaryDirectory(dir=folder, prefix=".incoming-") as tmp:
        raw = Path(tmp) / "raw"
        raw.write_bytes(body)
        out = Path(tmp) / "out.jpg"
        shrink_to_jpeg(raw, out)
        # Readable only by you: a screenshot can show anything.
        out.chmod(0o600)
        out.replace(final)
    note = note.strip()[:NOTE_MAX]
    if note:
        txt = final.with_suffix(".txt")
        txt.write_text(note + "\n")
        txt.chmod(0o600)
    meta = {}
    if kind == "photo":
        meta["kind"] = "photo"
        if lens in LENSES:
            meta["lens"] = lens
        if LENS_USED.fullmatch(lens_used):
            meta["lens_used"] = lens_used
        side = final.with_suffix(".json")
        side.write_text(json.dumps(meta) + "\n")
        side.chmod(0o600)
    taken_at = datetime.fromtimestamp(now).astimezone().isoformat(timespec="seconds")
    latest = {"file": final.name, "taken_at": taken_at, **meta}
    if note:
        latest["note"] = note
    tmp_latest = folder / ".latest.json.tmp"
    tmp_latest.write_text(json.dumps(latest) + "\n")
    tmp_latest.chmod(0o600)
    tmp_latest.replace(folder / "latest.json")
    prune(folder)
    return latest


class Handler(BaseHTTPRequestHandler):
    server_version = "botmonkey"
    token = ""  # set in main()
    timeout = 30  # a stalled phone upload can't hold a thread forever

    def _reply(self, code: int, text: str) -> None:
        data = (text + "\n").encode()
        self.send_response(code)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self) -> None:
        if self.path == "/health":
            self._reply(200, "ok")
        else:
            self._reply(404, "not found")

    def do_POST(self) -> None:
        if self.path == "/pair":
            self._pair()
            return
        if self.path != "/upload":
            self._reply(404, "not found")
            return
        # compare_digest takes the same time however much of the token
        # matches, so the token can't be guessed one character at a time.
        given = self.headers.get("X-Screens-Token", "")
        if not hmac.compare_digest(given.encode(), self.token.encode()):
            self._reply(403, "bad token")
            return
        ctype = (self.headers.get("Content-Type") or "").split(";")[0].strip().lower()
        kind = self.headers.get("X-Screens-Kind", "").strip().lower()
        if kind == "words":
            self._post_words()
            return
        if ctype not in ("image/jpeg", "image/png"):
            self._reply(415, "send image/jpeg or image/png")
            return
        try:
            length = int(self.headers.get("Content-Length", ""))
        except ValueError:
            self._reply(411, "Content-Length required")
            return
        if length <= 0 or length > MAX_BYTES:
            # Read (and drop) a moderately oversized body first: replying
            # mid-upload can make the HTTPS proxy report a vague 502 instead.
            if 0 < length <= 4 * MAX_BYTES:
                self.rfile.read(length)
            self._reply(413, "image must be under 8 MB")
            return
        body = self.rfile.read(length)
        # Headers are Latin-1 only, so the app percent-encodes the note.
        note = unquote(self.headers.get("X-Screens-Note", ""))
        try:
            latest = save_shot(
                body, note,
                kind=kind,
                lens=self.headers.get("X-Screens-Lens", "").strip().lower(),
                lens_used=self.headers.get("X-Screens-Lens-Used", "").strip(),
            )
        except ValueError as exc:
            self._reply(400, str(exc))
            return
        except (subprocess.SubprocessError, OSError) as exc:
            self.log_message("save failed: %s", exc)
            self._reply(500, "could not save the image")
            return
        self.log_message("saved %s (%d bytes in)", latest["file"], length)
        self._reply(200, json.dumps(latest))

    def _pair(self) -> None:
        try:
            length = int(self.headers.get("Content-Length", ""))
        except ValueError:
            self._reply(411, "Content-Length required")
            return
        if not 0 < length <= 100:
            self._reply(413, "not a code")
            return
        code = self.rfile.read(length).decode("utf-8", errors="replace").strip()
        if use_pair_code(code):
            self.log_message("a phone was connected")
            self._reply(200, self.token)
        else:
            self._reply(403, "That line was already used or is too old. Make a new one.")

    def _post_words(self) -> None:
        """Talk mode: just the words, as the UTF-8 body (no image)."""
        try:
            length = int(self.headers.get("Content-Length", ""))
        except ValueError:
            self._reply(411, "Content-Length required")
            return
        # 4,000 characters are at most 16 KB of UTF-8; allow a little more.
        if length <= 0 or length > 64 * 1024:
            if 0 < length <= MAX_BYTES:
                self.rfile.read(length)
            self._reply(413, "words must be under 64 KB")
            return
        text = self.rfile.read(length).decode("utf-8", errors="replace")
        try:
            latest = save_words(text)
        except ValueError as exc:
            self._reply(400, str(exc))
            return
        except OSError as exc:
            self.log_message("save failed: %s", exc)
            self._reply(500, "could not save the words")
            return
        self.log_message("saved %s (words, %d bytes in)", latest["file"], length)
        self._reply(200, json.dumps(latest))


def main() -> None:
    if sys.argv[1:2] == ["--pair"]:
        if len(sys.argv) != 3:
            raise SystemExit("Use it like this: python3 inbox.py --pair https://your-address")
        print(new_pair_line(sys.argv[2]))
        return
    Handler.token = load_token()
    SHOTS_DIR.mkdir(parents=True, exist_ok=True)
    SHOTS_DIR.chmod(0o700)
    httpd = ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
    print(f"BotMonkey inbox listening on 127.0.0.1:{PORT}, saving to {SHOTS_DIR}", flush=True)
    httpd.serve_forever()


if __name__ == "__main__":
    main()
