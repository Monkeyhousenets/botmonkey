// Pure logic with no Electron in it, so test/logic.test.js can drive it with a fake clock
// (like Markup.kt and Words.kt on the phone). The main process requires it; the bubble page loads
// it as a plain script (self.Logic).
(function (root, make) {
  if (typeof module === 'object' && module.exports) module.exports = make();
  else root.Logic = make();
})(typeof self !== 'undefined' ? self : this, function () {

/** One Hold time setting covers holding the bubble, picking a mark and snapping a shape (the phone's numbers). */
const HOLD_MIN_MS = 150;
const HOLD_MAX_MS = 1000;
const HOLD_DEFAULT_MS = 300;
/** A press that moves more than this many CSS px is a drag, not a tap or a hold (the phone's touch slop is 8 dp). */
const DRAG_SLOP = 8;
/** Claude's own image size: anything larger is shrunk by Claude anyway (and by the inbox) and just costs upload time. */
const LONG_SIDE = 1568;
const JPEG_QUALITY = 80;
/** The note limit, the same on the phone and in the inbox (server/inbox.py NOTE_MAX). */
const NOTE_MAX = 4000;

function clampHold(ms) {
  const n = Math.round(Number(ms));
  if (!Number.isFinite(n)) return HOLD_DEFAULT_MS;
  return Math.min(HOLD_MAX_MS, Math.max(HOLD_MIN_MS, n));
}

/** "0.30 s", as the demo's Hold time slider shows it. */
const holdLabel = ms => (ms / 1000).toFixed(2) + ' s';

/**
 * Tells a tap, a hold and a drag apart on the bubble. Feed it pointer events and clock ticks;
 * each call returns what happened ('drag-start', 'hold', 'tap') or null.
 *   - Moving more than DRAG_SLOP before the hold fires starts a drag (never a tap or a hold).
 *   - Staying put for the hold time fires 'hold' once, while the finger is still down
 *     (the phone opens the editor at that moment, not on release).
 *   - Lifting before the hold time, without a drag, is a 'tap'. Screenshot mode only on Windows,
 *     so there is no double tap and the tap fires right away (no 0.25 s wait as on the phone).
 */
class Press {
  constructor(holdMs = HOLD_DEFAULT_MS) { this.holdMs = clampHold(holdMs); this.reset(); }
  reset() { this.down = false; this.t0 = 0; this.x0 = 0; this.y0 = 0; this.dragging = false; this.held = false; }
  start(x, y, t) { this.reset(); this.down = true; this.t0 = t; this.x0 = x; this.y0 = y; return null; }
  move(x, y, t) {
    if (!this.down || this.held) return null;
    const hold = this.tick(t);
    if (hold) return hold;
    if (!this.dragging && Math.hypot(x - this.x0, y - this.y0) > DRAG_SLOP) { this.dragging = true; return 'drag-start'; }
    return null;
  }
  tick(t) {
    if (!this.down || this.dragging || this.held) return null;
    if (t - this.t0 >= this.holdMs) { this.held = true; return 'hold'; }
    return null;
  }
  end(t) {
    if (!this.down) return null;
    const hold = this.tick(t);
    const out = hold || (this.dragging || this.held ? null : 'tap');
    this.down = false;
    return out;
  }
}

/** Size to scale a w x h picture to so the long side is at most LONG_SIDE (never enlarges). */
function fitLongSide(w, h, longSide = LONG_SIDE) {
  const scale = longSide / Math.max(w, h);
  if (scale >= 1) return { width: w, height: h };
  return { width: Math.max(1, Math.round(w * scale)), height: Math.max(1, Math.round(h * scale)) };
}

/** The first NOTE_MAX characters (code points, as Python's note[:NOTE_MAX] counts them), tidied. */
function capNote(note) {
  return Array.from(String(note || '').trim()).slice(0, NOTE_MAX).join('');
}

/**
 * HTTP headers only carry plain ASCII, so the note is percent-encoded (the inbox unquotes it).
 * 4,000 characters encode to at most 48 KB, inside the inbox's 64 KB header line limit.
 */
const encodeNote = note => encodeURIComponent(capNote(note));

/** The upload request's headers, exactly as the phone sends them (see server/inbox.py). */
function uploadHeaders({ token, note = '', contentType = 'image/jpeg', length }) {
  const h = { 'Content-Type': contentType, 'X-Screens-Token': token };
  if (length != null) h['Content-Length'] = String(length);
  const n = capNote(note);
  if (n) h['X-Screens-Note'] = encodeNote(n);
  return h;
}

/** The inbox's upload address from the base URL in the private settings. */
const uploadUrl = base => String(base).replace(/\/+$/, '') + '/upload';

/** True when version a ("0.1.2") is newer than b. */
function isNewer(a, b) {
  const pa = String(a).split('.').map(n => parseInt(n, 10) || 0), pb = String(b).split('.').map(n => parseInt(n, 10) || 0);
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
    const d = (pa[i] || 0) - (pb[i] || 0);
    if (d) return d > 0;
  }
  return false;
}

/**
 * True when a BGRA (or RGBA) bitmap is black all over: what Windows hands back when it blocks a
 * capture (protected video, some secure screens). Samples about 40,000 pixels; any pixel brighter
 * than `level` in any channel means a real picture. Never send a black picture.
 */
function isBlack(buf, width, height, level = 6) {
  if (!buf || !buf.length || !width || !height) return true;
  const total = width * height, step = Math.max(1, Math.floor(total / 40000));
  for (let i = 0; i < total; i += step) {
    const o = i * 4;
    if (buf[o] > level || buf[o + 1] > level || buf[o + 2] > level) return false;
  }
  return true;
}

return {
  HOLD_MIN_MS, HOLD_MAX_MS, HOLD_DEFAULT_MS, DRAG_SLOP, LONG_SIDE, JPEG_QUALITY, NOTE_MAX,
  clampHold, holdLabel, Press, fitLongSide, capNote, encodeNote, uploadHeaders, uploadUrl, isNewer, isBlack,
};
});
