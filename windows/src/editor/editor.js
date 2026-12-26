// The markup editor: the approved demo's script (the design demo), carried over nearly line
// for line. Pointer events give a pen, a finger and a mouse the same path.
// What changed from the demo, and why:
//   - Line widths are measured against the phone's 411.4 dp screen width (WR) instead of the window's
//     width. The demo's "0.003 + size/100 x 0.04 of the screen width" on a 1368 px wide screen would
//     draw lines three times as thick as on the phone; with WR a size-15 pen is the same 3.7 px as on
//     the phone (the phone app does the same in dp). Shapes, hit tests and snapping still use real px.
//   - No seeded marks, no "what the editor keeps" list, no option mocks: the screenshot comes from
//     the bubble.
//   - The pens are the look-alike vectors in penart.js, never Samsung's crops.
//   - ✕ throws the shot away and closes (as on the phone), Send flattens and uploads.
//   - The sheet moved to the top sits 80 px down (the demo's 9% of the phone's 891 dp).
//   - Ctrl+Z / Ctrl+Y undo and redo, Esc closes the sheet or drops the pick (a computer has a keyboard).
{
const mb = window.mb || demoBridge();
let HOLD = 300; // hold time in ms: the app's one Hold time setting
const WR = 411.4; // the phone editor's width in dp: line widths are sized against it
const THIN = 0.009;
const INKS = [['Red','#e5383b'],['Yellow','#f5d000'],['Teal','#2ad4c0'],['Sky','#4aa3f0'],['Blue','#2b7bd6'],['Purple','#8b3cf0'],['Orange','#d97757'],['Black','#16191c'],['White','#ffffff']];
const PENS = [['pen','Pen'],['highlighter','Highlighter'],['eraser','Eraser']];
const TY = o => o.type === 'highlighter' || o.type === 'hl' ? 'highlighter' : o.type === 'eraser' ? 'eraser' : 'pen';
const wOf = z => 0.003 + z / 100 * 0.04, zOf = w => Math.max(1, Math.round((w - 0.003) / 0.04 * 100));
const ink = { pen: { type: 'pen', color: '#2b7bd6', w: THIN }, arrow: { type: 'pen', color: '#2b7bd6', w: THIN } };
// each pen keeps its own size: switching pens brings back the size last set on that pen
const SIZES = { pen: THIN, highlighter: wOf(40), eraser: wOf(25) };
let objs = [], undoS = [], redoS = [], tool = 'pen', picked = null, nextN = 1;
function add(o) { o.n = nextN++; objs.push(o); return o; }
const NAMES = { pen: 'Scribble', arrow: 'Arrow', ring: 'Circle', rect: 'Box', line: 'Line' };
const cv = document.getElementById('cv'), ctx = cv.getContext('2d'), scr = document.getElementById('scr');
const chip = document.getElementById('chip'), hold = document.getElementById('hold'), toast = document.getElementById('toast');
let W = 1, H = 1, shot = null;
function size() { const r = scr.getBoundingClientRect(), d = devicePixelRatio || 1; W = r.width; H = r.height; cv.width = Math.round(W * d); cv.height = Math.round(H * d); ctx.setTransform(cv.width / W, 0, 0, cv.height / H, 0, 0); draw(); }
function poly(o) {
  if (o.kind === 'pen') return o.pts;
  if (o.kind === 'arrow' || o.kind === 'line') return [o.a, o.b];
  if (o.kind === 'rect') { const [x0, y0] = o.a, [x1, y1] = o.b; return [[x0, y0], [x1, y0], [x1, y1], [x0, y1], [x0, y0]]; }
  const cx = (o.a[0] + o.b[0]) / 2, cy = (o.a[1] + o.b[1]) / 2, rx = Math.abs(o.b[0] - o.a[0]) / 2, ry = Math.abs(o.b[1] - o.a[1]) / 2, r = [];
  for (let i = 0; i <= 48; i++) { const t = i / 48 * Math.PI * 2; r.push([cx + rx * Math.cos(t), cy + ry * Math.sin(t)]); } return r;
}
function bbox(o) { let x0 = 9, y0 = 9, x1 = -9, y1 = -9; for (const [x, y] of poly(o)) { x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y); } return [x0, y0, x1, y1]; }
function drawObj(o) {
  const ty = TY(o), base = o.w * WR, lw = base * (ty === 'highlighter' ? 2.5 : 1);
  const pts = poly(o).map(([x, y]) => [x * W, y * H]);
  const path = () => { ctx.beginPath(); pts.forEach(([x, y], i) => i ? ctx.lineTo(x, y) : ctx.moveTo(x, y));
    if (o.kind === 'arrow') { const [a, b] = pts, an = Math.atan2(b[1] - a[1], b[0] - a[0]), L = Math.max(12, lw * 4);
      ctx.moveTo(b[0] - L * Math.cos(an - 0.5), b[1] - L * Math.sin(an - 0.5)); ctx.lineTo(b[0], b[1]); ctx.lineTo(b[0] - L * Math.cos(an + 0.5), b[1] - L * Math.sin(an + 0.5)); }
    ctx.stroke(); };
  ctx.save(); ctx.strokeStyle = o.color; ctx.lineJoin = 'round'; ctx.lineCap = 'round'; ctx.lineWidth = lw;
  if (o.color === '#ffffff') { ctx.shadowColor = '#0008'; ctx.shadowBlur = 3; }
  if (ty === 'highlighter') { ctx.globalAlpha = 0.38; ctx.lineCap = 'square'; }
  path();
  ctx.restore();
}
function draw() {
  ctx.clearRect(0, 0, W, H); objs.forEach(drawObj);
  if (picked) { const [x0, y0, x1, y1] = bbox(picked), pad = 10, X0 = x0 * W - pad, Y0 = y0 * H - pad, X1 = x1 * W + pad, Y1 = y1 * H + pad;
    for (const [c, wd] of [['#fff', 4], ['#16191c', 2]]) { ctx.strokeStyle = c; ctx.lineWidth = wd; ctx.setLineDash([7, 5]); ctx.strokeRect(X0, Y0, X1 - X0, Y1 - Y0); }
    ctx.setLineDash([]); for (const [x, y] of [[X0, Y0], [X1, Y0], [X0, Y1], [X1, Y1]]) { ctx.fillStyle = '#fff'; ctx.fillRect(x - 5, y - 5, 10, 10); ctx.strokeStyle = '#16191c'; ctx.lineWidth = 2; ctx.strokeRect(x - 5, y - 5, 10, 10); } }
  placeChip(); btns();
}
function btns() { document.getElementById('undo').disabled = !undoS.length; document.getElementById('redo').disabled = !redoS.length; }
const snap = () => JSON.stringify({ objs, nextN });
function push() { undoS.push(snap()); redoS = []; }
function restore(s) { const d = JSON.parse(s); objs = d.objs; nextN = d.nextN; picked = null; draw(); }
function dseg(p, a, b) { const dx = b[0] - a[0], dy = b[1] - a[1], l = dx * dx + dy * dy; let t = l ? ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / l : 0; t = Math.max(0, Math.min(1, t)); return Math.hypot((a[0] + t * dx - p[0]) * W, (a[1] + t * dy - p[1]) * H); }
function hits(p) { const r = []; for (let i = objs.length - 1; i >= 0; i--) { const o = objs[i], pl = poly(o); let d = 1e9; for (let j = 1; j < pl.length; j++) d = Math.min(d, dseg(p, pl[j - 1], pl[j])); if (pl.length === 1) d = dseg(p, pl[0], pl[0]); if (d <= o.w * WR / 2 + 12) r.push(o); } return r; }
function inBox(p, o) { const [x0, y0, x1, y1] = bbox(o), pad = 14 / W; return p[0] > x0 - pad && p[0] < x1 + pad && p[1] > y0 - pad * W / H && p[1] < y1 + pad * W / H; }
function placeChip() {
  if (!picked || document.getElementById('sheet')?.classList.contains('on')) { chip.style.display = 'none'; return; }
  chip.innerHTML = `<button class="st" id="cs"><i style="background:${picked.color}"></i>Style</button><button class="del" id="cd"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2.4"><path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"/></svg>Delete</button>`;
  chip.style.display = 'flex';
  const [x0, y0, x1, y1] = bbox(picked), cw = chip.offsetWidth, ch = chip.offsetHeight;
  let x = ((x0 + x1) / 2) * W - cw / 2, y = y0 * H - ch - 18; if (y < 50) y = y1 * H + 18; if (y + ch > H - 60) y = Math.max(50, y0 * H - ch - 18);
  chip.style.left = Math.max(4, Math.min(W - cw - 4, x)) + 'px'; chip.style.top = y + 'px';
}
chip.addEventListener('pointerdown', e => e.stopPropagation());
chip.addEventListener('click', e => { const b = e.target.closest('button'); if (!b || !picked) return; push(); const i = objs.indexOf(picked);
  if (b.id === 'cs') { undoS.pop(); openSheet(picked); return; } if (b.id === 'cd') { objs.splice(i, 1); picked = null; closeSheet(); } draw(); });
// pointer logic
let snapA, snapB, still = null, mode = 'none', start, last, cur, timer, hitList = [], pend = null;
const norm = e => { const r = cv.getBoundingClientRect(); return [(e.clientX - r.left) / r.width, (e.clientY - r.top) / r.height]; };
const far = (a, b) => Math.hypot((a[0] - b[0]) * W, (a[1] - b[1]) * H) > (pen ? 4 : 8);
// Writing (hold circles kept coming off the stylus while writing next to other marks): after a small
// stroke, a touch within a second must rest 0.4 s longer to pick or snap, and the ring grows only over the last part
// of a hold. The pen draws after 4 px instead of 8, so small letters count. Same numbers as the phone's Markup.kt.
const LETTER = 80, WRITING_MS = 1000, HOLD_EXTRA = 400;
let writing = false, writingEnds, ringTimer, pen = false;
const restMs = () => HOLD + (writing ? HOLD_EXTRA : 0), ringMs = () => Math.max(100, HOLD - 150);
function showRing(p) { hold.style.left = p[0] * W + 'px'; hold.style.top = p[1] * H + 'px'; hold.style.animationDuration = ringMs() + 'ms'; hold.classList.remove('on'); void hold.offsetWidth; hold.classList.add('on'); }
function disarm() { clearTimeout(timer); clearTimeout(ringTimer); }
function strokeEnded(o) { const pl = poly(o), xs = pl.map(q => q[0] * W), ys = pl.map(q => q[1] * H);
  writing = Math.max(Math.max(...xs) - Math.min(...xs), Math.max(...ys) - Math.min(...ys)) <= LETTER; }
cv.addEventListener('pointerdown', e => {
  if (!e.isPrimary || mode !== 'none') return; // a second finger never starts a second mark
  if (sheet.classList.contains('on')) closeSheet(); // the same touch closes the sheet and starts drawing
  cv.setPointerCapture(e.pointerId); const p = norm(e); start = last = cur = p; pen = e.pointerType === 'pen'; clearTimeout(writingEnds);
  if (picked && inBox(p, picked) && !e.button) { mode = 'movewait'; hitList = hits(p); armHold(p); return; }
  hitList = hits(p); mode = 'maybe'; if (hitList.length) armHold(p);
});
function armHold(p) { disarm(); ringTimer = setTimeout(() => { if (!far(start, cur)) showRing(p); }, restMs() - ringMs());
  timer = setTimeout(() => { hold.classList.remove('on'); if (far(start, cur)) return;
    // hold again on the same spot moves the pick to the mark below
    let t = hitList[0]; if (picked && hitList.includes(picked)) { const k = hitList.indexOf(picked); t = hitList[(k + 1) % hitList.length]; }
    if (t) { picked = t; mode = 'picked'; draw(); } }, restMs()); }
cv.addEventListener('pointermove', e => {
  if (!e.isPrimary || mode === 'none' || mode === 'picked') return;
  // a pen and a touch screen send many points per frame: use them all, so curves stay smooth
  const evs = e.getCoalescedEvents ? e.getCoalescedEvents() : [];
  (evs.length ? evs : [e]).forEach(move);
});
function move(e) {
  if (mode === 'none' || mode === 'picked') return; const p = norm(e); cur = p;
  if (mode === 'movewait' && far(start, p)) { disarm(); hold.classList.remove('on'); push(); mode = 'move'; }
  if (mode === 'move') { const dx = p[0] - last[0], dy = p[1] - last[1], m = q => [q[0] + dx, q[1] + dy];
    if (picked.kind === 'pen') picked.pts = picked.pts.map(m); else { picked.a = m(picked.a); picked.b = m(picked.b); } last = p; draw(); return; }
  if (mode === 'maybe' && far(start, p) && tool === 'pen' && ink.pen.type === 'eraser') { disarm(); hold.classList.remove('on'); picked = null; push(); mode = 'erase'; }
  if (mode === 'erase') { const r = ink.pen.w * WR * 1.5 + 6;
    objs = objs.filter(o => { const pl = poly(o); for (let j = 1; j < pl.length; j++) if (dseg(p, pl[j - 1], pl[j]) <= r + o.w * WR / 2) return false; return true; });
    draw(); eraserDot(p, r); return; }
  if (mode === 'maybe' && far(start, p)) { disarm(); hold.classList.remove('on'); picked = null; push(); mode = 'draw';
    const k = ink[tool]; pend = add(tool === 'pen' ? { kind: 'pen', pts: [start, p], color: k.color, w: k.w, type: k.type } : { kind: tool, a: start, b: p, color: k.color, w: k.w, type: k.type }); }
  if (mode === 'draw' && pend.kind !== 'pen') { pend.b = p; draw(); }
  if (mode === 'draw' && pend.kind === 'pen') { pend.pts.push(p); draw();
    // any real movement (more than ~2 px since the last sample) restarts the snap wait, so the ring never shows mid-scribble
    if (!still || Math.hypot((p[0] - still[0]) * W, (p[1] - still[1]) * H) > 2) { still = p; clearTimeout(snapA); clearTimeout(snapB); hold.classList.remove('on');
      snapA = setTimeout(() => showRing(p), restMs() - ringMs());
      snapB = setTimeout(() => { hold.classList.remove('on'); hold.style.animationDuration = ''; if (mode !== 'draw') return; const sh = shape(pend.pts);
        const hd = !sh || sh.kind === 'line' ? head(pend) : null;
        if (hd) { objs.splice(objs.indexOf(pend), 1); nextN--; mode = 'none'; draw(); say('Snapped to arrow'); return; }
        if (!sh) { say('Not a shape, kept as drawn'); return; }
        Object.assign(pend, sh); delete pend.pts; mode = 'none'; draw(); say('Snapped to ' + NAMES[sh.kind].toLowerCase()); }, restMs()); } }
}
function end(e) { if (e && !e.isPrimary) return; disarm(); clearTimeout(snapA); clearTimeout(snapB); still = null; hold.style.animationDuration = ''; hold.classList.remove('on');
  if (mode === 'maybe' || mode === 'movewait') { if (!hitList.length) { picked = null; draw(); } else if (mode === 'maybe' && !picked && !writing) say('Hold on a mark to pick it'); }
  if (mode === 'draw' && pend) strokeEnded(pend);
  if (writing) writingEnds = setTimeout(() => { writing = false; }, WRITING_MS);
  if (mode === 'erase') draw(); mode = 'none'; pend = null; }
cv.addEventListener('pointerup', end); cv.addEventListener('pointercancel', end);
// no right-click menu or pen press-and-hold menu over the picture
addEventListener('contextmenu', e => e.preventDefault());
// hold at the end of a stroke: guess the shape it was meant to be
function shape(pts) {
  const q = pts.map(([x, y]) => [x * W, y * H]); if (q.length < 6) return null;
  const D = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1]); let len = 0; for (let i = 1; i < q.length; i++) len += D(q[i - 1], q[i]);
  if (len < 30) return null;
  const U = ([x, y]) => [x / W, y / H];
  if (D(q[0], q[q.length - 1]) > len * 0.22) {
    // open stroke. An arrow is a straight shaft plus a small hook at the point end.
    // The hook can come last (drawn tail first) or first (drawn from the top, like a 7).
    const off = (a, b, pts) => Math.max(...pts.map(p => Math.abs((b[0] - a[0]) * (a[1] - p[1]) - (a[0] - p[0]) * (b[1] - a[1])) / (D(a, b) || 1)));
    const tryArrow = (pts) => { // pts runs tail -> tip -> hook
      let k = 0; pts.forEach((p, i) => { if (D(pts[0], p) > D(pts[0], pts[k])) k = i; });
      const main = D(pts[0], pts[k]), hook = pts.slice(k), hl = hook.length > 1 ? hook.reduce((s, p, i) => i ? s + D(hook[i - 1], p) : 0, 0) : 0;
      if (off(pts[0], pts[k], pts.slice(0, k + 1)) > main * 0.12) return null;
      if (hl < Math.max(6, main * 0.035) || hl > main * 0.75) return null;
      // the hook must swing out sideways or back toward the tail, not just keep going along the shaft
      const tip = pts[k], end = pts[pts.length - 1], side = off(pts[0], tip, [end]);
      const back = ((end[0] - tip[0]) * (pts[0][0] - tip[0]) + (end[1] - tip[1]) * (pts[0][1] - tip[1])) / ((D(end, tip) * main) || 1);
      if (side < 4 && back < 0.3) return null;
      return { kind: 'arrow', a: U(pts[0]), b: U(tip) };
    };
    const straight = off(q[0], q[q.length - 1], q) < D(q[0], q[q.length - 1]) * 0.12;
    const ar = tryArrow(q) || tryArrow([...q].reverse()); if (ar) return ar;
    if (!straight) return null;
    return { kind: 'line', a: U(q[0]), b: U(q[q.length - 1]) };
  }
  // closed stroke: box or oval, whichever fits closer
  let x0 = 1e9, y0 = 1e9, x1 = -1e9, y1 = -1e9; q.forEach(([x, y]) => { x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y); });
  const cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, rx = (x1 - x0) / 2 || 1, ry = (y1 - y0) / 2 || 1, sc = Math.min(rx, ry);
  let eR = 0, eE = 0; q.forEach(([x, y]) => { eR += Math.min(Math.abs(x - x0), Math.abs(x - x1), Math.abs(y - y0), Math.abs(y - y1));
    const r = Math.hypot((x - cx) / rx, (y - cy) / ry); eE += Math.abs(r - 1) * sc; });
  eR /= q.length; eE /= q.length; if (Math.min(eR, eE) > sc * 0.25) return null;
  return { kind: eR < eE ? 'rect' : 'ring', a: U([x0, y0]), b: U([x1, y1]) };
}
// a short caret drawn at the end of the mark before it turns that mark into an arrow
function head(o) {
  const i = objs.indexOf(o), prev = objs[i - 1]; if (!prev || !['pen', 'line', 'arrow'].includes(prev.kind)) return null;
  const q = o.pts.map(([x, y]) => [x * W, y * H]), D = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1]);
  const a = q[0], b = q[q.length - 1]; let k = 0, best = -1;
  q.forEach((p, j) => { const d = Math.abs((b[0] - a[0]) * (a[1] - p[1]) - (a[0] - p[0]) * (b[1] - a[1])) / (D(a, b) || 1); if (d > best) { best = d; k = j; } });
  const apex = q[k]; const pl = prev.kind === 'pen' ? prev.pts : [prev.a, prev.b];
  const e0 = [pl[0][0] * W, pl[0][1] * H], e1 = [pl[pl.length - 1][0] * W, pl[pl.length - 1][1] * H];
  const size = Math.max(D(a, apex), D(b, apex)); if (size > Math.max(D(e0, e1) * 0.6, 20)) return null;
  let tip, tail; if (D(apex, e1) <= D(apex, e0)) { tip = e1; tail = e0; } else { tip = e0; tail = e1; }
  if (D(apex, tip) > Math.max(28, size)) return null;
  const U = ([x, y]) => [x / W, y / H]; prev.kind = 'arrow'; prev.a = U(tail); prev.b = U(tip); delete prev.pts; return true;
}
// the eraser's dashed circle under the finger (drawn after the marks, so it really shows)
function eraserDot(p, r) { ctx.save(); ctx.strokeStyle = '#16191c'; ctx.lineWidth = 2; ctx.setLineDash([4, 3]); ctx.beginPath(); ctx.arc(p[0] * W, p[1] * H, r, 0, 7); ctx.stroke(); ctx.restore(); }
function say(t, ms = 1400) { toast.textContent = t; toast.classList.add('on'); clearTimeout(say.t); say.t = setTimeout(() => toast.classList.remove('on'), ms); }
const tools = ['pen', 'arrow'];
tools.forEach(t => document.getElementById('t-' + t).addEventListener('click', () => {
  if (tool === t) { sheet.classList.contains('on') && target === ink[t] ? closeSheet() : openSheet(ink[t], t); return; }
  tool = t; closeSheet(); tools.forEach(u => document.getElementById('t-' + u).setAttribute('aria-pressed', u === t)); }));
// the pen sheet: one sheet styles either the next strokes (a tool's ink) or one picked mark
const sheet = document.getElementById('sheet'); let target = null, pushed = false;
const XSVG = '<svg viewBox="0 0 12 12"><path d="M1.5 1.5l9 9M10.5 1.5l-9 9" stroke="#222" stroke-width="1.8" stroke-linecap="round"/></svg>';
function sheetHTML() { const o = target, z = zOf(o.w), lbl = target === ink.pen ? 'Pen' : target === ink.arrow ? 'Arrow' : 'Mark ' + ('①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⑮⑯⑰⑱⑲⑳'[o.n - 1] || o.n);
 sheet.innerHTML = `<div class="grab" id="grab"></div><div class="hd"><span>${lbl}</span><button class="close" id="sx" aria-label="Close">${XSVG}</button></div>
 <div class="pens"><svg class="pv" id="pv"></svg>${PENS.filter(([id]) => id !== 'eraser' || o === ink.pen).map(([id, n]) => `<button data-p="${id}" aria-pressed="${TY(o) === id}" aria-label="${n}" title="${n}">${PenArt[id]}</button>`).join('')}</div>
 <div class="sz"><button id="zm" aria-label="Smaller">−</button><input id="zr" type="range" min="1" max="100" value="${z}" aria-label="Size"><output id="zo">${z}</output><button id="zp" aria-label="Bigger">+</button></div>
 ${TY(o) === 'eraser' ? '<p style="margin:0;font:13px Inter;color:#555;text-align:center">Swipe over a mark to erase the whole mark.</p>' : ''}<div class="cols" style="${TY(o) === 'eraser' ? 'display:none' : ''}">${INKS.map(([n, c]) => `<button data-c="${c}" style="background:${c}" aria-label="${n}" title="${n}" aria-pressed="${o.color === c}">${o.color === c ? `<svg viewBox="0 0 16 16"><path d="M3 8l3 3 7-7" fill="none" stroke="${['#ffffff', '#f5d000', '#2ad4c0'].includes(c) ? '#16191c' : '#fff'}" stroke-width="2.6"/></svg>` : ''}</button>`).join('')}</div>`; }
// the scribble coming out of the chosen pen's tip shows the real color, size and look
function preview() { const pv = document.getElementById('pv'); if (!pv || !target) return; const o = target, ty = TY(o);
  const b = sheet.querySelector('.pens [aria-pressed=true]'); if (!b) { pv.innerHTML = ''; return; }
  const pr = pv.getBoundingClientRect(), br = b.getBoundingClientRect(), tip = { pen: [0.504, 0.034], highlighter: [0.567, 0.042] }[ty] || [0.5, 0.03], x = br.left - pr.left + br.width * tip[0], y = br.top - pr.top + br.height * tip[1];
  const lw = o.w * WR * (ty === 'highlighter' ? 2.5 : 1);
  if (ty === 'eraser') { const r = o.w * WR * 1.5 + 6; pv.innerHTML = `<circle cx="${x + r + 6}" cy="${Math.max(r + 2, y - r)}" r="${r}" fill="none" stroke="#16191c" stroke-width="2" stroke-dasharray="4 3"/>`; return; }
  const d = `M${x} ${y}c6 -14 20 -18 22 -8s-8 12 2 12 18 -18 26 -16`;
  pv.innerHTML = `<path d="${d}" fill="none" stroke="${o.color}" stroke-width="${lw}" stroke-linecap="${ty === 'highlighter' ? 'square' : 'round'}" stroke-linejoin="round" opacity="${ty === 'highlighter' ? 0.45 : 1}"${o.color === '#ffffff' ? ' style="filter:drop-shadow(0 0 1px #0009)"' : ''}/>`; }
function openSheet(o) { target = o; pushed = false; sheetHTML();
  // never cover the mark being styled: a mark low on the screen gets the sheet at the top
  const low = o.n && (bbox(o)[1] + bbox(o)[3]) / 2 > 0.45; sheet.style.top = low ? '80px' : ''; sheet.style.bottom = low ? 'auto' : '';
  sheet.classList.add('on'); placeChip();
  // the pen lifts with a .15 s transition: draw the scribble where the tip ends up
  preview(); setTimeout(preview, 170); }
function closeSheet() { sheet.classList.remove('on'); target = null; placeChip(); }
function edit(fn) { if (!target) return; if (target !== ink.pen && target !== ink.arrow && !pushed) { push(); pushed = true; } fn(target); dots(); draw(); }
sheet.addEventListener('pointerdown', e => e.stopPropagation());
sheet.addEventListener('click', e => { const b = e.target.closest('button'); if (!b) return;
  if (b.id === 'sx') return closeSheet();
  if (b.dataset.p) edit(o => { o.type = b.dataset.p; o.w = SIZES[TY(o)] ?? o.w; }); else if (b.dataset.c) edit(o => o.color = b.dataset.c);
  else if (b.id === 'zm' || b.id === 'zp') edit(o => { o.w = wOf(Math.max(1, Math.min(100, zOf(o.w) + (b.id === 'zp' ? 5 : -5)))); SIZES[TY(o)] = o.w; });
  sheetHTML(); preview(); setTimeout(preview, 170); });
sheet.addEventListener('input', e => { if (e.target.id === 'zr') { const z = +e.target.value; edit(o => { o.w = wOf(z); SIZES[TY(o)] = o.w; }); sheet.querySelector('#zo').textContent = z; preview(); } });
// drag the grab handle down to close
let gy = null; sheet.addEventListener('pointerdown', e => { if (e.target.id === 'grab' || e.target.closest('.hd') && !e.target.closest('button')) gy = e.clientY; });
addEventListener('pointerup', e => { if (gy !== null && e.clientY - gy > 30) closeSheet(); gy = null; });
function dots() { tools.forEach(t => { const d = document.getElementById('d-' + t); d.style.background = ink[t].color; }); }
dots();
const undo = () => { if (!undoS.length) return; redoS.push(snap()); restore(undoS.pop()); };
const redo = () => { if (!redoS.length) return; undoS.push(snap()); restore(redoS.pop()); };
document.getElementById('undo').onclick = undo;
document.getElementById('redo').onclick = redo;
addEventListener('keydown', e => {
  if (e.target.closest && e.target.closest('textarea')) return;
  const k = e.key.toLowerCase();
  if (e.ctrlKey && k === 'z' && !e.shiftKey) { e.preventDefault(); undo(); }
  else if (e.ctrlKey && (k === 'y' || (k === 'z' && e.shiftKey))) { e.preventDefault(); redo(); }
  else if (k === 'escape') { if (sheet.classList.contains('on')) closeSheet(); else if (picked) { picked = null; draw(); } }
});
// ✕ throws the shot and the words away and closes; nothing is sent
document.getElementById('clear').onclick = () => { window.Voice && Voice.discard(); mb.discard(); };
// Send: stop listening, wait for the last phrase, then one upload with the picture and the words
const sendBtn = document.getElementById('send');
let sending = false;
sendBtn.onclick = async () => {
  if (sending || !shot) return;
  sending = true; sendBtn.setAttribute('aria-busy', 'true');
  try {
    const note = window.Voice ? await Voice.finish(t => say(t, 60000)) : '';
    picked = null; closeSheet(); draw();
    const jpeg = await flatten();
    say(await mb.sending(), 60000);
    const r = await mb.send(jpeg, note);
    if (r && r.ok) { say('Sent'); return; }   // main closes the editor
    say((r && r.message) || "The screenshot didn't go through. Your marks and words are kept. Tap Send to try again.", 6000);
  } catch (err) {
    say("Something went wrong while sending. Your marks and words are kept. Tap Send to try again.", 6000);
  } finally { sending = false; sendBtn.removeAttribute('aria-busy'); }
};
// the screenshot at its full size with the marks drawn in at the same scale
async function flatten() {
  const c = document.createElement('canvas'); c.width = shot.naturalWidth; c.height = shot.naturalHeight;
  const g = c.getContext('2d'); g.drawImage(shot, 0, 0); g.imageSmoothingQuality = 'high'; g.drawImage(cv, 0, 0, c.width, c.height);
  const blob = await new Promise(r => c.toBlob(r, 'image/jpeg', 0.92));
  return new Uint8Array(await blob.arrayBuffer());
}
mb.onShot(s => {
  HOLD = s.hold || HOLD;
  const img = new Image();
  img.onload = () => { shot = img; scr.style.backgroundImage = `url("${s.url}")`; size(); mb.ready && mb.ready(); };
  img.src = s.url;
});
new ResizeObserver(size).observe(scr);
// for the headless screenshots (tools/render-shots.js): poke the editor into a state
window.__editor = { get objs() { return objs; }, set objs(v) { objs = []; nextN = 1; v.forEach(add); draw(); }, pick(i) { picked = objs[i]; draw(); }, openSheet: t => openSheet(t === 'pick' ? picked : ink[t]), ink, setTool: t => document.getElementById('t-' + t).click(), say, eraserDot: (p, r) => eraserDot(p, r), holdAt(p) { hold.style.left = p[0] * W + 'px'; hold.style.top = p[1] * H + 'px'; hold.style.animation = 'none'; hold.classList.add('on'); } };

// Outside the app (a plain browser, for the headless screenshots) there is no bridge: show the
// picture from ?shot=... and pretend to send.
function demoBridge() {
  const q = new URLSearchParams(location.search);
  return {
    demo: true,
    onShot(cb) { setTimeout(() => cb({ url: q.get('shot') || '', hold: +(q.get('hold') || 300) }), 0); },
    sending: async () => 'Sending…', send: async () => ({ ok: true }), discard() {},
    voice: null,
  };
}
}
