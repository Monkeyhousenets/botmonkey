// BotMonkey for Windows: the same bubble as the phone app (0.4.4), screenshot mode only.
//   Tap  = a full-screen screenshot of the display the bubble is on, bubble hidden, straight to the inbox.
//   Hold = the same screenshot into the full-screen markup editor, already listening; Send uploads the
//          marked-up picture with the spoken words as the note.
// The tray icon has Settings (hold time, start at login), Check for update and Quit.
// Uploads are exactly the phone's (server/inbox.py): JPEG, long side at most 1568 px, X-Screens-Token,
// X-Screens-Note percent-encoded. The inbox URL and token are baked in at build time from
// the private settings (tools/write-config.js, build-config/config.json, never in git).
const { app, BrowserWindow, Tray, Menu, screen, desktopCapturer, ipcMain, nativeImage, Notification, dialog, shell, net, session } = require('electron');
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const { spawn } = require('child_process');
const L = require('./logic');
const { Speech } = require('./speech');
const { place } = require('./place');

const BUBBLE = 64;                                 // window size in CSS px: the phone's 56 dp disc plus room for its status ring
const ASSETS = path.join(__dirname, '..', 'assets');

let config = {};
try { config = JSON.parse(fs.readFileSync(process.env.MONKEYBOT_CONFIG || path.join(__dirname, '..', 'build-config', 'config.json'), 'utf8')); } catch {}
const PLACE = place(config);
const UPDATE_BASE = PLACE.serve && PLACE.serve + 'monkeybot-windows/';
const SPEECH_BASE = PLACE.serve && PLACE.serve + 'claude-bubble/';      // the same speech model the phone downloads

// Renamed MonkeyBot -> BotMonkey in 0.1.2. Electron names the settings folder after productName, so
// keep the old %APPDATA%\MonkeyBot or an update would lose the hold time, bubble spot and speech model.
if (app.isPackaged) app.setPath('userData', path.join(app.getPath('appData'), 'MonkeyBot'));
app.setAppUserModelId('com.monkeyhouse.monkeybot');
if (!app.requestSingleInstanceLock()) { app.quit(); }

// ---------------------------------------------------------------------------------------------
// Settings: a small JSON file in the app's own folder (%APPDATA%\MonkeyBot, kept from before the rename)
// ---------------------------------------------------------------------------------------------
const SETTINGS = () => path.join(app.getPath('userData'), 'settings.json');
let settings = { holdMs: L.HOLD_DEFAULT_MS };
function loadSettings() { try { settings = { ...settings, ...JSON.parse(fs.readFileSync(SETTINGS(), 'utf8')) }; } catch {} settings.holdMs = L.clampHold(settings.holdMs); }
function saveSettings() { try { fs.writeFileSync(SETTINGS(), JSON.stringify(settings, null, 2)); } catch {} }

let bubble = null, editor = null, settingsWin = null, tray = null, speech = null, busy = false;
const wait = ms => new Promise(r => setTimeout(r, ms));

// ---------------------------------------------------------------------------------------------
// The bubble
// ---------------------------------------------------------------------------------------------
function bubbleStart() {
  const wa = screen.getPrimaryDisplay().workArea;
  let { x, y } = settings.bubble || { x: wa.x + wa.width - BUBBLE - 24, y: wa.y + Math.round(wa.height * 0.45) };
  ({ x, y } = keepOnScreen(x, y));
  return { x, y };
}
/** Keep the whole bubble inside the work area of the display it is (mostly) on. */
function keepOnScreen(x, y) {
  const wa = screen.getDisplayMatching({ x, y, width: BUBBLE, height: BUBBLE }).workArea;
  return { x: Math.min(Math.max(x, wa.x), wa.x + wa.width - BUBBLE), y: Math.min(Math.max(y, wa.y), wa.y + wa.height - BUBBLE) };
}

function createBubble() {
  const { x, y } = bubbleStart();
  bubble = new BrowserWindow({
    x, y, width: BUBBLE, height: BUBBLE, frame: false, transparent: true, resizable: false, movable: false,
    minimizable: false, maximizable: false, fullscreenable: false, skipTaskbar: true, hasShadow: false,
    alwaysOnTop: true, show: false,
    // never takes the focus away from the app being looked at
    focusable: false,
    title: 'BotMonkey',
    webPreferences: { preload: path.join(__dirname, 'preload-bubble.js'), sandbox: true },
  });
  bubble.setAlwaysOnTop(true, 'screen-saver');
  bubble.setVisibleOnAllWorkspaces(true);
  bubble.loadFile(path.join(__dirname, 'bubble', 'bubble.html'));
  bubble.once('ready-to-show', () => bubble.showInactive());
}

let dragFrom = null;
ipcMain.on('bubble:drag-start', () => { const [x, y] = bubble.getPosition(); dragFrom = { x, y }; });
ipcMain.on('bubble:drag', (e, dx, dy) => { if (dragFrom) bubble.setPosition(Math.round(dragFrom.x + dx), Math.round(dragFrom.y + dy)); });
ipcMain.on('bubble:drag-end', () => {
  if (!dragFrom) return;
  dragFrom = null;
  const [x0, y0] = bubble.getPosition(), p = keepOnScreen(x0, y0);
  bubble.setPosition(p.x, p.y);
  settings.bubble = p; saveSettings();
});
ipcMain.handle('bubble:hold-ms', () => settings.holdMs);
ipcMain.on('bubble:tap', () => tap());
ipcMain.on('bubble:hold', () => hold());

function bubbleState(s) { if (bubble && !bubble.isDestroyed()) bubble.webContents.send('bubble:state', s); }

// ---------------------------------------------------------------------------------------------
// The screenshot: the whole display the bubble is on, at its full native resolution, bubble hidden
// ---------------------------------------------------------------------------------------------
class CaptureError extends Error {}

async function grab() {
  const display = screen.getDisplayMatching(bubble.getBounds());
  bubble.hide();
  await wait(200);   // let Windows draw the screen without the bubble
  try { return await captureDisplay(display); }
  finally { if (!editor) bubble.showInactive(); }
}

async function captureDisplay(display) {
  // desktopCapturer sizes in physical pixels: at 200% a 1368 x 912 screen becomes 2736 x 1824.
  const sf = display.scaleFactor || 1;
  const want = { width: Math.round(display.size.width * sf), height: Math.round(display.size.height * sf) };
  let sources;
  try { sources = await desktopCapturer.getSources({ types: ['screen'], thumbnailSize: want, fetchWindowIcons: false }); }
  catch (e) { throw new CaptureError('Windows blocked the screenshot, so nothing was sent.'); }
  const src = sources.find(s => s.display_id === String(display.id)) || (sources.length === 1 ? sources[0] : null);
  if (!src) throw new CaptureError("Windows didn't hand over a picture of this screen, so nothing was sent.");
  const img = src.thumbnail;
  const size = img.getSize();
  // Never send a black picture: that is what Windows gives when it blocks a capture.
  if (img.isEmpty() || L.isBlack(img.toBitmap(), size.width, size.height)) {
    throw new CaptureError('Windows blocked the screenshot (it came out black), so nothing was sent.');
  }
  return { img, display };
}

/** The phone's upload JPEG: long side at most 1568 px, quality 80. */
function uploadJpeg(img) {
  const s = img.getSize(), fit = L.fitLongSide(s.width, s.height);
  const out = fit.width === s.width && fit.height === s.height ? img : img.resize({ width: fit.width, height: fit.height, quality: 'best' });
  return out.toJPEG(L.JPEG_QUALITY);
}

async function upload(jpeg, note = '') {
  if (!config.url || !config.token) throw new Error("This copy of BotMonkey can't send. " + PLACE.noAddress);
  let res;
  try {
    res = await net.fetch(L.uploadUrl(config.url), {
      method: 'POST', headers: L.uploadHeaders({ token: config.token, note }), body: jpeg,
      signal: AbortSignal.timeout(30000),
    });
  } catch (e) {
    throw new Error(PLACE.noAnswer);
  }
  if (res.status === 403) throw new Error(PLACE.wrongKey);
  if (!res.ok) throw new Error(PLACE.notSaved(res.status));
  return res.json().catch(() => ({}));
}

function tell(title, body) {
  if (process.env.MONKEYBOT_SMOKE) console.log('NOTIFY ' + body);
  if (Notification.isSupported()) new Notification({ title, body, icon: path.join(ASSETS, 'icon.png'), silent: true }).show();
}

async function tap() {
  if (busy || editor) return;
  busy = true;
  try {
    const { img } = await grab();
    bubbleState('busy');
    const jpeg = uploadJpeg(img);
    try { await upload(jpeg); }
    catch (e) { await wait(2000); await upload(jpeg); }   // one quiet retry, then say so
    bubbleState('sent');
  } catch (e) {
    bubbleState('failed');
    tell('BotMonkey', e.message);
  } finally { busy = false; }
}

// ---------------------------------------------------------------------------------------------
// The markup editor (hold)
// ---------------------------------------------------------------------------------------------
async function hold() {
  if (busy || editor) return;
  busy = true;
  try {
    const { img, display } = await grab();
    openEditor(img, display);
  } catch (e) {
    bubbleState('failed');
    tell('BotMonkey', e.message);
    if (bubble && !bubble.isVisible()) bubble.showInactive();
  } finally { busy = false; }
}

function openEditor(img, display) {
  const b = display.bounds;
  editor = new BrowserWindow({
    x: b.x, y: b.y, width: b.width, height: b.height, frame: false, fullscreen: true, alwaysOnTop: true,
    backgroundColor: '#000000', show: false, title: 'BotMonkey markup', icon: path.join(ASSETS, 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload-editor.js'), sandbox: true },
  });
  editor.setAlwaysOnTop(true, 'screen-saver');
  bubble.hide();
  const png = img.toPNG();
  editor.loadFile(path.join(__dirname, 'editor', 'editor.html'));
  editor.webContents.once('did-finish-load', () => editor.webContents.send('editor:shot', { png, hold: settings.holdMs }));
  speech.attach(m => { if (editor && !editor.isDestroyed()) editor.webContents.send('voice:event', m); });
  editor.on('closed', () => {
    editor = null;
    speech.editorClosed();
    if (bubble && !bubble.isDestroyed()) bubble.showInactive();
  });
}
ipcMain.on('editor:ready', () => { if (editor) { editor.show(); editor.focus(); } });
ipcMain.handle('editor:sending', () => PLACE.sending);
ipcMain.on('editor:discard', () => { if (editor) editor.close(); });
ipcMain.handle('editor:send', async (e, bytes, note) => {
  try {
    const img = nativeImage.createFromBuffer(Buffer.from(bytes));
    if (img.isEmpty()) throw new Error('The marked-up picture came out empty. Tap Send to try again.');
    await upload(uploadJpeg(img), note || '');
    if (editor) editor.close();
    bubbleState('sent');
    return { ok: true };
  } catch (err) {
    return { ok: false, message: err.message + ' Your marks and words are kept. Tap Send to try again.' };
  }
});
ipcMain.handle('voice:prepare', () => speech.prepare());
ipcMain.on('voice:start', () => speech.start());
ipcMain.on('voice:audio', (e, samples) => speech.audio(samples));
ipcMain.handle('voice:stop', () => speech.stop());
ipcMain.on('voice:reset', () => speech.reset());
ipcMain.on('open-mic-settings', () => shell.openExternal('ms-settings:privacy-microphone'));

// ---------------------------------------------------------------------------------------------
// Settings window
// ---------------------------------------------------------------------------------------------
function openSettings() {
  if (settingsWin) { settingsWin.show(); settingsWin.focus(); return; }
  settingsWin = new BrowserWindow({
    width: 420, height: 470, resizable: false, maximizable: false, minimizable: false, title: 'BotMonkey settings',
    icon: path.join(ASSETS, 'icon.png'), autoHideMenuBar: true, backgroundColor: '#eef1f3',
    webPreferences: { preload: path.join(__dirname, 'preload-settings.js'), sandbox: true },
  });
  settingsWin.setMenu(null);
  settingsWin.loadFile(path.join(__dirname, 'settings', 'settings.html'));
  settingsWin.on('closed', () => { settingsWin = null; });
}
ipcMain.handle('settings:get', () => ({
  holdMs: settings.holdMs, min: L.HOLD_MIN_MS, max: L.HOLD_MAX_MS,
  openAtLogin: app.getLoginItemSettings().openAtLogin, packaged: app.isPackaged,
  version: app.getVersion(), speech: speech.summary(), configured: !!(config.url && config.token), noAddress: PLACE.noAddress,
}));
ipcMain.handle('settings:set', (e, patch) => {
  if ('holdMs' in patch) { settings.holdMs = L.clampHold(patch.holdMs); bubble && bubble.webContents.send('bubble:hold-ms', settings.holdMs); }
  if ('openAtLogin' in patch) app.setLoginItemSettings({ openAtLogin: !!patch.openAtLogin });
  saveSettings();
  return true;
});
ipcMain.on('settings:check-update', () => checkUpdate());

// ---------------------------------------------------------------------------------------------
// Check for update: latest.json {version, file, sha256, notes} beside the installer
// ---------------------------------------------------------------------------------------------
async function checkUpdate() {
  const parent = settingsWin || undefined;
  if (!UPDATE_BASE) {
    return dialog.showMessageBox(parent, { type: 'info', title: 'BotMonkey', message: "This copy of BotMonkey can't check for updates by itself.", detail: 'Ask Claude to build the newest version for you.' });
  }
  let j;
  try {
    const r = await net.fetch(UPDATE_BASE + 'latest.json', { cache: 'no-store', signal: AbortSignal.timeout(15000) });
    if (!r.ok) throw new Error('HTTP ' + r.status);
    j = await r.json();
  } catch (e) {
    return dialog.showMessageBox(parent, { type: 'warning', title: 'BotMonkey', message: PLACE.noUpdate, detail: PLACE.check });
  }
  if (!L.isNewer(j.version, app.getVersion())) {
    return dialog.showMessageBox(parent, { type: 'info', title: 'BotMonkey', message: `BotMonkey ${app.getVersion()} is the newest version.` });
  }
  const { response } = await dialog.showMessageBox(parent, {
    type: 'question', title: 'BotMonkey', buttons: ['Install now', 'Not now'], defaultId: 0, cancelId: 1,
    message: `BotMonkey ${j.version} is ready. Install it now?`, detail: (j.notes ? j.notes + '\n\n' : '') + 'BotMonkey closes, installs the update and opens again.',
  });
  if (response !== 0) return;
  try {
    const r = await net.fetch(UPDATE_BASE + encodeURIComponent(j.file), { signal: AbortSignal.timeout(10 * 60000) });
    if (!r.ok) throw new Error('HTTP ' + r.status);
    const buf = Buffer.from(await r.arrayBuffer());
    if (crypto.createHash('sha256').update(buf).digest('hex') !== String(j.sha256).toLowerCase()) throw new Error('The download arrived damaged.');
    const file = path.join(os.tmpdir(), path.basename(j.file));
    fs.writeFileSync(file, buf);
    // The installer replaces this copy and starts the new one when it's done.
    spawn(file, ['--updated'], { detached: true, stdio: 'ignore' }).unref();
    app.quit();
  } catch (e) {
    dialog.showMessageBox(parent, { type: 'warning', title: 'BotMonkey', message: "The update didn't download.", detail: e.message + ' Try again later.' });
  }
}

// ---------------------------------------------------------------------------------------------
// Tray and start-up
// ---------------------------------------------------------------------------------------------
function createTray() {
  tray = new Tray(nativeImage.createFromPath(path.join(ASSETS, 'tray.png')));
  tray.setToolTip(PLACE.tray);
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Settings', click: openSettings },
    { label: 'Check for update', click: checkUpdate },
    { type: 'separator' },
    { label: 'Quit BotMonkey', click: () => app.quit() },
  ]));
  tray.on('click', openSettings);
}

app.on('second-instance', () => openSettings());
app.on('window-all-closed', e => { /* the bubble lives in the tray: closing windows never quits */ });

app.whenReady().then(() => {
  loadSettings();
  // Start at login is on by default (set once, on the first run of an installed copy).
  if (app.isPackaged && !settings.loginSet) { app.setLoginItemSettings({ openAtLogin: true }); settings.loginSet = true; saveSettings(); }
  // Only the editor asks for anything, and only for the microphone.
  session.defaultSession.setPermissionRequestHandler((wc, permission, cb) => cb(permission === 'media' && editor && wc === editor.webContents));
  session.defaultSession.setPermissionCheckHandler((wc, permission) => permission === 'media');
  speech = new Speech(path.join(app.getPath('userData'), 'speech'), SPEECH_BASE);
  createBubble();
  createTray();
  screen.on('display-removed', () => { const [x, y] = bubble.getPosition(), p = keepOnScreen(x, y); bubble.setPosition(p.x, p.y); });
});
app.on('before-quit', () => { if (speech) speech.release(); });

// Exposed for the smoke test (tools/smoke.js): never used by the app itself.
if (process.env.MONKEYBOT_SMOKE) module.exports = { tap: () => tap(), hold: () => hold(), get editor() { return editor; }, get bubble() { return bubble; }, upload, uploadJpeg, captureDisplay, config, speech: () => speech };
