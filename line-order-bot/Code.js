/**
 * LINE 群組點餐機器人(Google Apps Script + Google 試算表)
 *
 * 群組裡的自由打字點餐 → 自動記進試算表,打「統計」回今日總量。
 *   707牛肉麵湯不用多        → 707|牛肉湯調理包|1|不用多
 *   507\n打拋豬肉飯          → 507|打拋豬肉飯|1
 *   606排骨飯x2謝謝          → 606|排骨肉|2
 *
 * 規則:
 *   - 只有「開頭是房號(3~4 位數字)」的訊息才算點餐;其他聊天、貼圖一律略過,不存。
 *   - 品項靠試算表「品項」分頁的別名對照,一則訊息可以點好幾樣、好幾個房號。
 *   - 數量預設 1;x2、×2、*2、+2、2份、兩份、兩個、品項後面直接接 2 都可以。
 *   - 謝謝、麻煩了這類客套話丟掉,其他多出來的字(不用多、少飯…)存成備註。
 *   - 開頭是房號但認不出品項 → 回「沒看懂」,把漏掉的說法補進「品項」分頁即可。
 *   - 點錯了直接在 LINE「收回」那則訊息,試算表裡那筆會自動刪掉。
 *
 * 安裝步驟見同資料夾的 README.md。整個檔案貼進 Apps Script 的「程式碼.gs」即可。
 */

// ======================= 設定(可以改) =======================

/** 營業日從幾點開始。6 = 早上 6 點以前的單算前一天,跨夜點餐不會被切成兩天。 */
var DAY_START_HOUR = 6;
/** 台灣時間(台灣沒有夏令時間,固定 +8)。 */
var TIME_ZONE = 'Asia/Taipei';
var UTC_OFFSET_HOURS = 8;
/** 每筆點餐回一句「✅ 707 排骨肉 ×1」確認(取代原本回 OK 貼圖)。不想要就改成 false。 */
var CONFIRM_EACH_ORDER = true;
/** 打這些字會回今日統計。 */
var STATS_COMMANDS = ['統計', '總計', '今日統計', '統計一下'];

var SHEET_ORDERS = '訂單';
var SHEET_ITEMS = '品項';
var SHEET_SUMMARY = '今日統計';
var ORDER_HEADERS = ['時間', '營業日', '房號', '品項', '數量', '備註', '原始訊息', '訊息ID'];

/** 第一次執行 setup 時寫進「品項」分頁的範例,之後直接在試算表裡改就好。 */
var DEFAULT_ITEMS = [
  ['牛肉湯調理包', '牛肉麵湯、牛肉湯'],
  ['排骨肉', '排骨飯'],
  ['打拋豬肉飯', '打拋豬、打拋'],
];

var WELCOME_TEXT = [
  '大家好,我是點餐小幫手 🍱',
  '點餐請用「房號+品項」,例如:',
  '707 排骨飯',
  '507 打拋豬肉飯 x2',
  '',
  '打「統計」看今天的總量。',
  '點錯了直接「收回」那則訊息,我會自動刪掉。',
  '只有開頭是房號的訊息會被記錄,其他聊天不會存。',
].join('\n');

// ======================= 解析(純文字處理,不碰試算表) =======================

var NUM_ = '(\\d{1,2}|[一二兩两三四五六七八九十]{1,3})';
var UNIT_ = '(?:份|個|个|碗|盒|包|杯|顆|条|條|罐|瓶|袋|片|客|入)';
var QTY_AFTER_ = [
  new RegExp('^\\s*[xX×*]\\s*' + NUM_),               // x2  ×2  *2
  new RegExp('^\\s*\\+\\s*' + NUM_),                  // +2
  new RegExp('^\\s*' + NUM_ + '\\s*' + UNIT_),        // 2份  兩份  2 個
  /^\s*(\d{1,2})(?!\d)/,                               // 排骨飯2 / 排骨飯 2
];
var QTY_BEFORE_ = [
  new RegExp(NUM_ + '\\s*' + UNIT_ + '\\s*$'),         // 兩份排骨飯
  new RegExp(NUM_ + '\\s*[xX×*]\\s*$'),                // 2x排骨飯
  /^\s*(\d{1,2})\s*$/,                                  // 707 2 排骨飯
];
var CN_DIGIT_ = { '零': 0, '〇': 0, '一': 1, '二': 2, '兩': 2, '两': 2, '三': 3, '四': 4,
  '五': 5, '六': 6, '七': 7, '八': 8, '九': 9 };

/** 客套話:從備註裡拿掉(長的放前面)。 */
var FILLER_WORDS_ = ['謝謝你們', '謝謝你', '謝謝妳', '謝謝', '謝囉', '謝啦', '謝了', '感謝', '感恩',
  '多謝', '麻煩你了', '麻煩妳了', '麻煩了', '麻煩', '拜託', '我要', '幫我', '給我', '謝', 'thx', 'thanks', 'tks'];
/** 備註只剩這些單字時視為沒有備註。 */
var FILLER_LEFTOVER_ = ['來', '要', '點', '請', '的', '喔', '哦', '唷', '呦', '啊', '呀', '囉', '嗎', '哈', '嗯', '各'];
var TRIM_CHARS_ = /^[\s,，、。.!！~～:：;；\-—_+()（）\[\]【】]+|[\s,，、。.!！~～:：;；\-—_+()（）\[\]【】]+$/g;

/** 中文或阿拉伯數字 → 整數(1~99),看不懂回 null。 */
function parseQty(s) {
  if (/^\d+$/.test(s)) return parseInt(s, 10);
  if (s.length === 1 && CN_DIGIT_[s] != null) return CN_DIGIT_[s];
  var m = s.match(/^([一二兩两三四五六七八九])?十([一二三四五六七八九])?$/);
  if (m) return (m[1] ? CN_DIGIT_[m[1]] : 1) * 10 + (m[2] ? CN_DIGIT_[m[2]] : 0);
  return null;
}

/** 全形轉半形、統一換行。 */
function normalizeText(s) {
  var t = String(s == null ? '' : s);
  if (typeof t.normalize === 'function') t = t.normalize('NFKC');
  return t.replace(/\r\n?/g, '\n');
}

/**
 * 「品項」分頁的資料 → 別名清單(長的排前面,先比對長的:「牛肉麵湯」優先於「牛肉湯」)。
 * rows: [[品項, '別名1、別名2'], ...]
 */
function buildAliases(rows) {
  var list = [];
  var seen = {};
  (rows || []).forEach(function (row) {
    var item = normalizeText(row[0]).trim();
    if (!item) return;
    var names = [item].concat(normalizeText(row[1]).split(/[,、;\/\s]+/));
    names.forEach(function (n) {
      var alias = n.replace(/\s+/g, '').toLowerCase();
      if (!alias || seen[alias]) return;
      seen[alias] = true;
      list.push({ alias: alias, item: item });
    });
  });
  list.sort(function (a, b) { return b.alias.length - a.alias.length; });
  return list;
}

/** 別名清單裡的品項名稱(不重複,照試算表順序)。 */
function itemNamesOf(rows) {
  var out = [];
  (rows || []).forEach(function (row) {
    var item = normalizeText(row[0]).trim();
    if (item && out.indexOf(item) < 0) out.push(item);
  });
  return out;
}

function isStatsCommand(text) {
  var t = normalizeText(text).replace(/\s+/g, '');
  return STATS_COMMANDS.indexOf(t) >= 0;
}

/** 找出房號的位置:3~4 位數字,前後不能是數字,也不能是價錢(100元)或數量(x100)。 */
function findRooms_(text) {
  var re = /\d{3,4}/g;
  var out = [];
  var m;
  while ((m = re.exec(text))) {
    var start = m.index;
    var end = start + m[0].length;
    if (start > 0 && /\d/.test(text[start - 1])) continue;
    if (end < text.length && /\d/.test(text[end])) continue;
    var before = text.slice(0, start).replace(/\s+$/, '');
    if (/[xX×*+$]$/.test(before)) continue;
    if (/^\s*(元|塊|圓|\$|份|個|碗|盒|杯)/.test(text.slice(end))) continue;
    out.push({ room: m[0], start: start, end: end });
  }
  return out;
}

/** 備註清理:拿掉客套話與頭尾標點,換行變空白。 */
function cleanNote_(s) {
  var t = s.replace(/\s+/g, ' ');
  FILLER_WORDS_.forEach(function (w) { t = t.replace(new RegExp(w, 'gi'), ' '); });
  t = t.replace(/\s+/g, ' ').replace(TRIM_CHARS_, '').trim();
  if (FILLER_LEFTOVER_.indexOf(t) >= 0) t = '';
  return t;
}

/** 在一段文字(房號後面的部分)裡找品項、數量、備註。 */
function parseSegmentBody_(body, aliases) {
  var lower = body.toLowerCase();
  var hits = [];
  var i = 0;
  while (i < lower.length) {
    var hit = null;
    for (var k = 0; k < aliases.length; k++) {
      if (lower.startsWith(aliases[k].alias, i)) { hit = aliases[k]; break; }
    }
    if (hit) {
      hits.push({ item: hit.item, start: i, end: i + hit.alias.length });
      i += hit.alias.length;
    } else {
      i++;
    }
  }
  if (!hits.length) return [];

  var orders = [];
  var cursor = 0;        // 上一個品項(含數量)結束的位置
  var leading = '';      // 第一個品項前面多出來的字,併進第一筆備註
  for (var h = 0; h < hits.length; h++) {
    var hitH = hits[h];
    // 品項前面的數量(兩份排骨飯)
    var gap = body.slice(cursor, hitH.start);
    var qtyBefore = null;
    for (var b = 0; b < QTY_BEFORE_.length && qtyBefore == null; b++) {
      var mb = gap.match(QTY_BEFORE_[b]);
      if (mb && parseQty(mb[1]) != null) {
        qtyBefore = parseQty(mb[1]);
        gap = gap.slice(0, mb.index);
      }
    }
    if (h === 0) leading = gap;
    else orders[h - 1].noteRaw += gap;

    // 品項後面的數量(排骨飯x2)
    var after = body.slice(hitH.end, h + 1 < hits.length ? hits[h + 1].start : body.length);
    var qtyAfter = null;
    var consumed = 0;
    for (var a = 0; a < QTY_AFTER_.length && qtyAfter == null; a++) {
      var ma = after.match(QTY_AFTER_[a]);
      if (ma && parseQty(ma[1]) != null) {
        qtyAfter = parseQty(ma[1]);
        consumed = ma[0].length;
      }
    }
    var qty = qtyAfter != null ? qtyAfter : (qtyBefore != null ? qtyBefore : 1);
    if (qty < 1) qty = 1;
    orders.push({ item: hitH.item, qty: qty, noteRaw: '' });
    cursor = hitH.end + consumed;
  }
  orders[orders.length - 1].noteRaw += body.slice(cursor);
  orders[0].noteRaw = leading + ' ' + orders[0].noteRaw;

  return orders.map(function (o) {
    return { item: o.item, qty: o.qty, note: cleanNote_(o.noteRaw) };
  });
}

/**
 * 解析一則訊息。
 * 回傳 null:不是點餐(開頭不是房號),直接略過。
 * 否則回傳 { orders: [{room, item, qty, note}], unknown: [{room, text}] }
 *   unknown = 有房號但認不出品項的段落,要回「沒看懂」。
 */
function parseOrders(text, aliases) {
  var t = normalizeText(text).trim();
  if (!t) return null;
  var rooms = findRooms_(t);
  // 第一個房號前面只能有空白或符號(例如「#707」),否則就是一般聊天
  if (!rooms.length || /[^\s#＃@*\-—.。:：]/.test(t.slice(0, rooms[0].start))) return null;

  var result = { orders: [], unknown: [] };
  for (var r = 0; r < rooms.length; r++) {
    var room = rooms[r].room;
    var segEnd = r + 1 < rooms.length ? rooms[r + 1].start : t.length;
    var body = t.slice(rooms[r].end, segEnd).replace(/^\s*(?:號房|房|號|号)/, '');
    var found = parseSegmentBody_(body, aliases);
    if (found.length) {
      found.forEach(function (o) {
        result.orders.push({ room: room, item: o.item, qty: o.qty, note: o.note });
      });
    } else {
      result.unknown.push({ room: room, text: (room + body).replace(/\s+/g, ' ').trim() });
    }
  }
  return result;
}

/** 時間(毫秒)→ 營業日 'yyyy-MM-dd'(台灣時間,DAY_START_HOUR 點前算前一天)。 */
function businessDay(ms) {
  var shifted = new Date(ms + (UTC_OFFSET_HOURS - DAY_START_HOUR) * 3600 * 1000);
  return shifted.toISOString().slice(0, 10);
}

function formatOrderLine_(o) {
  return o.room + ' ' + o.item + ' ×' + o.qty + (o.note ? '(' + o.note + ')' : '');
}

/** 點餐後要回的話(確認 + 沒看懂)。沒有要回的就回空字串。 */
function buildReplyText(result, itemNames) {
  var lines = [];
  if (CONFIRM_EACH_ORDER && result.orders.length) {
    result.orders.forEach(function (o) { lines.push('✅ ' + formatOrderLine_(o)); });
  }
  if (result.unknown.length) {
    if (lines.length) lines.push('');
    result.unknown.forEach(function (u) { lines.push('🤔 沒看懂:「' + u.text + '」'); });
    if (itemNames && itemNames.length) {
      var shown = itemNames.slice(0, 30).join('、') + (itemNames.length > 30 ? '…' : '');
      lines.push('目前認得的品項:' + shown);
    }
    lines.push('請換個說法再傳一次,或請管理員把這個說法加進「品項」表。');
  }
  return lines.join('\n');
}

/** 今日統計的文字。orders: [{room, item, qty, note}],day: 'yyyy-MM-dd'。 */
function buildStatsText(orders, day) {
  var label = day.slice(5).replace('-', '/');
  if (!orders.length) return '📋 ' + label + ' 還沒有人點餐。';

  var byItem = {};
  var itemOrder = [];
  var total = 0;
  orders.forEach(function (o) {
    if (!byItem[o.item]) { byItem[o.item] = { qty: 0, rooms: {}, roomOrder: [] }; itemOrder.push(o.item); }
    var it = byItem[o.item];
    it.qty += o.qty;
    total += o.qty;
    if (!it.rooms[o.room]) { it.rooms[o.room] = { qty: 0, notes: [] }; it.roomOrder.push(o.room); }
    it.rooms[o.room].qty += o.qty;
    if (o.note && it.rooms[o.room].notes.indexOf(o.note) < 0) it.rooms[o.room].notes.push(o.note);
  });

  var lines = ['📋 ' + label + ' 點餐統計(共 ' + total + ' 份)'];
  itemOrder.forEach(function (name) {
    var it = byItem[name];
    var rooms = it.roomOrder.map(function (room) {
      var r = it.rooms[room];
      return room + (r.qty > 1 ? '×' + r.qty : '') + (r.notes.length ? '(' + r.notes.join('/') + ')' : '');
    });
    lines.push('・' + name + ' ×' + it.qty + ':' + rooms.join('、'));
  });
  return lines.join('\n');
}

// ======================= LINE webhook(以下才會用到 Google 服務) =======================

function doPost(e) {
  try {
    var body = JSON.parse(e.postData.contents);
    (body.events || []).forEach(function (ev) {
      try {
        handleEvent_(ev);
      } catch (err) {
        console.error('處理事件失敗', err && err.stack ? err.stack : err, JSON.stringify(ev));
      }
    });
  } catch (err) {
    console.error('webhook 內容解析失敗', err);
  }
  return ContentService.createTextOutput('OK');
}

function doGet() {
  return ContentService.createTextOutput('LINE 點餐機器人運作中');
}

function handleEvent_(ev) {
  if (isDuplicateEvent_(ev)) return;

  if (ev.type === 'join') {
    reply_(ev.replyToken, WELCOME_TEXT);
    return;
  }
  if (ev.type === 'unsend' && ev.unsend) {
    removeOrdersByMessageId_(ev.unsend.messageId);
    return;
  }
  if (ev.type !== 'message' || !ev.message || ev.message.type !== 'text') return;

  var text = ev.message.text;
  var when = ev.timestamp || Date.now();

  if (isStatsCommand(text)) {
    var day = businessDay(when);
    reply_(ev.replyToken, buildStatsText(readOrdersOfDay_(day), day));
    return;
  }

  var itemRows = readItemRows_();
  var result = parseOrders(text, buildAliases(itemRows));
  if (!result) return; // 一般聊天:不記錄、不回話

  if (result.orders.length) saveOrders_(result.orders, when, text, ev.message.id);
  var msg = buildReplyText(result, itemNamesOf(itemRows));
  if (msg) reply_(ev.replyToken, msg);
}

/** LINE 偶爾會重送同一個事件,用 webhookEventId 擋掉,避免重複記帳。 */
function isDuplicateEvent_(ev) {
  if (!ev.webhookEventId) return false;
  var cache = CacheService.getScriptCache();
  var key = 'ev_' + ev.webhookEventId;
  if (cache.get(key)) return true;
  cache.put(key, '1', 21600);
  return false;
}

function reply_(replyToken, text) {
  if (!replyToken || !text) return;
  var token = PropertiesService.getScriptProperties().getProperty('LINE_TOKEN');
  if (!token) {
    console.error('尚未設定 LINE_TOKEN(專案設定 → 指令碼屬性)');
    return;
  }
  var res = UrlFetchApp.fetch('https://api.line.me/v2/bot/message/reply', {
    method: 'post',
    contentType: 'application/json',
    headers: { Authorization: 'Bearer ' + token },
    payload: JSON.stringify({ replyToken: replyToken, messages: [{ type: 'text', text: text.slice(0, 5000) }] }),
    muteHttpExceptions: true,
  });
  if (res.getResponseCode() !== 200) {
    console.error('LINE 回覆失敗', res.getResponseCode(), res.getContentText());
  }
}

function getSpreadsheet_() {
  var id = PropertiesService.getScriptProperties().getProperty('SPREADSHEET_ID');
  return id ? SpreadsheetApp.openById(id) : SpreadsheetApp.getActiveSpreadsheet();
}

function getSheet_(name) {
  var sheet = getSpreadsheet_().getSheetByName(name);
  if (!sheet) throw new Error('找不到「' + name + '」分頁,請先執行 setup');
  return sheet;
}

function readItemRows_() {
  var sheet = getSheet_(SHEET_ITEMS);
  var last = sheet.getLastRow();
  if (last < 2) return [];
  return sheet.getRange(2, 1, last - 1, 2).getDisplayValues();
}

function saveOrders_(orders, when, rawText, messageId) {
  var sheet = getSheet_(SHEET_ORDERS);
  var time = new Date(when);
  var day = businessDay(when);
  var rows = orders.map(function (o) {
    return [time, day, o.room, o.item, o.qty, o.note, rawText, String(messageId || '')];
  });
  var formats = rows.map(function () {
    return ['yyyy/mm/dd hh:mm', '@', '@', '@', '0', '@', '@', '@'];
  });
  var lock = LockService.getScriptLock();
  lock.waitLock(20000);
  try {
    var range = sheet.getRange(sheet.getLastRow() + 1, 1, rows.length, ORDER_HEADERS.length);
    range.setNumberFormats(formats); // 營業日、房號、訊息ID 存成文字,避免被試算表自動轉成日期或數字
    range.setValues(rows);
    SpreadsheetApp.flush();
  } finally {
    lock.releaseLock();
  }
}

/** 只讀最後 3000 筆,一天的單不會超過這個數量。 */
function readRecentOrderRows_(sheet) {
  var last = sheet.getLastRow();
  if (last < 2) return { first: 2, values: [] };
  var first = Math.max(2, last - 2999);
  return { first: first, values: sheet.getRange(first, 1, last - first + 1, ORDER_HEADERS.length).getValues() };
}

function cellToDay_(v) {
  if (v instanceof Date) return Utilities.formatDate(v, TIME_ZONE, 'yyyy-MM-dd');
  return String(v).trim();
}

function readOrdersOfDay_(day) {
  var data = readRecentOrderRows_(getSheet_(SHEET_ORDERS));
  var out = [];
  data.values.forEach(function (row) {
    if (cellToDay_(row[1]) !== day || !row[3]) return;
    out.push({ room: String(row[2]), item: String(row[3]), qty: Number(row[4]) || 1, note: String(row[5] || '') });
  });
  return out;
}

/** 有人在 LINE 收回訊息 → 刪掉那則訊息記下的單。 */
function removeOrdersByMessageId_(messageId) {
  if (!messageId) return;
  var sheet = getSheet_(SHEET_ORDERS);
  var lock = LockService.getScriptLock();
  lock.waitLock(20000);
  try {
    var data = readRecentOrderRows_(sheet);
    for (var i = data.values.length - 1; i >= 0; i--) {
      if (String(data.values[i][7]) === String(messageId)) sheet.deleteRow(data.first + i);
    }
  } finally {
    lock.releaseLock();
  }
}

// ======================= 第一次安裝:在編輯器選 setup 按「執行」 =======================

function setup() {
  var ss = SpreadsheetApp.getActiveSpreadsheet();
  if (!ss) throw new Error('請從試算表的「擴充功能 → Apps Script」開啟這份程式,再執行 setup');
  var props = PropertiesService.getScriptProperties();
  props.setProperty('SPREADSHEET_ID', ss.getId());
  ss.setSpreadsheetTimeZone(TIME_ZONE);

  var orders = ss.getSheetByName(SHEET_ORDERS) || ss.insertSheet(SHEET_ORDERS);
  if (orders.getLastRow() === 0) {
    orders.appendRow(ORDER_HEADERS);
    orders.setFrozenRows(1);
    orders.getRange('A1:H1').setFontWeight('bold');
  }

  var items = ss.getSheetByName(SHEET_ITEMS) || ss.insertSheet(SHEET_ITEMS);
  if (items.getLastRow() === 0) {
    items.appendRow(['品項(統計用的名稱)', '別名(群組裡的各種說法,用頓號或逗號隔開)']);
    items.getRange(2, 1, DEFAULT_ITEMS.length, 2).setValues(DEFAULT_ITEMS);
    items.setFrozenRows(1);
    items.getRange('A1:B1').setFontWeight('bold');
    items.setColumnWidth(1, 180);
    items.setColumnWidth(2, 420);
  }

  var summary = ss.getSheetByName(SHEET_SUMMARY) || ss.insertSheet(SHEET_SUMMARY);
  summary.getRange('A1').setValue('營業日');
  summary.getRange('B1').setFormula('=TEXT(NOW()-' + DAY_START_HOUR + '/24,"yyyy-mm-dd")');
  summary.getRange('A2').setValue('(早上 ' + DAY_START_HOUR + ' 點以前的單算前一天)');
  summary.getRange('A4').setFormula(
    '=IFERROR(QUERY(\'' + SHEET_ORDERS + '\'!A:H,"select D, sum(E) where B = \'"&B1&"\' group by D ' +
    'label D \'品項\', sum(E) \'份數\'",1),"今天還沒有訂單")');

  // 新試算表內建的空白分頁用不到,順手刪掉
  ['工作表1', 'Sheet1', '工作表 1'].forEach(function (name) {
    var s = ss.getSheetByName(name);
    if (s && s.getLastRow() === 0 && ss.getSheets().length > 1) ss.deleteSheet(s);
  });

  if (!props.getProperty('LINE_TOKEN')) {
    console.warn('還沒設定 LINE_TOKEN:到「專案設定 → 指令碼屬性」新增 LINE_TOKEN = 你的 Channel access token');
  }
  console.log('setup 完成');
}

// 讓 Node 測試可以載入(Apps Script 裡沒有 module,這段不會執行)
if (typeof module !== 'undefined' && module.exports) {
  module.exports = {
    parseQty: parseQty, normalizeText: normalizeText, buildAliases: buildAliases, itemNamesOf: itemNamesOf,
    isStatsCommand: isStatsCommand, parseOrders: parseOrders, businessDay: businessDay,
    buildReplyText: buildReplyText, buildStatsText: buildStatsText,
  };
}
