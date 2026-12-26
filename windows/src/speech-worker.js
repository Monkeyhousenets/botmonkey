// The speech engine in its own process (Electron utilityProcess), so a phrase being written never
// stalls the bubble or the editor, and the ~1 GB model can be let go by ending the process.
// It only ever gets sound from the main process and sends back words; nothing is saved.
const { Transcriber } = require('./speech-core');
const port = process.parentPort;
let t = null;
try {
  t = new Transcriber(require('sherpa-onnx-node'), m => port.postMessage(m));
} catch (e) {
  port.postMessage({ type: 'error', message: 'The speech engine could not start: ' + e.message });
}
port.on('message', e => {
  const m = e.data;
  if (!t) { if (m.type === 'stop') port.postMessage({ type: 'flushed' }); return; }
  if (m.type === 'load') t.load(m.root, m.j, m.threads);
  else if (m.type === 'audio') t.audio(m.samples);
  else if (m.type === 'stop') t.stop();
  else if (m.type === 'reset') t.reset();
});
