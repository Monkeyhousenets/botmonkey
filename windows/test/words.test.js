const test = require('node:test');
const assert = require('node:assert');
const Words = require('../src/editor/words');

test('opens listening with the demo placeholder', () => {
  const w = new Words(); w.listening = true;
  assert.ok(w.visible);
  assert.strictEqual(w.header, 'Listening');
  assert.strictEqual(w.placeholder, 'Talk now. Your words show up here after each pause.');
  w.speaking = true;
  assert.strictEqual(w.header, 'Hearing you…');
  assert.ok(w.showBars);
});

test('phrases join with one space and the newest is marked', () => {
  const w = new Words();
  assert.ok(!w.addPhrase('   '));
  w.addPhrase('The circled step is right.');
  w.addPhrase('  But   step one is old. ');
  assert.strictEqual(w.text, 'The circled step is right. But step one is old.');
  assert.strictEqual(w.lastNew, 'But step one is old.');
  w.newExpired('something else'); assert.strictEqual(w.lastNew, 'But step one is old.');
  w.newExpired('But step one is old.'); assert.strictEqual(w.lastNew, '');
  assert.strictEqual(w.wordCount, 10);
});

test('stopped with words: header, Clear; fixing: Done', () => {
  const w = new Words(); w.addPhrase('Hi.');
  assert.strictEqual(w.header, 'Your words · tap them to fix');
  assert.ok(w.showClear);
  w.editing = true;
  assert.strictEqual(w.header, 'Fix your words');
  assert.ok(w.showDone && !w.showClear);
  w.commitEdit('  Hello   there. ');
  assert.strictEqual(w.text, 'Hello there.');
  assert.ok(!w.editing);
});

test('mic off shows the phone line and a Settings button', () => {
  const w = new Words(); w.micOff = true;
  assert.ok(w.visible);
  assert.strictEqual(w.placeholder, 'The microphone is off for BotMonkey. Turn it on in Settings.');
  assert.ok(w.showSettings && !w.showClear);
});

test('the model line replaces the placeholder; capped at 4,000 characters', () => {
  const w = new Words(); w.modelLine = 'Getting the speech model (662 MB), 40%.';
  assert.ok(w.visible); assert.strictEqual(w.placeholder, w.modelLine);
  w.addPhrase('x'.repeat(5000));
  assert.strictEqual(w.text.length, 4000);
});
