// Talk while you mark up (voice option C, the design demo): the editor opens listening, each
// phrase shows in the words box after a pause, tap the words to fix them, Send waits for the last
// phrase and sends the words as the note. The box's state lives in words.js (a port of Words.kt).
//
// The microphone's sound is turned into 16 kHz samples here and handed to the speech engine
// (speech-worker.js, its own process) through the main process. It never leaves the computer and
// is never saved; only the words are sent.
{
const mb = window.mb || { voice: null };
const V = mb.voice;
const $ = id => document.getElementById(id);
const mic = $('mic'), box = $('words'), wh = $('wh');
let wt = $('wt');
const w = new Words();
let stream = null, actx = null, node = null, level = 0, flushing = null;

function bars() { return '<span class="lv" aria-hidden="true">' + '<i></i>'.repeat(5) + '</span>'; }
function render() {
  box.classList.toggle('on', w.visible);
  mic.setAttribute('aria-pressed', w.listening);
  mic.setAttribute('aria-label', w.listening ? 'Stop talking' : 'Talk: turn your words into text');
  const btn = w.showDone ? '<button id="wdone" aria-label="Done fixing words">Done</button>'
    : w.showSettings ? '<button id="wset" aria-label="Open Windows settings to turn on the microphone">Settings</button>'
    : w.showClear ? '<button id="wclear" aria-label="Clear your words">Clear</button>' : '';
  wh.innerHTML = (w.showBars ? bars() : '') + '<span>' + w.header + '</span><span class="sp"></span>' + btn;
  if (!w.editing) {
    wt.dataset.ph = w.placeholder;
    if (w.lastNew && w.text.endsWith(w.lastNew)) {
      wt.textContent = w.text.slice(0, w.text.length - w.lastNew.length);
      const s = document.createElement('span'); s.className = 'new'; s.textContent = w.lastNew; wt.append(s);
    } else wt.textContent = w.text;
    wt.scrollTop = wt.scrollHeight;
  }
}
// the level bars follow the real microphone level while listening
setInterval(() => wh.querySelectorAll('.lv i').forEach(i => {
  const h = w.speaking ? 3 + Math.min(11, level * 90) * (0.55 + Math.random() * 0.45) : 2 + Math.random() * 2;
  i.style.height = h + 'px';
}), 90);

// A small audio worklet: mono samples at 16 kHz, posted in 100 ms chunks, plus a level for the bars.
const WORKLET = `class Tap extends AudioWorkletProcessor{constructor(){super();this.b=new Float32Array(1600);this.n=0}
process(inp){const c=inp[0]&&inp[0][0];if(!c)return true;for(let i=0;i<c.length;i++){this.b[this.n++]=c[i];if(this.n===1600){let s=0;for(const v of this.b)s+=v*v;this.port.postMessage({samples:this.b,level:Math.sqrt(s/1600)},[this.b.buffer]);this.b=new Float32Array(1600);this.n=0}}return true}}
registerProcessor('tap',Tap)`;

async function openMic() {
  stream = await navigator.mediaDevices.getUserMedia({ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true, autoGainControl: true } });
  actx = new AudioContext({ sampleRate: 16000 });
  await actx.audioWorklet.addModule(URL.createObjectURL(new Blob([WORKLET], { type: 'text/javascript' })));
  const src = actx.createMediaStreamSource(stream);
  node = new AudioWorkletNode(actx, 'tap');
  node.port.onmessage = e => { level = e.data.level; if (w.listening) V.audio(e.data.samples); };
  src.connect(node);
}
function closeMic() {
  try { node && node.disconnect(); } catch {}
  try { actx && actx.close(); } catch {}
  if (stream) stream.getTracks().forEach(t => t.stop());
  stream = actx = node = null; level = 0;
}

/** Start listening. `fromTap`: the mic was tapped (only then is a turned-off microphone explained). */
async function start(fromTap) {
  if (!V) return;
  if (w.editing) commit();
  const st = await V.prepare();
  w.modelLine = st.line;
  if (!st.canListen) { render(); return; }
  try {
    await openMic();
    w.micOff = false; w.listening = true; V.start();
  } catch (err) {
    closeMic();
    // Windows: Settings > Privacy & security > Microphone > "Let desktop apps access your microphone".
    // When the editor opens there is no nagging; after a tap, the box says what to do.
    if (fromTap) w.micOff = true;
  }
  render();
}

/** Stop listening; whatever was being said is still written. Resolves when the last phrase is in. */
function stop() {
  if (!w.listening) return flushing || Promise.resolve();
  w.listening = false; w.speaking = false;
  closeMic();
  render();
  flushing = V.stop().finally(() => { flushing = null; });
  return flushing;
}

function edit() {
  if (w.listening) stop();
  w.editing = true; render();
  const ta = document.createElement('textarea'); ta.value = w.text; ta.id = 'wta'; ta.setAttribute('aria-label', 'Your words');
  wt.replaceWith(ta); ta.focus(); ta.setSelectionRange(ta.value.length, ta.value.length);
}
function commit() {
  const ta = $('wta');
  if (ta) { w.commitEdit(ta.value); ta.replaceWith(wt); } else w.editing = false;
  render();
}

mic.addEventListener('click', () => w.listening ? stop() : start(true));
box.addEventListener('pointerdown', e => e.stopPropagation());
box.addEventListener('click', e => {
  const b = e.target.closest('button');
  if (b && b.id === 'wclear') { w.clear(); render(); return; }
  if (b && b.id === 'wdone') { commit(); return; }
  if (b && b.id === 'wset') { mb.openMicSettings(); return; }
  if (e.target.closest('#wt') && (w.text || !w.listening)) edit();
});
wt.addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); edit(); } });

if (V) V.onEvent(m => {
  if (m.type === 'phrase') {
    if (w.addPhrase(m.text)) { const p = w.lastNew; setTimeout(() => { w.newExpired(p); render(); }, Words.NEW_MS); }
  } else if (m.type === 'speaking') w.speaking = m.on && w.listening;
  else if (m.type === 'model') w.modelLine = m.line;
  render();
});

window.Voice = {
  words: w, render,
  /** Before Send: stop listening, wait for the last phrase, close the text field. Returns the note. */
  async finish(say) {
    if (w.listening || flushing) {
      const t = setTimeout(() => say('Writing your last words…'), 400);
      await Promise.race([stop(), new Promise(r => setTimeout(r, 30000))]);
      clearTimeout(t);
    }
    if (w.editing) commit();
    return w.text.trim();
  },
  /** ✕: the words go with the shot. */
  discard() { w.listening = false; closeMic(); if (V) V.reset(); w.clear(); },
};

render();
// Option C: holding the bubble opens the editor already listening.
mb.onShot && start(false);
}
