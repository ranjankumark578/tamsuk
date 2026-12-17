// Downloads the best-quality Nepali + English Tesseract models once, so reading works offline.
const fs = require('fs'), path = require('path'), https = require('https');
const dir = path.join(__dirname, 'tessdata'); fs.mkdirSync(dir, { recursive: true });
const get = (url, to) => new Promise((ok, no) => https.get(url, r => {
  if (r.statusCode >= 300 && r.statusCode < 400 && r.headers.location) return get(r.headers.location, to).then(ok, no);
  if (r.statusCode !== 200) return no(new Error(url + ' -> ' + r.statusCode));
  r.pipe(fs.createWriteStream(to)).on('finish', ok).on('error', no);
}).on('error', no));
(async () => {
  for (const l of ['nep', 'eng']) {
    const f = path.join(dir, l + '.traineddata');
    if (fs.existsSync(f) && fs.statSync(f).size > 1e6) continue;
    console.log('downloading', l); await get(`https://github.com/tesseract-ocr/tessdata_best/raw/main/${l}.traineddata`, f);
  }
})().catch(e => { console.error(e.message); process.exit(1); });
