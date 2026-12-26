// The model download against a tiny local server that, like tailscale serve, honors Range.
const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const crypto = require('crypto');
const files = require('../src/speech-files');

function serve(map, { failAfter = Infinity } = {}) {
  let served = 0;
  const srv = http.createServer((req, res) => {
    const name = decodeURIComponent(req.url.replace(/^\/speech\//, ''));
    const body = map[name];
    if (!body) { res.writeHead(404); return res.end(); }
    const m = /bytes=(\d+)-/.exec(req.headers.range || '');
    const from = m ? +m[1] : 0;
    res.writeHead(m ? 206 : 200, { 'Content-Length': body.length - from });
    let chunk = body.subarray(from);
    if (served + chunk.length > failAfter) { chunk = chunk.subarray(0, failAfter - served); served += chunk.length; return res.write(chunk, () => setTimeout(() => res.destroy(), 50)); }
    served += chunk.length;
    res.end(chunk);
  });
  return new Promise(r => srv.listen(0, '127.0.0.1', () => r({ srv, base: `http://127.0.0.1:${srv.address().port}/` })));
}

function model(version = 1) {
  const a = crypto.randomBytes(300000), b = crypto.randomBytes(5000);
  const sha = x => crypto.createHash('sha256').update(x).digest('hex');
  const j = { version, engine: 'parakeet', label: 'Parakeet',
    files: [{ name: 'encoder.int8.onnx', size: a.length, sha256: sha(a) }, { name: 'tokens.txt', size: b.length, sha256: sha(b) }],
    model: { type: 'transducer', modelType: 'nemo_transducer', encoder: 'encoder.int8.onnx', decoder: 'd', joiner: 'j', tokens: 'tokens.txt' }, vad: 'v' };
  return { j, map: { 'speech.json': Buffer.from(JSON.stringify(j)), 'encoder.int8.onnx': a, 'tokens.txt': b } };
}

test('downloads every file, reports progress, and installs', async () => {
  const { j, map } = model();
  const { srv, base } = await serve(map);
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'mb-dl-'));
  const seen = [];
  try {
    assert.strictEqual(files.installed(root), null);
    await files.download(base, root, p => seen.push(p.percent));
    assert.deepStrictEqual(files.installed(root).files, j.files);
    assert.strictEqual(seen[seen.length - 1], 100);
    assert.deepStrictEqual(fs.readFileSync(path.join(root, 'v1', 'tokens.txt')), map['tokens.txt']);
  } finally { srv.close(); }
});

test('a download that breaks halfway picks up where it stopped', async () => {
  const { map } = model();
  let s = await serve(map, { failAfter: 120000 });
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'mb-dl-'));
  await assert.rejects(files.download(s.base, root));
  s.srv.close();
  const part = path.join(root, 'v1', 'encoder.int8.onnx.part');
  const had = fs.statSync(part).size;
  assert.ok(had > 0 && had < 300000, 'kept the part');
  const ranges = [];
  s = await serve(map);
  s.srv.prependListener('request', req => ranges.push(req.headers.range || ''));
  try {
    await files.download(s.base, root);
    assert.ok(ranges.includes(`bytes=${had}-`), 'asked only for the rest');
    assert.ok(files.installed(root));
  } finally { s.srv.close(); }
});

test('a damaged file is thrown away, not installed', async () => {
  const { map } = model();
  map['tokens.txt'] = Buffer.from(map['tokens.txt']); map['tokens.txt'][0] ^= 0xff;
  const { srv, base } = await serve(map);
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'mb-dl-'));
  try {
    await assert.rejects(files.download(base, root), /damaged/);
    assert.strictEqual(files.installed(root), null);
    assert.ok(!fs.existsSync(path.join(root, 'v1', 'tokens.txt.part')));
  } finally { srv.close(); }
});

test('a new model version replaces the old folder', async () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'mb-dl-'));
  for (const v of [1, 2]) {
    const { map } = model(v);
    const { srv, base } = await serve(map);
    try { await files.download(base, root); } finally { srv.close(); }
  }
  assert.deepStrictEqual(fs.readdirSync(root).sort(), ['installed.json', 'v2']);
});

test('sherpa config for Parakeet and the Whisper fallback', () => {
  const { j } = model();
  const c = files.recognizerConfig('/r', j, 4);
  assert.strictEqual(c.modelConfig.transducer.encoder, path.join('/r', 'v1', 'encoder.int8.onnx'));
  assert.strictEqual(c.modelConfig.modelType, 'nemo_transducer');
  const w = files.recognizerConfig('/r', { ...j, model: { type: 'whisper', encoder: 'e', decoder: 'd', tokens: 't' } }, 2);
  assert.strictEqual(w.modelConfig.whisper.language, 'en');
  assert.strictEqual(files.vadConfig('/r', j).sileroVad.minSilenceDuration, 0.5);
});
