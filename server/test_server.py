"""From the repo root: python3 -m unittest server/test_server.py  (needs ffmpeg)"""

import json
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import inbox  # noqa: E402
import wait_for_shot  # noqa: E402

KEY = "a-made-up-key-that-is-long-enough-to-use"


class ServerTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.shots = self.root / "shots"
        self.done = self.root / "state" / "done"
        # The save functions take their folder as a default, so point those at the test folder.
        for f in (inbox.save_shot, inbox.save_words):
            old = f.__defaults__
            f.__defaults__ = (self.shots, *old[1:])
            self.addCleanup(setattr, f, "__defaults__", old)
        inbox.Handler.token = KEY
        inbox.Handler.log_message = lambda *a: None
        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), inbox.Handler)
        threading.Thread(target=self.httpd.serve_forever, daemon=True).start()
        self.addCleanup(self.httpd.server_close)
        self.addCleanup(self.httpd.shutdown)
        self.base = f"http://127.0.0.1:{self.httpd.server_port}"

    def picture(self, w=2000, h=1000):
        return subprocess.run(
            ["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", f"color=orange:s={w}x{h}",
             "-frames:v", "1", "-f", "image2pipe", "-c:v", "mjpeg", "-"],
            check=True, capture_output=True).stdout

    def post(self, body, key=KEY, ctype="image/jpeg", **headers):
        head = {"X-Screens-Token": key, "Content-Type": ctype}
        head.update({f"X-Screens-{k}": v for k, v in headers.items()})
        with urllib.request.urlopen(urllib.request.Request(self.base + "/upload", body, head)) as r:
            return json.loads(r.read())

    def pair(self, code):
        req = urllib.request.Request(self.base + "/pair", data=code.encode(), method="POST")
        try:
            with urllib.request.urlopen(req) as r:
                return r.status, r.read().decode().strip()
        except urllib.error.HTTPError as e:
            return e.code, e.read().decode().strip()

    def test_pairing(self):
        old = inbox.PAIR_FILE
        self.addCleanup(setattr, inbox, "PAIR_FILE", old)
        inbox.PAIR_FILE = self.root / "config" / "pair"
        self.assertEqual(self.pair("anything")[0], 403)  # no line was made yet
        line = inbox.new_pair_line("https://pc.example.ts.net/")
        self.assertRegex(line, r"^botmonkey://server/pc\.example\.ts\.net/[\w-]{20,}$")
        self.assertNotIn(KEY, line)
        self.assertEqual(inbox.PAIR_FILE.stat().st_mode & 0o777, 0o600)
        code = line.rsplit("/", 1)[1]
        status, text = self.pair("wrong-code")
        self.assertEqual(status, 403)
        self.assertNotIn(KEY, text)
        self.assertEqual(self.pair(code), (200, KEY))
        self.assertEqual(self.pair(code)[0], 403)  # only once
        late = inbox.new_pair_line("https://pc.example.ts.net", now=time.time() - 601)
        self.assertEqual(self.pair(late.rsplit("/", 1)[1])[0], 403)
        first = inbox.new_pair_line("https://pc.example.ts.net").rsplit("/", 1)[1]
        inbox.new_pair_line("https://pc.example.ts.net")
        self.assertEqual(self.pair(first)[0], 403)  # a newer line cancels it
        for bad in ("http://pc.example", "https://pc.example/path", "pc.example"):
            with self.assertRaises(SystemExit):
                inbox.new_pair_line(bad)

    def test_health(self):
        self.assertEqual(urllib.request.urlopen(self.base + "/health").read(), b"ok\n")

    def test_a_wrong_key_saves_nothing(self):
        with self.assertRaises(urllib.error.HTTPError) as e:
            self.post(self.picture(), key="wrong")
        self.assertEqual(e.exception.code, 403)
        self.assertFalse(self.shots.exists())

    def test_a_shot_with_words_is_saved_shrunk_and_private(self):
        got = self.post(self.picture(), Note="look%20here")
        jpg = self.shots / got["file"]
        size = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "stream=width,height", "-of", "csv=p=0", str(jpg)],
                              capture_output=True, text=True).stdout.strip()
        self.assertEqual(size, "1568,784")
        self.assertEqual(jpg.with_suffix(".txt").read_text(), "look here\n")
        self.assertEqual(jpg.stat().st_mode & 0o777, 0o600)

    def test_something_that_is_not_a_picture_is_refused(self):
        with self.assertRaises(urllib.error.HTTPError) as e:
            self.post(b"hello")
        self.assertEqual(e.exception.code, 400)

    def test_the_wait_ends_on_an_item_but_not_on_a_plain_tap(self):
        found = []
        t = threading.Thread(target=lambda: found.extend(wait_for_shot.wait(self.shots, self.done, 0.2, 0.05)), daemon=True)
        t.start()
        self.post(self.picture())  # a plain tap
        time.sleep(0.6)
        self.assertTrue(t.is_alive())
        self.post("make it bigger".encode(), ctype="text/plain", Kind="words")
        t.join(5)
        self.assertEqual([i["kind"] for i in found], ["screenshot", "words"])
        self.assertTrue(found[0]["plain_tap"])
        self.assertEqual(found[1]["words"], "make it bigger")

    def test_handled_items_are_not_listed_again(self):
        self.post(self.picture(), Note="one")
        time.sleep(0.01)
        self.post(self.picture(), Note="two", Kind="photo", Lens="1x")
        one, two = wait_for_shot.waiting(self.shots, "")
        self.assertEqual((one["words"], two["kind"]), ("one", "photo"))
        wait_for_shot.mark_done(one["stamp"], self.done)
        left = wait_for_shot.waiting(self.shots, wait_for_shot.done_until(self.done))
        self.assertEqual([i["words"] for i in left], ["two"])
        wait_for_shot.mark_done(two["stamp"], self.done)
        wait_for_shot.mark_done(one["stamp"], self.done)  # an older mark never brings items back
        self.assertEqual(wait_for_shot.waiting(self.shots, wait_for_shot.done_until(self.done)), [])


if __name__ == "__main__":
    unittest.main()
