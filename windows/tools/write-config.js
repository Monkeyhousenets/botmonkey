// Bake a private copy's settings into the build (build-config/config.json, git-ignored). They come from
// mine.json (names and download address) and ~/.config/<keys>/ (the inbox url and token, never in git).
// Without mine.json this builds the plain app, with nothing private in it.
const fs = require('fs');
const os = require('os');
const path = require('path');
const mine = path.join(__dirname, '..', 'mine.json');
let config = {};
if (fs.existsSync(mine)) {
  const { keys, ...words } = JSON.parse(fs.readFileSync(mine, 'utf8'));
  const dir = path.join(os.homedir(), '.config', keys);
  const url = fs.readFileSync(path.join(dir, 'url'), 'utf8').trim();
  const token = fs.readFileSync(path.join(dir, 'token'), 'utf8').trim();
  if (!url || token.length < 32) throw new Error(`~/.config/${keys}/ has no usable url or token`);
  config = { ...words, url, token };
}
const out = path.join(__dirname, '..', 'build-config');
fs.mkdirSync(out, { recursive: true });
fs.writeFileSync(path.join(out, 'config.json'), JSON.stringify(config));
console.log('build-config/config.json written', config.url ? 'for ' + config.url : 'with nothing private in it');
