const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('mb', {
  onShot: cb => ipcRenderer.once('editor:shot', (e, s) => {
    const url = URL.createObjectURL(new Blob([s.png], { type: 'image/png' }));
    cb({ url, hold: s.hold });
  }),
  ready: () => ipcRenderer.send('editor:ready'),
  send: (jpeg, note) => ipcRenderer.invoke('editor:send', jpeg, note),
  sending: () => ipcRenderer.invoke('editor:sending'),
  discard: () => ipcRenderer.send('editor:discard'),
  openMicSettings: () => ipcRenderer.send('open-mic-settings'),
  voice: {
    prepare: () => ipcRenderer.invoke('voice:prepare'),
    start: () => ipcRenderer.send('voice:start'),
    audio: samples => ipcRenderer.send('voice:audio', samples),
    stop: () => ipcRenderer.invoke('voice:stop'),
    reset: () => ipcRenderer.send('voice:reset'),
    onEvent: cb => ipcRenderer.on('voice:event', (e, m) => cb(m)),
  },
});
