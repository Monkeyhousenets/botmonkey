// npm on Linux skips sherpa-onnx's Windows package, so fetch it by hand, check it against
// the registry's published integrity hash, and unpack it into node_modules for electron-builder.
const { execFileSync } = require('child_process');
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const PKG = 'sherpa-onnx-win-x64';
const ver = require('../node_modules/sherpa-onnx-node/package.json').version;   // always the same version as the JS half
const dest = path.join(__dirname, '..', 'node_modules', PKG);
if (fs.existsSync(path.join(dest, 'package.json')) && require(path.join(dest, 'package.json')).version === ver) { console.log(PKG, ver, 'already here'); process.exit(0); }
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'win-addon-'));
const tgz = execFileSync('npm', ['pack', `${PKG}@${ver}`, '--silent'], { cwd: tmp }).toString().trim().split('\n').pop();
const want = execFileSync('npm', ['view', `${PKG}@${ver}`, 'dist.integrity']).toString().trim();
const got = 'sha512-' + crypto.createHash('sha512').update(fs.readFileSync(path.join(tmp, tgz))).digest('base64');
if (got !== want) throw new Error(`${PKG} ${ver} does not match the registry's hash`);
fs.rmSync(dest, { recursive: true, force: true });
fs.mkdirSync(dest, { recursive: true });
execFileSync('tar', ['xzf', path.join(tmp, tgz), '-C', dest, '--strip-components=1']);
console.log(PKG, ver, 'unpacked:', fs.readdirSync(dest).join(', '));
