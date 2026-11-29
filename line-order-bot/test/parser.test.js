// 執行:node --test line-order-bot/test
const test = require('node:test');
const assert = require('node:assert/strict');
const bot = require('../Code.js');

const ITEM_ROWS = [
  ['牛肉湯調理包', '牛肉麵湯、牛肉湯'],
  ['排骨肉', '排骨飯'],
  ['打拋豬肉飯', '打拋豬、打拋'],
  ['雞腿便當', '雞腿飯, 雞腿'],
];
const ALIASES = bot.buildAliases(ITEM_ROWS);
const parse = (text) => bot.parseOrders(text, ALIASES);
const orders = (text) => parse(text).orders;

test('截圖裡的三則點餐', () => {
  assert.deepEqual(orders('707牛肉麵湯不用多'), [
    { room: '707', item: '牛肉湯調理包', qty: 1, note: '不用多' },
  ]);
  assert.deepEqual(orders('507\n打拋豬肉飯'), [
    { room: '507', item: '打拋豬肉飯', qty: 1, note: '' },
  ]);
  assert.deepEqual(orders('606排骨飯謝謝'), [
    { room: '606', item: '排骨肉', qty: 1, note: '' },
  ]);
});

test('數量的各種寫法', () => {
  const cases = {
    '707 排骨飯x2': 2,
    '707 排骨飯 X 3': 3,
    '707 排骨飯×2': 2,
    '707 排骨飯*2': 2,
    '707 排骨飯+2': 2,
    '707 排骨飯2份': 2,
    '707 排骨飯 兩份': 2,
    '707 排骨飯兩個': 2,
    '707 排骨飯2': 2,
    '707 排骨飯 3': 3,
    '707 兩份排骨飯': 2,
    '707 2份排骨飯': 2,
    '707 2 排骨飯': 2,
    '707 排骨飯十份': 10,
    '707 排骨飯十二份': 12,
    '７０７ 排骨飯ｘ２': 2, // 全形
    '707 排骨飯': 1,
  };
  for (const [text, qty] of Object.entries(cases)) {
    const o = orders(text);
    assert.equal(o.length, 1, text);
    assert.equal(o[0].item, '排骨肉', text);
    assert.equal(o[0].qty, qty, text);
    assert.equal(o[0].note, '', text);
  }
});

test('一則訊息點好幾樣、好幾間房', () => {
  assert.deepEqual(orders('707 排骨飯x2 打拋豬肉飯不要辣'), [
    { room: '707', item: '排骨肉', qty: 2, note: '' },
    { room: '707', item: '打拋豬肉飯', qty: 1, note: '不要辣' },
  ]);
  assert.deepEqual(orders('707 排骨飯\n606 牛肉湯x2\n507打拋'), [
    { room: '707', item: '排骨肉', qty: 1, note: '' },
    { room: '606', item: '牛肉湯調理包', qty: 2, note: '' },
    { room: '507', item: '打拋豬肉飯', qty: 1, note: '' },
  ]);
});

test('備註與客套話', () => {
  assert.equal(orders('707 排骨飯 少飯 謝謝')[0].note, '少飯');
  assert.equal(orders('707號 我要排骨飯,麻煩了~')[0].note, '');
  assert.equal(orders('707房 雞腿飯 飯少一點 謝謝你')[0].note, '飯少一點');
  assert.equal(orders('707 不要辣的雞腿飯')[0].note, '不要辣的');
  assert.equal(orders('707 雞腿飯 Thx')[0].note, '');
});

test('長的別名優先:牛肉麵湯不會被拆成別的', () => {
  const rows = [['牛肉麵', '牛肉麵'], ['牛肉湯調理包', '牛肉麵湯']];
  const o = bot.parseOrders('707牛肉麵湯', bot.buildAliases(rows)).orders;
  assert.deepEqual(o, [{ room: '707', item: '牛肉湯調理包', qty: 1, note: '' }]);
});

test('一般聊天、沒有房號 → 略過(回傳 null)', () => {
  for (const text of ['今天排骨飯好好吃', '好的', '我在707等你', '幾點去買?', '', '12:30 到', 'OK']) {
    assert.equal(parse(text), null, text);
  }
});

test('有房號但認不出品項 → 沒看懂', () => {
  const r = parse('808 咖哩飯');
  assert.deepEqual(r.orders, []);
  assert.deepEqual(r.unknown, [{ room: '808', text: '808 咖哩飯' }]);

  const reply = bot.buildReplyText(r, bot.itemNamesOf(ITEM_ROWS));
  assert.match(reply, /沒看懂:「808 咖哩飯」/);
  assert.match(reply, /排骨肉、打拋豬肉飯/);

  // 混在一起:認得的照記,認不得的回沒看懂
  const mixed = parse('707 排骨飯\n808 咖哩飯');
  assert.equal(mixed.orders.length, 1);
  assert.equal(mixed.unknown.length, 1);
});

test('價錢、數量不會被當成房號', () => {
  assert.deepEqual(orders('707 排骨飯 100元'), [
    { room: '707', item: '排骨肉', qty: 1, note: '100元' },
  ]);
  assert.equal(parse('100元的便當'), null);
});

test('確認回覆', () => {
  const r = parse('707牛肉麵湯不用多');
  assert.equal(bot.buildReplyText(r, []), '✅ 707 牛肉湯調理包 ×1(不用多)');
});

test('統計指令', () => {
  for (const t of ['統計', ' 統計 ', '總計', '今日統計']) assert.ok(bot.isStatsCommand(t), t);
  for (const t of ['統計好了嗎', '707 統計']) assert.ok(!bot.isStatsCommand(t), t);
});

test('統計文字', () => {
  const list = [
    { room: '707', item: '牛肉湯調理包', qty: 1, note: '不用多' },
    { room: '507', item: '打拋豬肉飯', qty: 1, note: '' },
    { room: '606', item: '排骨肉', qty: 1, note: '' },
    { room: '707', item: '排骨肉', qty: 2, note: '少飯' },
  ];
  assert.equal(bot.buildStatsText(list, '2026-11-30'), [
    '📋 11/30 點餐統計(共 5 份)',
    '・牛肉湯調理包 ×1:707(不用多)',
    '・打拋豬肉飯 ×1:507',
    '・排骨肉 ×3:606、707×2(少飯)',
  ].join('\n'));
  assert.equal(bot.buildStatsText([], '2026-11-30'), '📋 11/30 還沒有人點餐。');
});

test('營業日:早上 6 點前算前一天(台灣時間)', () => {
  const tw = (s) => Date.parse(s + '+08:00');
  assert.equal(bot.businessDay(tw('2026-11-29T23:59:00')), '2026-11-29');
  assert.equal(bot.businessDay(tw('2026-11-30T01:48:00')), '2026-11-29');
  assert.equal(bot.businessDay(tw('2026-11-30T05:59:00')), '2026-11-29');
  assert.equal(bot.businessDay(tw('2026-11-30T06:00:00')), '2026-11-30');
  assert.equal(bot.businessDay(tw('2026-11-30T18:00:00')), '2026-11-30');
});
