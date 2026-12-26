// The words box's state, with no DOM in it so test/words.test.js can drive it.
// Ported from the phone's voice/Words.kt (which was copied from the voice demo's voice.js):
// what the header says, when the box shows, how a new phrase is added, and the 4,000-character cap.
(function (root, make) {
  if (typeof module === 'object' && module.exports) module.exports = make();
  else root.Words = make();
})(typeof self !== 'undefined' ? self : this, function () {
  const NOTE_MAX = 4000;
  const NEW_MS = 1200;
  const PLACEHOLDER = 'Talk now. Your words show up here after each pause.';
  // The same line the phone shows, with Windows' own name for the place to fix it.
  const MIC_OFF = 'The microphone is off for BotMonkey. Turn it on in Settings.';

  const cap = s => Array.from(s).slice(0, NOTE_MAX).join('');

  class Words {
    constructor() {
      this.text = '';
      /** The phrase that just came in (highlighted until NEW_MS passes), or ''. */
      this.lastNew = '';
      this.listening = false;
      /** The voice detector hears speech right now ("Hearing you…"). */
      this.speaking = false;
      /** The text field is open for fixing words. */
      this.editing = false;
      /** A full sentence about the speech model while it can't write words (downloading, missing, failed), or null. */
      this.modelLine = null;
      /** The mic was tapped but Windows has the microphone turned off for desktop apps. Shown only after that tap. */
      this.micOff = false;
    }
    get visible() { return this.listening || this.editing || this.text !== '' || this.modelLine != null || this.micOff; }
    get header() {
      if (this.editing) return 'Fix your words';
      if (this.listening) return this.speaking ? 'Hearing you…' : 'Listening';
      if (this.text) return 'Your words · tap them to fix';
      if (this.micOff) return 'Microphone';
      return 'Speech model';
    }
    get showBars() { return this.listening && !this.editing; }
    get showSettings() { return this.micOff && !this.editing && !this.listening; }
    get showClear() { return !this.editing && this.text !== '' && !this.showSettings; }
    get showDone() { return this.editing; }
    get placeholder() { return this.micOff ? MIC_OFF : this.modelLine != null ? this.modelLine : this.listening ? PLACEHOLDER : ''; }
    /** Add one phrase at the end; Parakeet already writes capitals and punctuation. False for an empty phrase. */
    addPhrase(phrase) {
      const p = String(phrase).replace(/\s+/g, ' ').trim();
      if (!p) return false;
      this.text = cap(this.text ? this.text + ' ' + p : p);
      this.lastNew = this.text.endsWith(p) ? p : '';
      return true;
    }
    newExpired(p) { if (this.lastNew === p) this.lastNew = ''; }
    commitEdit(typed) { this.text = cap(String(typed).replace(/\s+/g, ' ').trim()); this.lastNew = ''; this.editing = false; }
    clear() { this.text = ''; this.lastNew = ''; }
    get wordCount() { return this.text.trim() ? this.text.trim().split(/\s+/).length : 0; }
  }
  Words.NOTE_MAX = NOTE_MAX; Words.NEW_MS = NEW_MS; Words.PLACEHOLDER = PLACEHOLDER; Words.MIC_OFF = MIC_OFF;
  return Words;
});
