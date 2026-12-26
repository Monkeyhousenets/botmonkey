const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('mb', {
  holdMs: () => ipcRenderer.invoke('bubble:hold-ms'),
  onHoldMs: cb => ipcRenderer.on('bubble:hold-ms', (e, ms) => cb(ms)),
  onState: cb => ipcRenderer.on('bubble:state', (e, s) => cb(s)),
  tap: () => ipcRenderer.send('bubble:tap'),
  hold: () => ipcRenderer.send('bubble:hold'),
  dragStart: () => ipcRenderer.send('bubble:drag-start'),
  drag: (dx, dy) => ipcRenderer.send('bubble:drag', dx, dy),
  dragEnd: () => ipcRenderer.send('bubble:drag-end'),
});
