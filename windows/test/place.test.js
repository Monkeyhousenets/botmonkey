const test = require('node:test');
const assert = require('node:assert');
const { place } = require('../src/place');
const all = p => [p.noAddress, p.noAnswer, p.wrongKey, p.notSaved(500), p.noUpdate, p.tray, p.sending].join('\n');

test('without a private build the words fit anyone, and nothing is downloaded from a built-in address', () => {
  const p = place({});
  assert.strictEqual(p.serve, '');
  assert.strictEqual(p.noAnswer, "Your server didn't answer. Check your internet connection, then try again.");
  assert.ok(!/undefined/.test(all(p)));
});

test('a private build uses its own name and advice in every sentence', () => {
  const p = place({ server: 'the shed', check: 'Turn the shed on.', serve: 'https://shed/' });
  assert.strictEqual(p.serve, 'https://shed/');
  assert.strictEqual(p.noAnswer, "The shed didn't answer. Turn the shed on.");
  for (const s of all(p).split('\n')) assert.match(s, /[Tt]he shed/);
});
