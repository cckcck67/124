// 用假的 Google 服務跑一遍 setup → 點餐 → 統計 → 收回,確認 webhook 流程沒有寫錯。
const test = require('node:test');
const assert = require('node:assert/strict');

function colToNum(c) { return c.split('').reduce((n, ch) => n * 26 + ch.charCodeAt(0) - 64, 0); }

class FakeRange {
  constructor(sheet, r, c, nr, nc) { Object.assign(this, { sheet, r, c, nr, nc }); }
  getValues() {
    const out = [];
    for (let i = 0; i < this.nr; i++) {
      const row = this.sheet.rows[this.r - 1 + i] || [];
      out.push(Array.from({ length: this.nc }, (_, j) => (row[this.c - 1 + j] ?? '')));
    }
    return out;
  }
  getDisplayValues() { return this.getValues().map((r) => r.map((v) => String(v))); }
  setValues(v) {
    v.forEach((row, i) => {
      const target = (this.sheet.rows[this.r - 1 + i] ||= []);
      row.forEach((val, j) => { target[this.c - 1 + j] = val; });
    });
    return this;
  }
  setValue(v) { return this.setValues([[v]]); }
  setFormula(f) { return this.setValues([[f]]); }
  setNumberFormats() { return this; }
  setFontWeight() { return this; }
}

class FakeSheet {
  constructor(name) { this.name = name; this.rows = []; }
  getLastRow() { return this.rows.length; }
  appendRow(row) { this.rows.push([...row]); }
  getRange(a, b, c, d) {
    if (typeof a === 'string') {
      const m = a.match(/^([A-Z]+)(\d+)(?::([A-Z]+)(\d+))?$/);
      const r1 = +m[2], c1 = colToNum(m[1]);
      const r2 = m[3] ? +m[4] : r1, c2 = m[3] ? colToNum(m[3]) : c1;
      return new FakeRange(this, r1, c1, r2 - r1 + 1, c2 - c1 + 1);
    }
    return new FakeRange(this, a, b, c ?? 1, d ?? 1);
  }
  deleteRow(r) { this.rows.splice(r - 1, 1); }
  setFrozenRows() {}
  setColumnWidth() {}
}

function installFakes() {
  const sheets = [new FakeSheet('工作表1')];
  const ss = {
    getId: () => 'SHEET_ID',
    setSpreadsheetTimeZone() {},
    getSheetByName: (n) => sheets.find((s) => s.name === n) || null,
    insertSheet: (n) => { const s = new FakeSheet(n); sheets.push(s); return s; },
    getSheets: () => sheets,
    deleteSheet: (s) => sheets.splice(sheets.indexOf(s), 1),
  };
  const props = { LINE_TOKEN: 'test-token' };
  const cache = {};
  const replies = [];
  Object.assign(global, {
    SpreadsheetApp: { getActiveSpreadsheet: () => ss, openById: () => ss, flush() {} },
    PropertiesService: { getScriptProperties: () => ({ getProperty: (k) => props[k] ?? null, setProperty: (k, v) => { props[k] = v; } }) },
    CacheService: { getScriptCache: () => ({ get: (k) => cache[k] ?? null, put: (k, v) => { cache[k] = v; } }) },
    LockService: { getScriptLock: () => ({ waitLock() {}, releaseLock() {} }) },
    UrlFetchApp: {
      fetch: (url, opt) => {
        assert.equal(url, 'https://api.line.me/v2/bot/message/reply');
        assert.equal(opt.headers.Authorization, 'Bearer test-token');
        replies.push(JSON.parse(opt.payload));
        return { getResponseCode: () => 200, getContentText: () => '{}' };
      },
    },
    ContentService: { createTextOutput: (t) => ({ text: t }) },
    Utilities: { formatDate: (d) => d.toISOString().slice(0, 10) },
  });
  return { ss, sheets, replies, props };
}

let seq = 0;
function post(events) {
  return global.doPost({ postData: { contents: JSON.stringify({ destination: 'U0', events }) } });
}
function textEvent(text, time, msgId = String(++seq)) {
  return {
    type: 'message', webhookEventId: 'ev' + msgId, timestamp: Date.parse(time + '+08:00'),
    replyToken: 'rt' + msgId, source: { type: 'group', groupId: 'G1', userId: 'U1' },
    message: { type: 'text', id: msgId, text },
  };
}

test('setup → 點餐 → 統計 → 收回', () => {
  const fake = installFakes();
  // Code.js 的函式在 Apps Script 是全域的;在 Node 裡用 vm 載入到全域
  const fs = require('node:fs');
  const vm = require('node:vm');
  vm.runInThisContext(fs.readFileSync(require.resolve('../Code.js'), 'utf8'));

  global.setup();
  assert.deepEqual(fake.sheets.map((s) => s.name), ['訂單', '品項', '今日統計']);
  assert.equal(fake.props.SPREADSHEET_ID, 'SHEET_ID');
  assert.match(fake.ss.getSheetByName('今日統計').rows[3][0], /QUERY\('訂單'!A:H/);

  // 加入群組會打招呼
  post([{ type: 'join', webhookEventId: 'j1', replyToken: 'rtj', timestamp: Date.now(), source: { type: 'group', groupId: 'G1' } }]);
  assert.match(fake.replies.at(-1).messages[0].text, /點餐小幫手/);

  // 截圖裡的對話(跨過午夜)
  post([textEvent('707牛肉麵湯不用多', '2026-11-29T23:59:00', 'm707')]);
  post([textEvent('507\n打拋豬肉飯', '2026-11-30T00:30:00')]);
  post([textEvent('606排骨飯謝謝', '2026-11-30T01:48:00')]);
  post([textEvent('好的收到', '2026-11-30T01:50:00')]); // 聊天:不記、不回
  post([{ type: 'message', webhookEventId: 'st', timestamp: Date.now(), replyToken: 'rts', message: { type: 'sticker', id: 's1' } }]);

  const orders = fake.ss.getSheetByName('訂單').rows;
  assert.equal(orders.length, 4); // 標題 + 3 筆
  assert.deepEqual(orders.slice(1).map((r) => r.slice(1, 6)), [
    ['2026-11-29', '707', '牛肉湯調理包', 1, '不用多'],
    ['2026-11-29', '507', '打拋豬肉飯', 1, ''],
    ['2026-11-29', '606', '排骨肉', 1, ''],
  ]);
  assert.equal(orders[1][7], 'm707');
  assert.deepEqual(fake.replies.slice(-3).map((r) => r.messages[0].text), [
    '✅ 707 牛肉湯調理包 ×1(不用多)',
    '✅ 507 打拋豬肉飯 ×1',
    '✅ 606 排骨肉 ×1',
  ]);

  // LINE 重送同一個事件不會重複記
  post([textEvent('606排骨飯謝謝', '2026-11-30T01:48:00', String(seq))]);
  assert.equal(fake.ss.getSheetByName('訂單').rows.length, 4);

  // 統計(02:50,還算 11/29 那一天)
  post([textEvent('統計', '2026-11-30T02:50:00')]);
  assert.equal(fake.replies.at(-1).messages[0].text, [
    '📋 11/29 點餐統計(共 3 份)',
    '・牛肉湯調理包 ×1:707(不用多)',
    '・打拋豬肉飯 ×1:507',
    '・排骨肉 ×1:606',
  ].join('\n'));

  // 沒看懂
  post([textEvent('808 咖哩飯', '2026-11-30T02:55:00')]);
  assert.match(fake.replies.at(-1).messages[0].text, /沒看懂:「808 咖哩飯」/);
  assert.equal(fake.ss.getSheetByName('訂單').rows.length, 4);

  // 707 收回訊息 → 那筆被刪掉
  post([{ type: 'unsend', webhookEventId: 'u1', timestamp: Date.now(), unsend: { messageId: 'm707' } }]);
  const left = fake.ss.getSheetByName('訂單').rows;
  assert.equal(left.length, 3);
  assert.ok(left.every((r) => r[2] !== '707'));

  // 在「品項」分頁補上新說法,馬上生效
  fake.ss.getSheetByName('品項').appendRow(['咖哩雞飯', '咖哩飯、咖哩']);
  post([textEvent('808 咖哩飯x2', '2026-11-30T03:00:00')]);
  assert.equal(fake.replies.at(-1).messages[0].text, '✅ 808 咖哩雞飯 ×2');
});
