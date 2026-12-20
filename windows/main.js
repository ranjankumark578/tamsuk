const { app, BrowserWindow, ipcMain, session } = require('electron');
const { execFile } = require('child_process');
const fs = require('fs'), os = require('os'), path = require('path');

let win;
// one copy at a time: two copies would fight over the saved form and photos
if (!app.requestSingleInstanceLock()) app.quit();
else app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
function createWindow() {
  win = new BrowserWindow({
    width: 1200, height: 900, autoHideMenuBar: true, icon: path.join(__dirname, 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true }
  });
  // a file dropped on the window must not replace the app page (the phone has no such case)
  win.webContents.on('will-navigate', e => e.preventDefault());
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  win.webContents.on('render-process-gone', () => { try { win.reload(); } catch (e) {} });   // page crashed: start it again, the form is auto-saved
  win.loadFile(path.join(__dirname, 'index.html'));
}

// camera (photo / citizenship capture) and clipboard (paste) work like on the phone
const allowed = ['media', 'clipboard-read', 'clipboard-sanitized-write'];
app.whenReady().then(() => {
  session.defaultSession.setPermissionRequestHandler((_wc, perm, cb) => cb(allowed.includes(perm)));
  session.defaultSession.setPermissionCheckHandler((_wc, perm) => allowed.includes(perm));
});

const ps = (file, args = [], hidden = true) => new Promise((resolve, reject) =>
  execFile('powershell.exe', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', path.join(__dirname, file).replace('app.asar', 'app.asar.unpacked'), ...args],
    { windowsHide: hidden }, (err, so, se) => err ? reject(Object.assign(new Error(se || err.message), { code: err.code })) : resolve(so)));

// installed printers (USB / network) and connected scanners
ipcMain.handle('windevices', async () => { try { return JSON.parse(((await ps('detect.ps1')) || '{}').replace(/^\uFEFF/, '').trim() || '{}'); } catch (e) { return { printers: [], scanners: [] }; } });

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
  !win || win.isDestroyed() ? resolve({ ok: false, why: 'no window' }) : win.webContents.print({ silent: !!name, deviceName: name || undefined, printBackground: true, pageSize: 'A4', margins: { marginType: 'none' } },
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
