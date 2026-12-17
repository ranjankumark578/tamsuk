const { app, BrowserWindow, ipcMain } = require('electron');
const { execFile } = require('child_process');
const fs = require('fs'), os = require('os'), path = require('path');

let win;
function createWindow() {
  win = new BrowserWindow({
    width: 1200, height: 900, autoHideMenuBar: true,
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true }
  });
  win.loadFile(path.join(__dirname, 'index.html'));
}

const ps = (file, args = [], hidden = true) => new Promise((resolve, reject) =>
  execFile('powershell.exe', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', path.join(__dirname, file).replace('app.asar', 'app.asar.unpacked'), ...args],
    { windowsHide: hidden }, (err, so, se) => err ? reject(Object.assign(new Error(se || err.message), { code: err.code })) : resolve(so)));

// installed printers (USB / network) and connected scanners
ipcMain.handle('windevices', async () => JSON.parse((await ps('detect.ps1')) || '{}'));

// scan one page: chosen scanner, or the Windows scanner dialog when none is chosen
ipcMain.handle('winscan', async (_e, opts = {}) => {
  const out = path.join(os.tmpdir(), 'tamsuk-scan-' + Date.now() + '.jpg');
  try {
    await ps('winscan.ps1', ['-Out', out, '-Dpi', String(opts.dpi || 200), '-DeviceId', opts.deviceId || ''], false);
  } catch (e) {
    if (e.code === 2) return null;   // cancelled
    throw e;
  }
  const b = fs.readFileSync(out); fs.unlinkSync(out);
  return 'data:image/jpeg;base64,' + b.toString('base64');
});

// print the page; with a printer name it prints straight to it, otherwise the Windows print dialog opens
ipcMain.handle('winprint', (_e, name) => new Promise(resolve =>
  win.webContents.print({ silent: !!name, deviceName: name || undefined, printBackground: true, pageSize: 'A4', margins: { marginType: 'none' } },
    (ok, why) => resolve({ ok, why }))));

// ── Offline Nepali + English OCR (Tesseract). Returns words in the same shape as Android's ML Kit bridge. ──
let ocrWorker;
const langPath = path.join(__dirname, 'tessdata').replace('app.asar', 'app.asar.unpacked');
const getWorker = () => ocrWorker ||= (async () => {
  const { createWorker } = require('tesseract.js');
  const w = await createWorker(['nep', 'eng'], 1, { langPath, gzip: false, cachePath: os.tmpdir() });
  await w.setParameters({ tessedit_pageseg_mode: '11', preserve_interword_spaces: '1', user_defined_dpi: '300' });
  return w;
})().catch(e => { ocrWorker = null; throw e; });

let ocrQueue = Promise.resolve();   // one image at a time
ipcMain.handle('winocr', (_e, dataUrl) => (ocrQueue = ocrQueue.catch(() => {}).then(async () => {
  const w = await getWorker();
  const { data } = await w.recognize(Buffer.from(dataUrl.split(',')[1], 'base64'), {}, { blocks: true });
  const words = data.words || (data.blocks || []).flatMap(b => b.paragraphs.flatMap(p => p.lines.flatMap(l => l.words)));
  return words.filter(x => x.text && x.text.trim()).map(x => ({ text: x.text, confidence: x.confidence, bbox: x.bbox }));
})));

app.whenReady().then(createWindow);
app.on('window-all-closed', () => app.quit());
