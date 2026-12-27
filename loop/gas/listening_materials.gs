/**
 * リスニング教材（Googleドライブ ⇄ ループリスニング）
 *
 * 1) downloadAll … 依頼書の8本を公式URLから取得し、カテゴリーのフォルダに保存する。何回実行しても重複しない
 * 2) doPost      … アプリが教材の一覧と音声を受け取る窓口（接続キーが必要。12フォルダの中の音声だけを渡す）
 * 3) doGet       … 公開したURLを開くと、ドライブに「00_アプリ接続リンク」を作る（画面にキーは出さない）
 *
 * 既存のファイルは変更も削除もしない。
 */
const ROOT_ID = '1fWNx9nAAdLD8qeSE9Ak08hKrmrOyyOLg';   // 1 英語学習／リスニング教材
const APP_URL = 'https://naachi0116-droid.github.io/Listening/loop/';
const CATS = ['01_スーパー・買い物','02_レストラン・カフェ','03_日常会話・雑談','04_ホテル・旅行','05_病院・薬局','06_電話対応',
  '07_学校・習い事','08_職場での会話','09_商談・価格交渉','10_配送・物流トラブル','11_オランダ人の英語','12_その他各国の英語'];
const PART = 4 * 1024 * 1024;
const EL = 'https://www.elllo.org/';
const ITEMS = [
  {cat:10, name:'【A2】オランダの地形・自然_ELLLO_オランダ.mp3', url:EL+'Audio/1ME-A2BEG/A2-033-ELISE-NETHERLANDS.mp3', page:EL+'video/A2BEG/A2-033-ELISE-NETHERLANDS.htm', speaker:'Elise'},
  {cat:10, name:'【A2】都会と田舎の生活の違い_ELLLO_オランダ.mp3', url:EL+'Audio/1ME-A2BEG/A2-021-ELISE-CITY-COUNTRY.mp3', page:EL+'video/A2BEG/A2-021-ELISE-CITY-COUNTRY.htm', speaker:'Elise'},
  {cat:10, name:'【A2】季節と年間行事_ELLLO_オランダ.mp3', url:EL+'Audio/1ME-A2BEG/A2-043-ELISE-MONTHS.mp3', page:EL+'video/A2BEG/A2-043-ELISE-MONTHS.htm', speaker:'Elise'},
  {cat:8,  name:'【推定A2】価格について話す_BusinessEnglishPod.mp3', url:'https://traffic.libsyn.com/secure/bizpod/925English-L037-Prices.mp3'},
  {cat:9,  name:'【推定B1】配送状況の確認_BusinessEnglishPod.mp3', url:'https://traffic.libsyn.com/bizpod/BEP120-Mob.mp3'},
  {cat:5,  name:'【推定B1】電話でのトラブル対応_BusinessEnglishPod.mp3', url:'https://traffic.libsyn.com/secure/bizpod/BEP015c-Telephoning-Help.mp3'},
  {cat:5,  name:'【推定B2】電話でのクレーム対応_BusinessEnglishPod.mp3', url:'https://traffic.libsyn.com/secure/bizpod/BEP261-Complaints2.mp3'},
  {cat:8,  name:'【推定B2】価格・取引条件の交渉_BusinessEnglishPod.mp3', url:'https://traffic.libsyn.com/bizpod/BEP358-Purchasing4.mp3'}
];

/* ---------- 1) ダウンロード ---------- */
function downloadAll() {
  const folders = catFolders_(true), info = info_(), out = [];
  let ok = 0, had = 0;
  ITEMS.forEach(function (it) {
    try {
      const folder = folders[CATS[it.cat]];
      const same = folder.getFilesByName(it.name);
      if (same.hasNext()) {                                   // 同じ名前があれば取り直さない
        const f = same.next();
        info[f.getId()] = Object.assign({}, info[f.getId()], meta_(it));
        had++; out.push('保存済み　' + it.name); return;
      }
      const res = UrlFetchApp.fetch(it.url, {muteHttpExceptions: true, followRedirects: true});
      if (res.getResponseCode() !== 200) throw new Error('HTTP ' + res.getResponseCode());
      const bytes = res.getContent();
      checkAudio_(bytes);
      const md5 = md5_(bytes);
      const dup = Object.keys(info).filter(function (id) { return info[id].md5 === md5 && alive_(id); })[0];
      if (dup) { had++; out.push('同じ音声が保存済み　' + it.name); return; }
      const file = folder.createFile(Utilities.newBlob(bytes, 'audio/mpeg', it.name));
      info[file.getId()] = Object.assign(meta_(it), {md5: md5});
      ok++; out.push('保存しました　' + it.name + '（' + (bytes.length / 1048576).toFixed(1) + 'MB）');
    } catch (e) { out.push('★取得できず　' + it.name + '：' + e.message); }
  });
  saveInfo_(info);
  key_();
  out.unshift('対象 ' + ITEMS.length + '件／新しく保存 ' + ok + '件／保存済み ' + had + '件／失敗 ' + (ITEMS.length - ok - had) + '件');
  console.log(out.join('\n'));
  return out.join('\n');
}
function meta_(it) { return {url: it.url, page: it.page || '', speaker: it.speaker || ''}; }
// エラーページ（HTML）を音声として保存しないための確認
function checkAudio_(b) {
  const u = function (i) { return b[i] & 0xff; };
  const id3 = u(0) === 0x49 && u(1) === 0x44 && u(2) === 0x33, sync = u(0) === 0xff && (u(1) & 0xe0) === 0xe0;
  if (b.length < 50000 || !(id3 || sync)) throw new Error('MP3ではありません（エラーページの可能性）');
}

/* ---------- 2) アプリへの窓口 ---------- */
function doPost(e) {
  let r;
  try {
    const q = JSON.parse(e.postData.contents);
    if (!q.k || q.k !== key_()) r = {error: '接続キーが違います'};
    else if (q.a === 'list') r = {files: list_()};
    else if (q.a === 'get') r = get_(q.id, Math.max(0, Math.floor(+q.part || 0)));
    else r = {error: '不明な操作です'};
  } catch (err) { r = {error: String(err && err.message || err)}; }
  return ContentService.createTextOutput(JSON.stringify(r)).setMimeType(ContentService.MimeType.JSON);
}
function list_() {
  const folders = catFolders_(false), info = info_(), out = [];
  CATS.forEach(function (c) {
    if (!folders[c]) return;
    const it = folders[c].getFiles();
    while (it.hasNext()) {
      const f = it.next(), n = f.getName();
      if (!isAudio_(f)) continue;
      const x = info[f.getId()] || {};
      out.push({id: f.getId(), name: n, cat: c, size: f.getSize(), md5: x.md5 || '', url: x.url || '', speaker: x.speaker || '', ref: x.page ? officialText_(x.page) : ''});
    }
  });
  return out;
}
function isAudio_(f) { return /^audio\//.test(f.getMimeType()) || /\.(mp3|m4a|wav|aac|ogg)$/i.test(f.getName()); }
function get_(id, part) {
  const f = DriveApp.getFileById(id), ps = f.getParents(), folders = catFolders_(false);
  const okIds = Object.keys(folders).map(function (c) { return folders[c].getId(); });
  let ok = false; while (ps.hasNext()) if (okIds.indexOf(ps.next().getId()) >= 0) ok = true;
  if (!ok || !isAudio_(f)) return {error: '教材フォルダの音声ではありません'};
  if (f.getSize() > 48 * 1024 * 1024) return {error: 'ファイルが大きすぎます（48MBまで）'};
  const b = f.getBlob().getBytes();
  return {part: part, parts: Math.ceil(b.length / PART), size: b.length, type: f.getMimeType(), md5: part === 0 ? md5_(b) : '',
          data: Utilities.base64Encode(b.slice(part * PART, (part + 1) * PART))};
}
// 公式スクリプト：公式ページから読み、文字起こしの聞き間違いを直すためにアプリへ渡す（6時間は覚えておく）
function officialText_(page) {
  const c = CacheService.getScriptCache(), k = 'ref_' + md5_(Utilities.newBlob(page).getBytes()), hit = c.get(k);
  if (hit !== null) return hit;
  let t = '';
  try {
    const m = UrlFetchApp.fetch(page, {muteHttpExceptions: true}).getContentText('UTF-8').match(/<div[^>]*id="transcript"[^>]*>([\s\S]*?)<\/div>/i);
    if (m) t = m[1].replace(/<[^>]+>/g, ' ').replace(/&nbsp;/g, ' ').replace(/&rsquo;|&#0?39;|&#8217;/g, "'").replace(/&quot;/g, '"').replace(/&amp;/g, '&').replace(/\s+/g, ' ').trim();
  } catch (e) {}
  if (t) c.put(k, t, 21600);
  return t;
}

/* ---------- 3) 接続リンク ---------- */
function doGet() {
  const url = ScriptApp.getService().getUrl(), root = DriveApp.getFolderById(ROOT_ID), name = '00_アプリ接続リンク.txt';
  const link = APP_URL + '#drive=' + encodeURIComponent(url + '|' + key_());
  const text = 'スマホでこのリンクを開くと、ループリスニングがドライブの教材とつながります。\nアプリ版では、リンクをコピーして「ライブラリ」の「Googleドライブの教材」の欄に貼ってください。\nほかの人には渡さないでください。\n\n' + link + '\n';
  const it = root.getFilesByName(name);
  if (it.hasNext()) it.next().setContent(text); else root.createFile(name, text, 'text/plain');
  return HtmlService.createHtmlOutput('<meta name="viewport" content="width=device-width"><p style="font:18px sans-serif;padding:20px">準備ができました。<br>Googleドライブの「1 英語学習／リスニング教材」にある「' + name + '」を開き、中のリンクを押してください。</p>');
}

/* ---------- 共通 ---------- */
function catFolders_(create) {
  const root = DriveApp.getFolderById(ROOT_ID), r = {}, it = root.getFolders();
  while (it.hasNext()) { const f = it.next(); if (CATS.indexOf(f.getName()) >= 0 && !r[f.getName()]) r[f.getName()] = f; }
  if (create) CATS.forEach(function (c) { if (!r[c]) r[c] = root.createFolder(c); });
  return r;
}
function md5_(b) { return Utilities.computeDigest(Utilities.DigestAlgorithm.MD5, b).map(function (x) { return ('0' + (x & 0xff).toString(16)).slice(-2); }).join(''); }
function alive_(id) { try { return !DriveApp.getFileById(id).isTrashed(); } catch (e) { return false; } }
function info_() { return JSON.parse(PropertiesService.getScriptProperties().getProperty('info') || '{}'); }
function saveInfo_(o) { PropertiesService.getScriptProperties().setProperty('info', JSON.stringify(o)); }
function key_() {
  const p = PropertiesService.getScriptProperties(); let k = p.getProperty('key');
  if (!k) { k = (Utilities.getUuid() + Utilities.getUuid()).replace(/-/g, ''); p.setProperty('key', k); }
  return k;
}
