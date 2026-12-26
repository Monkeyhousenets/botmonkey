const $ = id => document.getElementById(id);
const label = ms => (ms / 1000).toFixed(2) + ' s';
mb.get().then(s => {
  $('ver').textContent = 'Version ' + s.version + ' · tap the bubble to send, hold it to mark up first';
  $('nocfg').hidden = s.configured; $('nocfgp').textContent = s.noAddress;
  const ht = $('ht'); ht.min = s.min; ht.max = s.max; ht.value = s.holdMs; $('hto').textContent = label(s.holdMs);
  ht.addEventListener('input', () => { $('hto').textContent = label(+ht.value); mb.set({ holdMs: +ht.value }); });
  const lg = $('login'); lg.checked = s.openAtLogin;
  if (!s.packaged) { lg.disabled = true; $('loginp').textContent = 'Only the installed copy can start at sign-in.'; }
  lg.addEventListener('change', () => mb.set({ openAtLogin: lg.checked }));
  $('speech').textContent = s.speech + ' Your voice is turned into words on this computer. The sound is never saved and never leaves it.';
});
$('upd').addEventListener('click', () => mb.checkUpdate());
