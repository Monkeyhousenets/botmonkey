// The speech model on the main side: the one-time download, the engine process, and the words box's
// model line. Same states and sentences as the phone's voice/Speech.kt, said for a computer.
const { utilityProcess } = require('electron');
const os = require('os');
const path = require('path');
const files = require('./speech-files');

/** Let the engine (and its ~1 GB of memory) go after this long with no editor open, as on the phone. */
const IDLE_RELEASE_MS = 10 * 60 * 1000;

class Speech {
  constructor(root, base) {
    this.root = root; this.base = base;
    this.state = 'unknown';   // missing | nowhere | downloading | failed | on-disk | loading | ready | load-failed
    this.percent = 0; this.sizeMb = 662;
    this.worker = null; this.send = () => {}; this.idle = null; this.flushWaiters = [];
    this.loadMs = 0;
  }

  /** A full sentence for the words box while the model can't write words, or null when it can. */
  line() {
    switch (this.state) {
      case 'downloading': return `Getting the speech model (${this.sizeMb} MB), ${this.percent}%. Your words show up once it's on this computer.`;
      case 'failed': return "The speech model couldn't download. It tries again the next time you hold the bubble.";
      case 'load-failed': return "The speech model didn't load on this computer, so your words can't be written this time. It tries again the next time you hold the bubble.";
      case 'nowhere': return "This copy of BotMonkey has no speech model to download, so your words can't be written. Your marks still work.";
      case 'missing': case 'unknown': return "The speech model isn't on this computer yet. It downloads once, the next time it can.";
      default: return null;
    }
  }

  get canListen() { return this.state === 'on-disk' || this.state === 'loading' || this.state === 'ready'; }

  /** Where the editor's voice events go (the open editor's webContents.send). */
  attach(send) { this.send = send || (() => {}); }
  model() { this.send({ type: 'model', line: this.line() }); }

  /** The editor opened: load the model in the background, or start the one-time download. */
  prepare() {
    clearTimeout(this.idle);
    if (this.state === 'ready' || this.state === 'loading' || this.state === 'downloading') return this.status();
    const j = files.installed(this.root);
    if (!j) { this.download(); return this.status(); }
    this.state = 'loading';
    this.spawn().postMessage({ type: 'load', root: this.root, j, threads: Math.max(1, Math.min(4, os.cpus().length - 2)) });
    this.loadT0 = Date.now();
    return this.status();
  }
  status() { return { canListen: this.canListen, line: this.line() }; }

  spawn() {
    if (this.worker) return this.worker;
    const w = utilityProcess.fork(path.join(__dirname, 'speech-worker.js'), [], { serviceName: 'BotMonkey speech' });
    w.on('message', m => {
      if (m.type === 'ready') { this.state = 'ready'; this.loadMs = m.ms; this.model(); }
      else if (m.type === 'error' && this.state === 'loading') { this.state = 'load-failed'; this.lastError = m.message; this.model(); this.release(); }
      else if (m.type === 'flushed') { this.flushWaiters.splice(0).forEach(r => r()); }
      if (m.type === 'phrase' || m.type === 'speaking') this.send(m);
    });
    w.on('exit', () => {
      if (this.worker === w) this.worker = null;
      if (this.state === 'loading' || this.state === 'ready') this.state = 'on-disk';
      this.flushWaiters.splice(0).forEach(r => r());
    });
    this.worker = w;
    return w;
  }

  start() { /* sound starts arriving; the engine keeps it until the model is ready */ }
  audio(samples) { if (this.worker) this.worker.postMessage({ type: 'audio', samples }); }

  /** Stop: the engine writes out the last phrase; resolves once it has (or after a minute). */
  stop() {
    if (!this.worker) return Promise.resolve();
    return new Promise(resolve => {
      const t = setTimeout(done, 60000);
      function done() { clearTimeout(t); resolve(); }
      this.flushWaiters.push(done);
      this.worker.postMessage({ type: 'stop' });
    });
  }
  reset() { if (this.worker) this.worker.postMessage({ type: 'reset' }); }

  /** The editor closed: keep the model warm for a while, then let it go. */
  editorClosed() {
    this.attach(null);
    clearTimeout(this.idle);
    this.idle = setTimeout(() => this.release(), IDLE_RELEASE_MS);
  }
  release() { const w = this.worker; this.worker = null; if (w) w.kill(); if (this.state === 'ready' || this.state === 'loading') this.state = 'on-disk'; }

  download() {
    if (!this.base) { this.state = 'nowhere'; this.model(); return; }   // a copy with no download address
    this.state = 'downloading'; this.percent = 0; this.model();
    files.download(this.base, this.root, p => { this.percent = p.percent; this.sizeMb = p.sizeMb; this.model(); })
      .then(() => { this.state = 'on-disk'; this.model(); })
      .catch(e => { this.state = 'failed'; this.lastError = e.message; this.model(); });
  }

  /** One line for the Settings window. */
  summary() {
    const j = files.installed(this.root);
    if (this.state === 'downloading') return this.line();
    if (!j && !this.base) return 'This copy of BotMonkey has no speech model to download.';
    if (!j) return "The speech model isn't on this computer yet. It downloads the first time you hold the bubble.";
    const mb = Math.round(j.files.reduce((s, f) => s + f.size, 0) / 1e6);
    return `The ${j.label || 'Parakeet'} speech model is on this computer (${mb} MB).` + (this.loadMs ? ` It last loaded in ${(this.loadMs / 1000).toFixed(1)} seconds.` : '');
  }
}

module.exports = { Speech };
