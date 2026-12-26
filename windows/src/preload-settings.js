const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('mb', {
  get: () => ipcRenderer.invoke('settings:get'),
  set: patch => ipcRenderer.invoke('settings:set', patch),
  checkUpdate: () => ipcRenderer.send('settings:check-update'),
});
