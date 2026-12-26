/**
 * スピーキング練習：シート連携（AI 不使用）
 * スクリプト プロパティ：
 *   TOKEN     アプリと同じ合言葉（最初の接続で自動登録。やり直すときは消す）
 *   SOURCE_ID 登録文の正本シートの ID（読み取りだけ）
 *   TEST_ID   テスト用コピーの ID（履歴の書き込み先）
 *   LIVE      "1" にしたときだけ、正本の学習履歴に書き込む
 */
function doPost(e) {
  var out;
  try {
    var q = JSON.parse(e.postData.contents), p = PropertiesService.getScriptProperties();
    var token = p.getProperty('TOKEN') || '';
    // 最初につながったアプリの合言葉を登録し、以後はその合言葉だけを受け付ける
    if (!token && String(q.token || '').length >= 20 && p.getProperty('SOURCE_ID')) { token = String(q.token); p.setProperty('TOKEN', token); }
    if (token.length < 20 || q.token !== token) throw new Error('合言葉が違います');
    var live = p.getProperty('LIVE') === '1';
    var src = SpreadsheetApp.openById(p.getProperty('SOURCE_ID'));
    if (q.action === 'status') out = status_(src, live ? src : SpreadsheetApp.openById(p.getProperty('TEST_ID')));
    else if (q.action === 'problems') out = { items: problems_(src, Number(q.from), Math.min(50, Number(q.count) || 30)) };
    else if (q.action === 'save') {
      var lock = LockService.getScriptLock(); lock.waitLock(20000);
      try { out = rec_(src, live ? src : SpreadsheetApp.openById(p.getProperty('TEST_ID')), q.session); out.target = live ? '正本' : 'テスト用'; }
      finally { lock.releaseLock(); }
    } else if (q.action === 'speech') out = speech_(q);
    else throw new Error('不明な操作です');
    out.ok = true;
  } catch (err) { out = { ok: false, error: String(err.message || err) }; }
  return ContentService.createTextOutput(JSON.stringify(out)).setMimeType(ContentService.MimeType.JSON);
}
function sheet_(ss, name) { var s = ss.getSheetByName(name); if (!s) throw new Error('シート「' + name + '」がありません'); return s; }
/** 番号が文字で入っていても数で入っていても同じに扱う。空行は飛ばす */
function int_(v) { var s = String(v == null ? '' : v).trim(); return /^\d+(\.0+)?$/.test(s) ? Math.round(Number(s)) : null; }

function problems_(ss, from, count) {
  if (!(from >= 1)) throw new Error('開始番号が正しくありません');
  var seen = {}, all = [];
  sheet_(ss, '登録文').getDataRange().getValues().slice(1).forEach(function (r) {
    var n = int_(r[0]); if (n === null) return;
    if (seen[n]) throw new Error(n + '番が重複しています'); seen[n] = true;
    all.push({ no: n, ja: String(r[1]), en: String(r[2]) });
  });
  return all.filter(function (x) { return x.no >= from; }).slice(0, count);
}
function status_(src, histBook) {
  var nums = sheet_(src, '登録文').getDataRange().getValues().slice(1).map(function (r) { return int_(r[0]); }).filter(function (n) { return n !== null; });
  var rows = hist_(src, histBook).filter(function (r) { return r[0]; });
  var last = null, warn = '';
  for (var i = rows.length - 1; i >= 0; i--) last = Math.max(last || 0, int_(rows[i][6]) || 0) || null; // いちばん進んだ番号
  if (last === null) throw new Error('終了番号の記録がありません');
  if (rows.length && int_(rows[rows.length - 1][6]) === null) warn = '前回（' + rows[rows.length - 1][0] + ' ' + rows[rows.length - 1][2] + '）の終了番号が未記録です。開始番号を確認してください。';
  var rest = nums.filter(function (n) { return n > last; });
  return { last: last, next: rest.length ? Math.min.apply(null, rest) : last + 1, max: Math.max.apply(null, nums), remaining: rest.length, warning: warn };
}
/** 同じ id は同じ行を更新するので、再送しても二重に記録されない */
function save_(ss, s) {
  if (!/^\d{14}$/.test(s.id) || !/^\d{4}-\d\d-\d\d$/.test(s.date) || !/^\d\d:\d\d$/.test(s.start) || !/^(\d\d:\d\d)?$/.test(s.end) || !(s.minutes >= 0 && s.minutes < 600)) throw new Error('記録の形式が正しくありません');
  var sh = sheet_(ss, '学習履歴'), tag = '[ID:' + s.id + ']', v = sh.getDataRange().getDisplayValues();
  var row = 0, lastRow = 1, times = 0, day = 0, total = 0;
  for (var i = 1; i < v.length; i++) {
    if (!v[i][0]) continue;
    lastRow = i + 1;
    if (v[i][7].indexOf(tag) >= 0) { row = i + 1; continue; }
    if (row) continue; // 自分の行より後は累計に含めない
    var m = Number(v[i][4]) || 0; total += m;
    if (v[i][0] === s.date) { day += m; times = Math.max(times, int_(v[i][1]) || 0); }
  }
  if (!row) row = lastRow + 1;
  var endNo = int_(s.endNo);
  var note = s.note + '。' + (endNo === null ? '終了番号は未確認。' : endNo + '番まで完了（' + (s.by || '本人入力') + '）。') + tag;
  sh.getRange(row, 1).setNumberFormat('@'); sh.getRange(row, 3, 1, 2).setNumberFormat('@');
  var line = [s.date, times + 1, s.start, s.end, s.minutes, s.startNo, endNo === null ? '' : endNo, note, day + s.minutes, total + s.minutes];
  sh.getRange(row, 1, 1, 10).setValues([line]);
  SpreadsheetApp.flush();
  var back = sh.getRange(row, 1, 1, 10).getDisplayValues()[0];
  if (back[0] !== s.date || back[2] !== s.start || back[3] !== s.end || back[7] !== note) throw new Error('書き込み後の確認で一致しませんでした');
  return { row: row };
}

/** 録音を、このスクリプトが作った「英語スピーチ」フォルダに保存する。同じ名前と大きさのファイルがあれば増やさない */
function speech_(q) {
  if (!/^英語スピーチ_\d{4}-\d\d-\d\d_\d{6}\.wav$/.test(q.name)) throw new Error('録音の名前が正しくありません');
  var bytes = Utilities.base64Decode(q.data);
  if (bytes.length !== Number(q.size) || bytes.length < 45) throw new Error('録音が途中で切れています');
  var lock = LockService.getScriptLock(); lock.waitLock(60000);
  try {
    var p = PropertiesService.getScriptProperties(), dir = p.getProperty('SPEECH_DIR'), ok = false;
    if (dir) try { ok = !Drive.Files.get(dir, { fields: 'trashed' }).trashed; } catch (e) { ok = false; }
    if (!ok) { dir = Drive.Files.create({ name: '英語スピーチ', mimeType: 'application/vnd.google-apps.folder' }, null, { fields: 'id' }).id; p.setProperty('SPEECH_DIR', dir); }
    var old = Drive.Files.list({ q: "name = '" + q.name + "' and '" + dir + "' in parents and trashed = false", fields: 'files(id,size)' }).files || [];
    for (var i = 0; i < old.length; i++) if (Number(old[i].size) === bytes.length) return { id: old[i].id, again: true };
    var f = Drive.Files.create({ name: q.name, parents: [dir] }, Utilities.newBlob(bytes, 'audio/wav', q.name), { fields: 'id,size' });
    if (Number(f.size) !== bytes.length) throw new Error('ドライブに保存した大きさが合いません');
    return { id: f.id, again: false };
  } finally { lock.releaseLock(); }
}
// テスト中も正本の最新の記録を見て「次の番号」を決める（日付と開始時刻の順に並べる）
function hist_(a, b) {
  var f = function (s) { return sheet_(s, '学習履歴').getDataRange().getDisplayValues().slice(1).filter(function (r) { return r[0]; }); };
  var x = f(a), k = function (r) { return r[0] + ' ' + r[2]; };
  return (a.getId() === b.getId() ? x : x.concat(f(b))).sort(function (p, q) { return k(p) < k(q) ? -1 : k(p) > k(q) ? 1 : 0; });
}
// ChatGPT が正本に書いた同じ回の記録（開始時刻が5分以内で、終了時刻あり）を探す
function match_(src, s) {
  var m = function (t) { return /^\d\d?:\d\d$/.test(t) ? Number(t.split(':')[0]) * 60 + Number(t.split(':')[1]) : NaN; }, best = null;
  sheet_(src, '学習履歴').getDataRange().getDisplayValues().forEach(function (r, i) {
    var d = Math.abs(m(r[2]) - m(s.start));
    if (i && r[0] === s.date && r[7].indexOf('[ID:') < 0 && d <= 5 && m(r[3]) >= m(r[2]) && (!best || d < best.d)) best = { d: d, row: i + 1, start: r[2], end: r[3], minutes: m(r[3]) - m(r[2]), from: int_(r[5]), to: int_(r[6]) };
  });
  return best;
}
// 「終了」と言った時刻が正本にあれば、マイクの時刻よりそちらを優先する。正本が保存先なら、二重に書かない
function rec_(src, book, s) {
  var m = match_(src, s);
  if (!m) return save_(book, s);
  if (src.getId() === book.getId()) return { row: m.row, already: true };
  if (s.end !== m.end) s.note += '。終了と時間はChatGPTの記録に合わせた（アプリの検知は' + (s.end || '不明') + '）';
  s.start = m.start; s.end = m.end; s.minutes = m.minutes;
  if (m.from !== null) s.startNo = m.from;
  if (int_(s.endNo) === null && m.to !== null) s.endNo = m.to;
  if (m.to !== null && int_(s.endNo) === m.to) s.by = 'ChatGPTの記録';
  return save_(book, s);
}
// テスト用シートのアプリの記録を、上の決まりで付け直す
function resync() {
  var p = PropertiesService.getScriptProperties(), src = SpreadsheetApp.openById(p.getProperty('SOURCE_ID')), test = SpreadsheetApp.openById(p.getProperty('TEST_ID'));
  sheet_(test, '学習履歴').getDataRange().getDisplayValues().slice(1).forEach(function (r) {
    var id = /\[ID:(\d{14})\]/.exec(r[7]); if (!id) return;
    rec_(src, test, { id: id[1], date: r[0], start: r[2], end: r[3], minutes: Number(r[4]), startNo: int_(r[5]), endNo: r[6], note: r[7].replace(/。(終了番号は未確認|\d+番まで完了（[^）]*）)。\[ID:.*$/, '') });
  });
  Logger.log(JSON.stringify(sheet_(test, '学習履歴').getDataRange().getDisplayValues().slice(-4)));
}
