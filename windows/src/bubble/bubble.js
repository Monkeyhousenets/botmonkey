// The bubble: tap = screenshot to the inbox, hold = screenshot into the editor, drag = move it.
// Logic.Press (src/logic.js, unit-tested) tells the three apart; this file only feeds it events.
const b = document.getElementById('b'), mark = document.getElementById('mark');
const press = new Logic.Press(Logic.HOLD_DEFAULT_MS);
mb.holdMs().then(ms => { press.holdMs = Logic.clampHold(ms); });
mb.onHoldMs(ms => { press.holdMs = Logic.clampHold(ms); });
let timer = null, sx = 0, sy = 0, dragging = false;

function act(what) {
  if (what === 'drag-start') { dragging = true; clearTimeout(timer); mb.dragStart(); }
  else if (what === 'hold') { clearTimeout(timer); mb.hold(); }
  else if (what === 'tap') mb.tap();
}
b.addEventListener('pointerdown', e => {
  if (!e.isPrimary || e.button > 0) return;
  b.setPointerCapture(e.pointerId);
  sx = e.screenX; sy = e.screenY; dragging = false;
  press.start(e.screenX, e.screenY, performance.now());
  // the hold fires while the finger is still down, on time, even if it doesn't move
  clearTimeout(timer);
  timer = setTimeout(() => act(press.tick(performance.now())), press.holdMs + 5);
});
b.addEventListener('pointermove', e => {
  if (!press.down) return;
  act(press.move(e.screenX, e.screenY, performance.now()));
  if (dragging) mb.drag(e.screenX - sx, e.screenY - sy);
});
function up(e) {
  if (!press.down) return;
  clearTimeout(timer);
  act(press.end(performance.now()));
  if (dragging) { dragging = false; mb.dragEnd(); }
}
b.addEventListener('pointerup', up);
b.addEventListener('pointercancel', e => { clearTimeout(timer); press.reset(); if (dragging) { dragging = false; mb.dragEnd(); } });
addEventListener('contextmenu', e => e.preventDefault());

let clear = null;
mb.onState(s => {
  document.body.className = s;
  if (s === 'failed') { mark.setAttribute('class', 'bad'); mark.innerHTML = '<circle cx="11" cy="11" r="10" fill="#fff" stroke="#16191c" stroke-width="1.5"/><path d="M11 5.5v7" stroke="#16191c" stroke-width="2.6" stroke-linecap="round"/><circle cx="11" cy="16.3" r="1.5" fill="#16191c"/>'; }
  if (s === 'sent') { mark.setAttribute('class', 'ok'); mark.innerHTML = '<circle cx="11" cy="11" r="10" fill="#fff" stroke="#16191c" stroke-width="1.5"/><path d="M6 11.5l3.2 3.2L16 8" fill="none" stroke="#16191c" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>'; }
  clearTimeout(clear);
  if (s === 'sent' || s === 'failed') clear = setTimeout(() => { document.body.className = ''; }, s === 'sent' ? 1500 : 4000);
});
