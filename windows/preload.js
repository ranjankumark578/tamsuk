const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('WinScan', {
  scan: opts => ipcRenderer.invoke('winscan', opts || {}),   // data:image/jpeg URL, or null if cancelled
  devices: () => ipcRenderer.invoke('windevices'),            // { printers: [...], scanners: [...] }
  ocr: dataUrl => ipcRenderer.invoke('winocr', dataUrl),     // [{text, confidence 0-100, bbox}] for one upright image
  print: name => ipcRenderer.invoke('winprint', name || '')   // silent print to the chosen printer
});
