// Sound in, phrases out: Silero VAD cuts the microphone's sound at each 0.5 s pause and Parakeet
// writes each phrase (with capitals and punctuation), like the phone's voice/Listener.kt.
// No Electron in here: speech-worker.js runs it in its own process, and test/speech-core.test.js
// runs it with the real model (Linux build of the same sherpa-onnx package).
//
// Nothing is lost at the start: sound that arrives while the model is still loading is kept in
// memory and written once it's ready. The sound is never saved to disk and never leaves the device.
const files = require('./speech-files');

const RATE = 16000;
const WINDOW = 512;

class Transcriber {
  /** emit(msg) gets {type:'phrase', text} | {type:'speaking', on} | {type:'ready', ms} | {type:'flushed'} | {type:'error', message}. */
  constructor(sherpa, emit) {
    this.sherpa = sherpa; this.emit = emit;
    this.rec = null; this.vad = null; this.loading = null;
    this.early = [];          // sound that came in before the model was ready
    this.pending = new Float32Array(0);
    this.queue = Promise.resolve();
    this.speaking = false;
  }

  load(root, j, numThreads) {
    if (this.loading) return this.loading;
    const t0 = Date.now();
    this.loading = (async () => {
      this.vad = new this.sherpa.Vad(files.vadConfig(root, j), 60);
      this.rec = await this.sherpa.OfflineRecognizer.createAsync(files.recognizerConfig(root, j, numThreads));
      this.emit({ type: 'ready', ms: Date.now() - t0 });
      const early = this.early; this.early = [];
      for (const s of early) this.accept(s);
    })().catch(e => { this.loading = null; this.emit({ type: 'error', message: e.message }); });
    return this.loading;
  }

  get ready() { return !!(this.rec && this.vad); }

  /** A chunk of 16 kHz mono float samples from the microphone. */
  audio(samples) {
    if (!this.ready) { this.early.push(samples); return; }
    this.accept(samples);
  }

  accept(samples) {
    const all = new Float32Array(this.pending.length + samples.length);
    all.set(this.pending); all.set(samples, this.pending.length);
    let i = 0;
    for (; i + WINDOW <= all.length; i += WINDOW) this.vad.acceptWaveform(all.subarray(i, i + WINDOW));
    this.pending = all.slice(i);
    const on = this.vad.isDetected();
    if (on !== this.speaking) { this.speaking = on; this.emit({ type: 'speaking', on }); }
    this.drain();
  }

  /** Write every phrase the voice detector has finished, one at a time, in order. */
  drain() {
    while (!this.vad.isEmpty()) {
      const seg = this.vad.front(false);
      this.vad.pop();
      const samples = Float32Array.from(seg.samples);
      this.queue = this.queue.then(() => this.write(samples));
    }
    return this.queue;
  }

  async write(samples) {
    try {
      const stream = this.rec.createStream();
      stream.acceptWaveform({ samples, sampleRate: RATE });
      const r = await this.rec.decodeAsync(stream);
      const text = (r.text || '').trim();
      if (text) this.emit({ type: 'phrase', text });
    } catch (e) { this.emit({ type: 'error', message: e.message }); }
  }

  /**
   * Stop: write out whatever was being said (don't drop the last phrase), then say 'flushed'.
   * If the model is still loading, this waits for it so the early sound is written too.
   */
  async stop() {
    if (this.loading) await this.loading;
    if (this.ready) {
      if (this.pending.length) {
        const pad = new Float32Array(WINDOW); pad.set(this.pending); this.pending = new Float32Array(0);
        this.vad.acceptWaveform(pad);
      }
      this.vad.flush();
      await this.drain();
      this.vad.reset();
    }
    this.early = [];
    if (this.speaking) { this.speaking = false; this.emit({ type: 'speaking', on: false }); }
    this.emit({ type: 'flushed' });
  }

  /** Throw away any sound not yet written (the editor was closed with ✕). */
  reset() { this.early = []; this.pending = new Float32Array(0); if (this.vad) this.vad.reset(); this.speaking = false; }
}

module.exports = { Transcriber, RATE };
