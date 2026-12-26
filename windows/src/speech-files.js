// The speech model's one-time download, the same files and speech.json the phone uses
// (android/.../voice/Speech.kt). No Electron in here, so test/speech-files.test.js runs it against a
// small local server.
//
// The server has speech/speech.json beside the phone app's latest.json:
//   {"version": 1, "engine": "parakeet", "label": "Parakeet",
//    "files": [{"name": "encoder.int8.onnx", "size": 652..., "sha256": "..."}, ...],
//    "model": {"type": "transducer", "modelType": "nemo_transducer", "encoder": ..., "decoder": ...,
//              "joiner": ..., "tokens": "tokens.txt"}, "vad": "silero_vad.onnx"}
// ("type": "whisper" is the fallback the server can switch every device to.) Files go in
// <root>/v<version>/; a download that stops picks up where it stopped (HTTP Range) next time.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

/** The installed speech.json, or null when any of its files is missing or the wrong size. */
function installed(root) {
  try {
    const j = JSON.parse(fs.readFileSync(path.join(root, 'installed.json'), 'utf8'));
    const d = dirOf(root, j);
    for (const f of j.files) if (fs.statSync(path.join(d, f.name)).size !== f.size) return null;
    return j;
  } catch { return null; }
}

const dirOf = (root, j) => path.join(root, 'v' + j.version);

function sha256(file) {
  return new Promise((resolve, reject) => {
    const h = crypto.createHash('sha256');
    fs.createReadStream(file).on('data', b => h.update(b)).on('error', reject).on('end', () => resolve(h.digest('hex')));
  });
}

/**
 * Fetch one file into `out`, resuming from `out.part`. Calls onBytes(doneSoFar) as it goes.
 * Throws if the finished file's SHA-256 doesn't match (and deletes the bad part, so the next try
 * starts clean).
 */
async function fetchFile(url, out, size, sha, onBytes, fetchImpl = fetch) {
  const part = out + '.part';
  let have = 0;
  try { have = fs.statSync(part).size; } catch {}
  if (have > size) { fs.rmSync(part, { force: true }); have = 0; }
  if (have < size) {
    const res = await fetchImpl(url, { headers: have ? { Range: `bytes=${have}-` } : {} });
    if (res.status === 200 && have) have = 0;            // the server ignored Range: start over
    else if (res.status !== 200 && res.status !== 206) throw new Error(`${path.basename(out)}: HTTP ${res.status}`);
    const fd = fs.openSync(part, have ? 'a' : 'w');
    try {
      const reader = res.body.getReader();
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        fs.writeSync(fd, value);
        have += value.length;
        onBytes(have);
      }
    } finally { fs.closeSync(fd); }
    // The connection ended early: keep the part, so the next try asks only for the rest.
    if (have < size) throw new Error(`${path.basename(out)} stopped at ${have} of ${size} bytes`);
  }
  const got = await sha256(part);
  if (got.toLowerCase() !== String(sha).toLowerCase()) {
    fs.rmSync(part, { force: true });
    throw new Error(`${path.basename(out)} arrived damaged (checksum mismatch)`);
  }
  fs.renameSync(part, out);
}

/**
 * Download every file speech.json lists that isn't already here, then write installed.json and
 * remove older model versions. onProgress({percent, sizeMb}) while it runs. Returns the speech.json.
 */
async function download(base, root, onProgress = () => {}, fetchImpl = fetch) {
  const res = await fetchImpl(base + 'speech/speech.json', { cache: 'no-store' });
  if (!res.ok) throw new Error(`speech.json: HTTP ${res.status}`);
  const j = await res.json();
  const d = dirOf(root, j);
  fs.mkdirSync(d, { recursive: true });
  const total = Math.max(1, j.files.reduce((s, f) => s + f.size, 0));
  const sizeMb = Math.round(total / 1e6);
  let before = 0, last = -1;
  const report = done => { const p = Math.floor((before + done) * 100 / total); if (p !== last) { last = p; onProgress({ percent: p, sizeMb }); } };
  report(0);
  for (const f of j.files) {
    const out = path.join(d, f.name);
    let ok = false;
    try { ok = fs.statSync(out).size === f.size; } catch {}
    if (!ok) await fetchFile(base + 'speech/' + f.name, out, f.size, f.sha256, report, fetchImpl);
    before += f.size;
    report(0);
  }
  fs.writeFileSync(path.join(root, 'installed.json'), JSON.stringify(j));
  for (const e of fs.readdirSync(root, { withFileTypes: true })) {
    if (e.isDirectory() && path.join(root, e.name) !== d) fs.rmSync(path.join(root, e.name), { recursive: true, force: true });
  }
  return j;
}

/** The sherpa-onnx config for an installed speech.json (Parakeet transducer, or the Whisper fallback). */
function recognizerConfig(root, j, numThreads) {
  const d = dirOf(root, j), m = j.model, f = k => path.join(d, m[k]);
  const modelConfig = m.type === 'whisper'
    ? { whisper: { encoder: f('encoder'), decoder: f('decoder'), language: 'en' }, tokens: f('tokens'), modelType: 'whisper' }
    : { transducer: { encoder: f('encoder'), decoder: f('decoder'), joiner: f('joiner') }, tokens: f('tokens'), modelType: m.modelType || 'nemo_transducer' };
  modelConfig.numThreads = numThreads;
  modelConfig.debug = 0;
  return { featConfig: { sampleRate: 16000, featureDim: 80 }, modelConfig };
}

/** The voice detector's config: a 0.5 s pause ends a phrase, as on the phone. */
function vadConfig(root, j) {
  return {
    sileroVad: {
      model: path.join(dirOf(root, j), j.vad),
      threshold: 0.5, minSilenceDuration: 0.5, minSpeechDuration: 0.25, windowSize: 512,
      // A phrase is cut at 20 s even without a pause, so a long ramble still shows up.
      maxSpeechDuration: 20,
    },
    sampleRate: 16000, numThreads: 1, debug: 0,
  };
}

module.exports = { installed, dirOf, sha256, fetchFile, download, recognizerConfig, vadConfig };
