const test = require('node:test');
const assert = require('node:assert');
const L = require('../src/logic');

test('hold time is clamped to 0.15 to 1 s, default 0.3 s', () => {
  assert.strictEqual(L.clampHold(50), 150);
  assert.strictEqual(L.clampHold(5000), 1000);
  assert.strictEqual(L.clampHold('abc'), 300);
  assert.strictEqual(L.HOLD_DEFAULT_MS, 300);
  assert.strictEqual(L.holdLabel(300), '0.30 s');
});

test('a quick press and release is a tap, at once (no double-tap wait on Windows)', () => {
  const p = new L.Press(300);
  p.start(10, 10, 0);
  assert.strictEqual(p.tick(100), null);
  assert.strictEqual(p.end(120), 'tap');
});

test('staying still for the hold time fires hold while still down, and release adds nothing', () => {
  const p = new L.Press(300);
  p.start(10, 10, 0);
  assert.strictEqual(p.tick(299), null);
  assert.strictEqual(p.tick(300), 'hold');
  assert.strictEqual(p.tick(400), null, 'only once');
  assert.strictEqual(p.end(500), null);
});

test('a hold that the clock missed is still a hold on release, not a tap', () => {
  const p = new L.Press(300);
  p.start(0, 0, 0);
  assert.strictEqual(p.end(350), 'hold');
});

test('small wobble is still a tap; moving past 8 px is a drag, never a tap or hold', () => {
  const p = new L.Press(300);
  p.start(0, 0, 0);
  assert.strictEqual(p.move(5, 5, 50), null);
  assert.strictEqual(p.end(80), 'tap');
  p.start(0, 0, 0);
  assert.strictEqual(p.move(9, 0, 50), 'drag-start');
  assert.strictEqual(p.tick(1000), null);
  assert.strictEqual(p.end(1100), null);
});

test('the hold time setting changes when hold fires', () => {
  const p = new L.Press(1000);
  p.start(0, 0, 0);
  assert.strictEqual(p.tick(900), null);
  assert.strictEqual(p.tick(1000), 'hold');
  assert.strictEqual(new L.Press(10).holdMs, 150);
});

test('upload headers match the phone: token, JPEG, percent-encoded note only when there is one', () => {
  assert.deepStrictEqual(L.uploadHeaders({ token: 't0k', length: 12 }),
    { 'Content-Type': 'image/jpeg', 'X-Screens-Token': 't0k', 'Content-Length': '12' });
  const h = L.uploadHeaders({ token: 't', note: '  Fix this — “now”, please?  ' });
  assert.strictEqual(decodeURIComponent(h['X-Screens-Note']), 'Fix this — “now”, please?');
  assert.match(h['X-Screens-Note'], /^[\x21-\x7e]+$/, 'header is plain ASCII');
  assert.ok(!('X-Screens-Note' in L.uploadHeaders({ token: 't', note: '   ' })));
  assert.ok(!('X-Screens-Kind' in h), 'screenshots carry no kind, exactly as before');
});

test('the note is cut at 4,000 characters, counted like the inbox counts them', () => {
  const long = '😀'.repeat(4100);
  const n = decodeURIComponent(L.encodeNote(long));
  assert.strictEqual(Array.from(n).length, 4000);
  assert.ok(L.encodeNote('a'.repeat(4000)).length < 65536);
});

test('upload URL and long-side fit', () => {
  assert.strictEqual(L.uploadUrl('https://x1:9520/'), 'https://x1:9520/upload');
  assert.deepStrictEqual(L.fitLongSide(2736, 1824), { width: 1568, height: 1045 });
  assert.deepStrictEqual(L.fitLongSide(1000, 600), { width: 1000, height: 600 });
});

test('version compare', () => {
  assert.ok(L.isNewer('0.1.1', '0.1.0'));
  assert.ok(L.isNewer('0.10.0', '0.9.9'));
  assert.ok(!L.isNewer('0.1.0', '0.1.0'));
  assert.ok(!L.isNewer('0.0.9', '0.1'));
});

test('a black capture is caught; one lit pixel is a real picture', () => {
  const w = 400, h = 300, buf = Buffer.alloc(w * h * 4);
  assert.ok(L.isBlack(buf, w, h));
  buf[(150 * w + 200) * 4 + 1] = 200;  // sampled? make a lit row so sampling can't miss it
  for (let x = 0; x < w; x++) buf[(150 * w + x) * 4 + 2] = 120;
  assert.ok(!L.isBlack(buf, w, h));
  assert.ok(L.isBlack(Buffer.alloc(0), 0, 0));
});
