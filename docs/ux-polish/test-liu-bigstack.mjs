import { Browser } from '/Users/xiaohei/.codex/skills/design-taste-frontend/scripts/lib/cdp.mjs';
import { pathToFileURL } from 'node:url';
import { mkdirSync } from 'node:fs';

const file = process.env.ORCA_CHAT_SCRATCH_DIR + '/liu-bigstack-swipe-v1.html';
const url = pathToFileURL(file).href;
const shotDir = '/tmp/liu-bigstack-inspect';
mkdirSync(shotDir, { recursive: true });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const browser = await Browser.launch();
const page = await browser.newPage({ width: 1440, height: 1240, dsf: 1 });
const checks = [];
const check = (name, ok, detail = '') => {
  checks.push({ name, ok: !!ok, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ` — ${detail}` : ''}`);
};
const evalPage = (expr) => page.eval(expr);
const snap = () => evalPage('window.__liuDemo.snapshot()');
const clickSel = async (sel) => { const ok = await evalPage(`(() => { const el = document.querySelector(${JSON.stringify(sel)}); if(!el) return false; el.click(); return true; })()`); await sleep(70); return ok; };

await page.goto(url, { settleMs: 400 }); await sleep(250);
const phone = await evalPage(`(() => { const r = document.querySelector('#phone').getBoundingClientRect(); return { x: r.left, y: r.top }; })()`);
const cx = phone.x + 197, cy = phone.y + 430;
const mouse = (type, x, y, extra = {}) => page.send('Input.dispatchMouseEvent', { type, x, y, button: type === 'mouseMoved' ? 'none' : 'left', buttons: type === 'mouseReleased' ? 0 : 1, clickCount: 1, ...extra });
const down = (x, y) => mouse('mousePressed', x, y);
const move = (x, y) => mouse('mouseMoved', x, y, { buttons: 1 });
const up = (x, y) => mouse('mouseReleased', x, y);
const drag = async (fromX, fromY, dx, dy, { steps = 6, stepMs = 10, restMs = 0 } = {}) => {
  await down(fromX, fromY);
  for (let i = 1; i <= steps; i++) { await move(fromX + dx * i / steps, fromY + dy * i / steps); await sleep(stepMs); }
  if (restMs) await sleep(restMs);
};
const swipe = async (dx, dy, opts = {}) => { await drag(cx, cy, dx, dy, opts); await up(cx + dx, cy + dy); };
const swipeAt = async (fx, fy, dx, dy, opts = {}) => { await drag(fx, fy, dx, dy, opts); await up(fx + dx, fy + dy); };
const tapStage = async (gap = 25) => { await down(cx, cy); await sleep(gap); await up(cx, cy); };

// 1) boot: 仅 C 大扇形单摞（owner 定版）
let s = await snap();
const aInfo = await evalPage(`(() => {
  const cards = [...document.querySelectorAll('.stack-card')];
  const ratios = cards.map(c => { const g = window.__liuDemo.cardGeo(c.dataset.photoId); const i = c.querySelector('img'); return g && i.naturalWidth ? g.w / g.h / (i.naturalWidth / i.naturalHeight) : null; });
  const rots = cards.map(c => window.__liuDemo.cardGeo(c.dataset.photoId)?.rot);
  const stage = document.querySelector('#stackStage').getBoundingClientRect();
  const inside = cards.every(c => { const r = c.getBoundingClientRect(); return r.top >= stage.top - 2 && r.bottom <= stage.bottom + 2 && r.left >= stage.left - 2 && r.right <= stage.right + 2; });
  const top = document.querySelector('.stack-card[data-idx="0"]');
  let bMinX = 1e9, bMaxX = -1e9, bMinY = 1e9, bMaxY = -1e9;
  cards.forEach(c => { const r = c.getBoundingClientRect(); bMinX = Math.min(bMinX, r.left); bMaxX = Math.max(bMaxX, r.right); bMinY = Math.min(bMinY, r.top); bMaxY = Math.max(bMaxY, r.bottom); });
  const bboxDelta = { x: +(((bMinX + bMaxX) / 2) - (stage.left + stage.width / 2)).toFixed(1), y: +(((bMinY + bMaxY) / 2) - (stage.top + stage.height / 2)).toFixed(1) };
  const centers = new Set(cards.map(c => { const g = window.__liuDemo.cardGeo(c.dataset.photoId); return g.cx.toFixed(2) + ',' + g.cy.toFixed(2); }));
  const headEl = document.querySelector('#stackHead'); const phoneR = document.querySelector('#phone').getBoundingClientRect();
  return { n: cards.length, count: document.querySelector('#stackCount').textContent, countHidden: document.querySelector('#stackCount').hidden, title: document.querySelector('#stackTitle').textContent, headDisplay: getComputedStyle(headEl).display, stageTop: Math.round(stage.top - phoneR.top), rotRange: [Math.min(...rots), Math.max(...rots)], ratiosOk: ratios.every(v => v && Math.abs(v - 1) < 0.03), inside, bboxDelta, centersEqual: centers.size === 1, layoutBtns: document.querySelectorAll('.seg-btn[data-layout]').length, topId: top.dataset.photoId, topZ: Number(top.style.zIndex), topRot: window.__liuDemo.cardGeo(top.dataset.photoId).rot };
})()`);
check('boot: 仅居中大堆叠（无 A/B、非扇形）：10 张中心点重合（一摞叠放）、自然比例、错角 −14°..+16°，顶牌 G0_0（−2°，z 最高 10）；整体外接框中心 = 栈区中心；首页隐藏栈头（无「漫游·第N组 / 共N张」），舞台从顶栏下 y=92 开始', s.layout === 'C' && s.profile === 'lr' && s.page === 'stack' && s.stackCards === 10 && s.groupTotal === 30 && aInfo.count === '共 30 张' && aInfo.ratiosOk && aInfo.inside && aInfo.centersEqual === true && aInfo.layoutBtns === 0 && aInfo.topId === 'G0_0' && aInfo.topZ === 10 && aInfo.topRot === -2 && aInfo.rotRange[0] === -14 && aInfo.rotRange[1] === 16 && Math.abs(aInfo.bboxDelta.x) < 1.5 && Math.abs(aInfo.bboxDelta.y) < 1.5 && aInfo.headDisplay === 'none' && aInfo.countHidden === true && aInfo.title === '' && aInfo.stageTop === 92, JSON.stringify({ s: { layout: s.layout, cards: s.stackCards, groupTotal: s.groupTotal }, aInfo }));

// 2) C 大扇形按扇区命中（取卡片实际露出可点部位）
const cInfo = await evalPage(`(() => {
  const cards = [...document.querySelectorAll('.stack-card')];
  const pt = window.__liuDemo.cardPoint('G0_1');
  const stage = document.querySelector('#stackStage');
  stage.dispatchEvent(new MouseEvent('click', { clientX: pt.x, clientY: pt.y, bubbles: true }));
  return { n: cards.length, pt };
})()`);
await sleep(420);
s = await snap();
const cView = { page: s.page, cur: s.viewerCurrent, prog: s.progress };
await clickSel('#backBtn'); await sleep(400);
s = await snap();
const cBack = { page: s.page, layout: s.layout, cards: s.stackCards, cur: s.stackCurrent };
check('居中大堆叠：点按露出的第 2 张卡 G0_1（相同中心点的一摞）→ hero 进全屏 2/30；返回堆叠顶牌=当前张 G0_1', cInfo.n === 10 && cInfo.pt.slot === 1 && cInfo.pt.ok >= 7 && cView.page === 'viewer' && cView.cur === 'G0_1' && cView.prog === '2 / 30' && cBack.page === 'stack' && cBack.layout === 'C' && cBack.cards === 10 && cBack.cur === 'G0_1', JSON.stringify({ cInfo, cView, cBack }));
await clickSel('.seg-btn[data-preview="normal"]'); await sleep(220);

// 4) hero enter: click 6th card (idx 5) → hero visible mid, then viewer starts at G0_5 6/30
await evalPage(`document.querySelector('.stack-card[data-idx="5"]').click()`);
const heroNow = await snap();
await sleep(70);
const heroMid = await snap();
await page.screenshot({ path: shotDir + '/04-hero-mid.png' });
await sleep(300);
s = await snap();
const viewerChrome = await evalPage(`({ pre: document.querySelector('#viewerScreen').classList.contains('pre-chrome'), topbarHidden: document.querySelector('#topbar').hidden, viewerTopHidden: document.querySelector('#viewerTop').hidden, title: document.querySelector('#viewerTitle').textContent, prog: document.querySelector('#viewerProgress').textContent })`);
await sleep(180);
await page.screenshot({ path: shotDir + '/05-viewer.png' });
check('hero enter: clone animates 280ms EaseOut, stack fades; ends in viewer at clicked photo (G0_5, 6/30)；顶部显示 viewerTop（返回 + 组名 + 进度），顶栏隐藏', heroNow.heroVisible === true && heroMid.heroVisible === true && heroMid.heroTransform !== '' && s.page === 'viewer' && s.viewerVisible === true && s.heroVisible === false && s.viewerCurrent === 'G0_5' && s.progress === '6 / 30' && viewerChrome.topbarHidden === true && viewerChrome.viewerTopHidden === false && !viewerChrome.pre && viewerChrome.title === '漫游 · 第 1 组' && viewerChrome.prog === '6 / 30', JSON.stringify({ heroNow: heroNow.heroTransform, heroMid: heroMid.heroTransform, page: s.page, cur: s.viewerCurrent, prog: s.progress, viewerChrome }));

// 5) default mapping: horizontal switch dual-card follow; commit; continue past 10-photo stack limit
await drag(cx, cy, -40, 0, { steps: 5, stepMs: 10, restMs: 140 });
const swMid = await snap();
await up(cx - 40, cy);
await sleep(320);
const swCancel = await snap();
check('default map horizontal switch: dual-card follow (adj visible at W+dx), sub-threshold 40dp (<15%W≈59) cancels and returns', swMid.adjHidden === false && /translate3d\(-40px, 0px/.test(swMid.cardTransform) && swMid.adjTransform.includes(String(Math.round(394 - 40))) && swMid.zoom === 1 && swCancel.viewerCurrent === 'G0_5' && /translate3d\(0px, 0px/.test(swCancel.cardTransform) && swCancel.adjHidden === true, JSON.stringify({ mid: { card: swMid.cardTransform, adj: swMid.adjTransform, adjHidden: swMid.adjHidden }, after: swCancel.viewerCurrent }));
// commit at -75px
await drag(cx, cy, -75, 0, { steps: 6, stepMs: 10 });
const swMid2 = await snap();
await up(cx - 75, cy); await sleep(330);
s = await snap();
check('default map horizontal switch commit: drag left -75dp → next photo G0_6, progress 7/30', /translate3d\(-75px/.test(swMid2.cardTransform) && swMid2.adjHidden === false && s.viewerCurrent === 'G0_6' && s.progress === '7 / 30', JSON.stringify({ mid: swMid2.cardTransform, cur: s.viewerCurrent, prog: s.progress }));
// swipe 5 more left to reach G0_11 (past stack's 10 rendered thumbnails)
for (let i = 0; i < 5; i++) { await swipe(-75, 0, { steps: 4, stepMs: 8 }); await sleep(300); }
s = await snap();
check('streaming continues through all 30 photos beyond the 10 thumbnails (G0_11 → 12/30)', s.viewerCurrent === 'G0_11' && s.progress === '12 / 30', JSON.stringify({ cur: s.viewerCurrent, prog: s.progress }));
await clickSel('#backBtn'); await sleep(380);
s = await snap();
check('back from G0_11: 顶牌回到当前张（stackIndex 11 → 窗口 G0_11..G0_20 共 10 张，反向 Hero 240ms 回到该张）', s.page === 'stack' && s.stackIndex === 11 && s.stackCurrent === 'G0_11' && s.stackCards === 10 && s.stackWindow[0] === 'G0_11' && s.stackWindow[9] === 'G0_20' && s.log.some(l => l.text.includes('Hero 反向')), JSON.stringify({ page: s.page, cards: s.stackCards, idx: s.stackIndex, cur: s.stackCurrent, win: s.stackWindow.slice(0, 2) }));
await clickSel('.seg-btn[data-preview="normal"]'); await sleep(220);

// 6) default map delete axis = vertical (both directions), badge, fly, toast/undo; back to stack updates count
await evalPage(`document.querySelector('.stack-card[data-photo-id="G0_0"]').click()`);
await sleep(430);
// below threshold slow drag down +100 (22%H≈186) then rest to zero velocity
await drag(cx, cy, 0, 100, { steps: 6, stepMs: 14, restMs: 140 });
const dMid = await snap();
await up(cx, cy + 100); await sleep(320);
s = await snap();
check('default map vertical delete below threshold: red X badge visible with progress, no tilt, snapback, no pending', dMid.badgeShow === true && Number(dMid.badgeOpacity) > 0.7 && Number(dMid.badgeOpacity) < 0.9 && /translate3d\(0px, 100px/.test(dMid.cardTransform) && /rotate\(0deg\)/.test(dMid.cardTransform) && s.pending.length === 0 && s.viewerCurrent === 'G0_0' && s.badgeShow === false, JSON.stringify({ mid: { badge: dMid.badgeShow, op: dMid.badgeOpacity, tf: dMid.cardTransform }, after: { pending: s.pending, cur: s.viewerCurrent } }));
// commit swipe up -200 (delete both directions)
await drag(cx, cy, 0, -200, { steps: 6, stepMs: 12 });
const dMid2 = await snap();
await up(cx, cy - 200); await sleep(560);
s = await snap();
check('default map vertical delete commit (swipe up): 220ms fly, pending G0_0, toast undo, next photo G0_1 1/29', dMid2.badgeShow === true && Number(dMid2.badgeOpacity) === 1 && s.pending.join(',') === 'G0_0' && s.toastVisible && s.toastText === '已移到待删除' && s.toastCount === '1' && s.viewerCurrent === 'G0_1' && s.progress === '1 / 29' && s.undo && s.undo.photoId === 'G0_0', JSON.stringify({ mid: { badge: dMid2.badgeShow, op: dMid2.badgeOpacity }, after: { pending: s.pending, cur: s.viewerCurrent, prog: s.progress, toast: s.toastText + s.toastCount } }));
await clickSel('#toastUndo'); await sleep(330);
s = await snap();
check('undo restores G0_0 to original position, pending empty, toast hidden, progress 1/30', s.pending.length === 0 && s.viewerCurrent === 'G0_0' && s.progress === '1 / 30' && s.toastVisible === false, JSON.stringify({ pending: s.pending, cur: s.viewerCurrent, prog: s.progress }));
// mark G0_0 again + swipe down delete G0_0? test swipe down delete (both dirs) on G0_0: delete it and then back to stack
await swipe(0, 205, { steps: 6, stepMs: 10 }); await sleep(560);
s = await snap();
const downDel = { pending: s.pending.slice(), cur: s.viewerCurrent, toastCount: s.toastCount };
// do not undo; back to stack: pending G0_0 excluded, count 共 29 张, cards 10 (now G0_1..G0_10)
await clickSel('#backBtn'); await sleep(400);
s = await snap();
const backInfo = await evalPage(`({ hasG0: !!document.querySelector('.stack-card[data-photo-id="G0_0"]'), count: document.querySelector('#stackCount').textContent, cards: document.querySelectorAll('.stack-card').length })`);
check('vertical delete down also works (G0_0 pending); back to stack re-renders excluding pending: 共 29 张, G0_0 gone, first card G0_1', downDel.pending.join(',') === 'G0_0' && downDel.toastCount === '1' && s.page === 'stack' && !backInfo.hasG0 && backInfo.count === '共 29 张' && backInfo.cards === 10 && s.remaining[0] === 'G0_1', JSON.stringify({ downDel, backInfo }));

// 7) edge guard: drag starts within 24dp left edge → ignored (no switch/delete)
await evalPage(`document.querySelector('.stack-card[data-photo-id="G0_1"]').click()`);
await sleep(420);
const beforeGuard = await snap();
await drag(phone.x + 10, cy, 100, 0, { steps: 5, stepMs: 10 });
await up(phone.x + 110, cy); await sleep(250);
s = await snap();
check('edge 24dp guard: horizontal gesture starting at x=10px is ignored', s.viewerCurrent === beforeGuard.viewerCurrent && s.pending.length === beforeGuard.pending.length && s.badgeShow === false && s.adjHidden === true, JSON.stringify({ cur: s.viewerCurrent, pending: s.pending.length }));

// 8) switch to classic mapping (上下切换·左右删除) in viewer; copy updates
await clickSel('.seg-btn[data-profile="ud"]'); await sleep(150);
s = await snap();
const copyUd = s.copyText;
check('profile → 上下切换·左右删除: panel copy updates (引导/手势说明/TalkBack/阈值)', s.profile === 'ud' && copyUd.includes('上下切换，左右待删除') && copyUd.includes('上滑下一张') && copyUd.includes('左右滑：标记待删除') && s.threshold.includes('切换 上下 15%Y ≈ 127px') && s.threshold.includes('删除 左右 22%X ≈ 87px'), JSON.stringify({ profile: s.profile, threshold: s.threshold, copy: copyUd.slice(0, 140) }));
// vertical switch up 140 (>=127) dual-card follow + commit
await drag(cx, cy, 0, -140, { steps: 6, stepMs: 10 });
const vMid = await snap();
await up(cx, cy - 140); await sleep(330);
s = await snap();
check('classic map vertical switch: dual-card follow, drag up -140 → next photo', vMid.adjHidden === false && /translate3d\(0px, -140px/.test(vMid.cardTransform) && vMid.adjTransform.includes(String(Math.round(844 - 140))) && s.viewerCurrent !== beforeGuard.viewerCurrent && s.adjHidden === true, JSON.stringify({ mid: { tf: vMid.cardTransform, adj: vMid.adjTransform }, cur: s.viewerCurrent }));
const curBeforeDel = s.viewerCurrent;
// horizontal delete right +110 (>= 87) with tilt + badge + toast + undo
await drag(cx, cy, 110, 0, { steps: 6, stepMs: 10 });
const hDelMid = await snap();
await up(cx + 110, cy); await sleep(560);
s = await snap();
check('classic map horizontal delete: red X badge, horizontal tilt, flies, pending +1, toast undo', hDelMid.badgeShow === true && Number(hDelMid.badgeOpacity) === 1 && /rotate\([\d.]+deg\)/.test(hDelMid.cardTransform) && s.pending.includes(curBeforeDel) && s.toastVisible && s.viewerCurrent !== curBeforeDel, JSON.stringify({ mid: { badge: hDelMid.badgeShow, op: hDelMid.badgeOpacity, tf: hDelMid.cardTransform }, pending: s.pending, cur: s.viewerCurrent }));
await clickSel('#toastUndo'); await sleep(330);
s = await snap();
check('undo in classic map restores deleted photo', s.viewerCurrent === curBeforeDel && !s.pending.includes(curBeforeDel), JSON.stringify({ cur: s.viewerCurrent, pending: s.pending }));
// horizontal delete below threshold slow -60 cancel
await drag(cx, cy, -60, 0, { steps: 5, stepMs: 12, restMs: 140 });
const hSub = await snap();
await up(cx - 60, cy); await sleep(320);
s = await snap();
check('classic map horizontal delete below threshold (60 < 87): badge visible, snapback, no pending change', hSub.badgeShow === true && Number(hSub.badgeOpacity) < 1 && s.pending.length === 1 && s.viewerCurrent === curBeforeDel && /translate3d\(0px, 0px, 0px\).*rotate\(0deg\)/.test(s.cardTransform), JSON.stringify({ mid: { badge: hSub.badgeShow, op: hSub.badgeOpacity }, after: { pending: s.pending.length, tf: s.cardTransform } }));
// back to stack, switch profile back to lr for next tests
await clickSel('#backBtn'); await sleep(380);

// 9) 拾忆 flow: list → stack → viewer → back → list
await clickSel('#tabShiji'); await sleep(240);
s = await snap();
const memListInfo = { page: s.page, mainMode: s.mainMode, cards: s.memCards, topbarHidden: s.topbarHidden };
await page.screenshot({ path: shotDir + '/06-memory.png' });
await evalPage(`document.querySelector('.mem-card[data-mem-id="M0"]').click()`); await sleep(260);
s = await snap();
const memStack = { page: s.page, title: s.stackTitle, count: s.stackCount, cards: s.stackCards, topbarHidden: s.topbarHidden };
await evalPage(`document.querySelector('.stack-card[data-idx="1"]').click()`); await sleep(430);
s = await snap();
const memView = { page: s.page, title: s.viewerTitle, cur: s.viewerCurrent, prog: s.progress };
await clickSel('#backBtn'); await sleep(380);
s = await snap();
const memBack = { page: s.page, title: s.stackTitle, cards: s.stackCards };
await page.screenshot({ path: shotDir + '/07-memory-stack.png' });
await clickSel('#stackBack'); await sleep(220);
s = await snap();
const memBack2 = { page: s.page, cards: s.memCards };
check('拾忆: group list (3) → select group shows big stack (4 cards, topbar hidden, title) → click photo hero → viewer from that photo → back to stack → back to list', memListInfo.page === 'memoryList' && memListInfo.cards === 3 && !memListInfo.topbarHidden && memStack.page === 'stack' && memStack.title === '2025年5月 · 杭州' && memStack.count === '共 4 张' && memStack.cards === 4 && memStack.topbarHidden && memView.page === 'viewer' && memView.title === '2025年5月 · 杭州' && memView.cur === 'M0_1' && memView.prog === '2 / 4' && memBack.page === 'stack' && memBack.cards === 4 && memBack2.page === 'memoryList' && memBack2.cards === 3, JSON.stringify({ memListInfo, memStack, memView, memBack, memBack2 }));
await clickSel('#tabRoving'); await sleep(240);

// 10) boundary state previews: single / indexing / empty
await clickSel('.seg-btn[data-preview="single"]'); await sleep(260);
s = await snap();
const singleInfo = { title: s.stackTitle, count: s.stackCount, countHidden: s.stackCountHidden, cards: s.stackCards };
const singleCenter = await evalPage(`(() => { const sr = document.querySelector('#stackStage').getBoundingClientRect(); const r = document.querySelector('.stack-card').getBoundingClientRect(); return { dx: +(((r.left + r.right) / 2) - (sr.left + sr.width / 2)).toFixed(1), dy: +(((r.top + r.bottom) / 2) - (sr.top + sr.height / 2)).toFixed(1) }; })()`);
await evalPage(`document.querySelector('.stack-card').click()`); await sleep(430);
s = await snap();
const singleView = { page: s.page, cur: s.viewerCurrent, prog: s.progress };
await clickSel('#backBtn'); await sleep(380);
await clickSel('.seg-btn[data-preview="indexing"]'); await sleep(200);
s = await snap();
const idxText = s.stackStateText;
await page.screenshot({ path: shotDir + '/08-indexing.png' });
await clickSel('.seg-btn[data-preview="empty"]'); await sleep(200);
s = await snap();
const emptyText = s.stackStateText;
await clickSel('.seg-btn[data-preview="normal"]'); await sleep(220);
s = await snap();
const normalAgain = { cards: s.stackCards, count: s.stackCount, page: s.page };
check('boundary previews: 1 张组（单卡居中于栈区中心，首页不显示组名/张数，共 1 张文本隐藏 + 点开 1/1）、整理中（居中「整理中」）、空态（相册里还没有照片）→ 正常组恢复', singleInfo.title === '' && singleInfo.count === '共 1 张' && singleInfo.countHidden === true && singleInfo.cards === 1 && Math.abs(singleCenter.dx) < 1.5 && Math.abs(singleCenter.dy) < 1.5 && singleView.page === 'viewer' && singleView.cur === 'S0_0' && singleView.prog === '1 / 1' && idxText === '整理中' && emptyText.includes('相册里还没有照片') && normalAgain.page === 'stack' && normalAgain.cards === 10, JSON.stringify({ singleInfo, singleView, idxText, emptyText, normalAgain }));

// 11) result page via panel jump + next group → new group big stack
await clickSel('#btnResult'); await sleep(320);
s = await snap();
const res1 = { visible: s.resultVisible, y: s.resultY, page: s.page };
await page.screenshot({ path: shotDir + '/09-result.png' });
await clickSel('#nextGroupBtn'); await sleep(360);
s = await snap();
const nextG = { page: s.page, title: s.groupTitle, total: s.groupTotal, count: s.stackCount, cards: s.stackCards, resultVisible: s.resultVisible, rovingIndex: s.rovingIndex };
check('result page (single Y + 张照片已清理) → 下一组 → new group big stack (第 2 组, 共 12 张, 10 cards)', res1.visible && res1.y === '1' && res1.page === 'result' && nextG.page === 'stack' && nextG.title === '漫游 · 第 2 组' && nextG.total === 12 && nextG.count === '共 12 张' && nextG.cards === 10 && nextG.resultVisible === false && nextG.rovingIndex === 1, JSON.stringify({ res1, nextG }));

// 12) reduced motion: hero becomes 120ms fade; switch/delete instant/fade; reload fresh
await page.goto(url, { settleMs: 300 }); await sleep(200);
await clickSel('#toggleReduced'); await sleep(80);
await evalPage(`document.querySelector('.stack-card[data-idx="0"]').click()`);
const rmImmediate = await snap();
await sleep(180);
s = await snap();
check('reduced motion: no hero clone (immediate navigate + 120ms screen fade), viewer opens clicked photo', rmImmediate.reduced === true && rmImmediate.heroVisible === false && rmImmediate.page === 'viewer' && s.viewerCurrent === 'G0_0' && s.progress === '1 / 30', JSON.stringify({ immediate: { hero: rmImmediate.heroVisible, page: rmImmediate.page }, after: { cur: s.viewerCurrent, prog: s.progress } }));
// reduced horizontal switch: fade only (no translateX slide during/after)
await swipe(-75, 0, { steps: 4, stepMs: 8 }); await sleep(150);
s = await snap();
check('reduced motion: horizontal switch swaps photo with fade (no adjacent slide)', s.viewerCurrent === 'G0_1' && s.progress === '2 / 30' && s.adjHidden === true && /translate3d\(0px, 0px, 0px\) scale\(1\)/.test(s.cardTransform), JSON.stringify({ cur: s.viewerCurrent, prog: s.progress, tf: s.cardTransform }));
// reduced delete vertical: fade 100ms then pending
await swipe(0, -200, { steps: 4, stepMs: 8 }); await sleep(220);
s = await snap();
check('reduced motion: vertical delete commits after 100ms fade', s.pending.join(',') === 'G0_1' && s.viewerCurrent === 'G0_2' && s.progress === '2 / 29', JSON.stringify({ pending: s.pending, cur: s.viewerCurrent, prog: s.progress }));
// reduced back: fade back to stack, no hero
await clickSel('#backBtn'); await sleep(180);
s = await snap();
check('reduced motion: back fades to stack without reverse hero; pending excluded (共 29 张)', s.page === 'stack' && s.heroVisible === false && s.stackCount === '共 29 张' && s.stackCards === 10, JSON.stringify({ page: s.page, count: s.stackCount, hero: s.heroVisible }));


// 13) v1.1 堆叠态直接切换 / 删除（owner 2026-12-22 补充）
await page.goto(url, { settleMs: 300 }); await sleep(240);
const cardPointAt = (id) => evalPage(`window.__liuDemo.cardPoint(${JSON.stringify(id)})`);
const topGeo = () => evalPage(`(() => { const el = document.querySelector('.stack-card[data-idx="0"]'); const r = el.getBoundingClientRect(); return { cx: r.left + r.width/2, cy: r.top + r.height/2, id: el.dataset.photoId }; })()`);
const cardGeoAt = (id) => evalPage(`(() => { const el = document.querySelector('.stack-card[data-photo-id="${id}"]'); if(!el) return null; const r = el.getBoundingClientRect(); return { cx: r.left + r.width/2, cy: r.top + r.height/2 }; })()`);
const topTransform = () => evalPage(`document.querySelector('.stack-card[data-idx="0"]').style.transform`);

// 13a sub-threshold cancel
let tg = await topGeo();
await drag(tg.cx, tg.cy, -40, 0, { steps: 5, stepMs: 10, restMs: 140 });
const smid = await snap();
const tfMid = await topTransform();
await up(tg.cx - 40, tg.cy); await sleep(330);
s = await snap();
check('13a 堆叠态水平切换（默认映射）：顶牌 1:1 跟手，40px 未过阈值（15%W≈59）→ 260ms 回位，顶牌/数据不变', smid.page === 'stack' && smid.stackCurrent === 'G0_0' && smid.gestureReadout.includes('堆叠·切换轴(横向)') && /translate3d\(-40px, 0px, 0px\)/.test(tfMid) && s.page === 'stack' && s.stackCurrent === 'G0_0' && s.stackIndex === 0 && s.pending.length === 0 && s.log.some(l => l.text.includes('堆叠·切换轴未过阈值')), JSON.stringify({ mid: smid.gestureReadout, tfMid, cur: s.stackCurrent }));

// 13b commit next: outgoing fly clone + FLIP + window shift
tg = await topGeo();
await drag(tg.cx, tg.cy, -80, 0, { steps: 6, stepMs: 10 });
await up(tg.cx - 80, tg.cy); await sleep(45);
const sfly = await snap();
const sAnim = await evalPage(`[...document.querySelectorAll('.stack-card')].some(el => el.getAnimations().length > 0)`);
await sleep(330);
s = await snap();
const topAfter = await topGeo();
check('13b 堆叠态切换下一张：顶牌飞出（fly clone）+ 其余牌 FLIP 环移（WAAPI 240ms EaseOut）+ 新照片补末位；顶牌=G0_1，窗口 [G0_1..G0_10]，仍 10 张', sfly.stackCurrent === 'G0_1' && sfly.flying >= 1 && sfly.busy === true && sAnim === true && s.page === 'stack' && s.stackCurrent === 'G0_1' && s.stackIndex === 1 && s.stackWindow.length === 10 && s.stackWindow[0] === 'G0_1' && s.stackWindow[9] === 'G0_10' && s.stackCards === 10 && s.busy === false && s.pending.length === 0 && topAfter.id === 'G0_1', JSON.stringify({ sfly: { cur: sfly.stackCurrent, flying: sfly.flying, busy: sfly.busy, anim: sAnim }, after: { cur: s.stackCurrent, idx: s.stackIndex, win: [s.stackWindow[0], s.stackWindow[9]], top: topAfter.id } }));

// 13c continue past 10 rendered thumbnails, then prev
for (let i = 0; i < 10; i++) { tg = await topGeo(); await swipeAt(tg.cx, tg.cy, -75, 0, { steps: 3, stepMs: 8 }); await sleep(300); }
s = await snap();
const winAt11 = { cur: s.stackCurrent, idx: s.stackIndex, win0: s.stackWindow[0], win9: s.stackWindow[9], cards: s.stackCards, count: s.stackCount };
check('13c 堆叠态连续左滑 10 次：走过 10 张缩略图窗口，顶牌=G0_11，窗口 G0_11..G0_20（仍只渲染 10 张，共 30 张）', s.stackCurrent === 'G0_11' && s.stackIndex === 11 && s.stackWindow[0] === 'G0_11' && s.stackWindow[9] === 'G0_20' && s.stackCards === 10 && s.stackCount === '共 30 张', JSON.stringify(winAt11));
tg = await topGeo();
await drag(tg.cx, tg.cy, 75, 0, { steps: 4, stepMs: 10 });
await up(tg.cx + 75, tg.cy); await sleep(45);
const flyRight = await evalPage(`(() => { const f = document.querySelector('.stack-fly-card'); if (!f) return null; const t = getComputedStyle(f).transform; if (!t || t === 'none') return { x: 0 }; const m = new DOMMatrix(t); return { x: Math.round(m.m41) }; })()`);
await page.screenshot({ path: shotDir + '/13c2-right-next.png' });
await sleep(320);
s = await snap();
const nextRight = { cur: s.stackCurrent, idx: s.stackIndex, win0: s.stackWindow[0], win9: s.stackWindow[9], cards: s.stackCards, flyRight, log: s.log.slice(-1)[0].text };
check('13c-2 堆叠态右滑同样=下一张（取消「上一张」）：G0_11 → G0_12，窗口 G0_12..G0_21；顶牌仍顺手势方向（向右）飞出', s.stackCurrent === 'G0_12' && s.stackIndex === 12 && s.stackWindow[0] === 'G0_12' && s.stackWindow[9] === 'G0_21' && s.stackCards === 10 && flyRight && flyRight.x > 0 && nextRight.log.includes('下一张顶牌（任一方向）'), JSON.stringify(nextRight));

// reset cursor to 0 via preview normal
await clickSel('.seg-btn[data-preview="normal"]'); await sleep(240);
s = await snap();
check('13c-3 预览「正常组」重置：顶牌 G0_0，窗口 G0_0..G0_9', s.stackCurrent === 'G0_0' && s.stackIndex === 0 && s.stackWindow[9] === 'G0_9' && s.stackCards === 10, JSON.stringify({ cur: s.stackCurrent, win9: s.stackWindow[9] }));

// 13d delete non-top card (G0_4) vertical: sub-threshold + commit + undo
let g4 = await cardPointAt('G0_4');
await drag(g4.x, g4.y, 0, 90, { steps: 6, stepMs: 14, restMs: 140 });
const sdMid = await snap();
await up(g4.x, g4.y + 90); await sleep(330);
const sdCancel = await snap();
await drag(g4.x, g4.y, 0, -200, { steps: 6, stepMs: 10 });
const sdBadge = await snap();
await up(g4.x, g4.y - 200); await sleep(70);
const sdFly = await snap();
await sleep(330);
s = await snap();
const sdAfter = { pending: s.pending.slice(), count: s.stackCount, cur: s.stackCurrent, win: [s.stackWindow[0], s.stackWindow[9]], has4: await evalPage(`!!document.querySelector('.stack-card[data-photo-id="G0_4"]')`), toast: s.toastVisible, toastCount: s.toastCount, undo: s.stackUndo, cards: s.stackCards };
check('13d 堆叠态删除非顶牌（按住 G0_4 上滑）：红 X 徽标 0.55–1 + 220ms 沿删除轴飞出（fly clone）+ 其余牌 FLIP 补位 + 新照片 G0_10 补末位 + 共 29 张 + toast 3s 撤销；未过阈值 90px 先回位不删', sdMid.stackBadgeShow === true && Number(sdMid.stackBadgeOpacity) > 0.7 && Number(sdMid.stackBadgeOpacity) < 0.9 && /translate3d\(0px, 90px, 0px\)/.test(await evalPage(`window.__liuDemo.snapshot().gestureReadout`)) === false && sdCancel.pending.length === 0 && sdBadge.stackBadgeShow === true && Number(sdBadge.stackBadgeOpacity) === 1 && sdFly.flying >= 1 && sdAfter.pending.join(',') === 'G0_4' && sdAfter.count === '共 29 张' && sdAfter.cur === 'G0_0' && sdAfter.win[0] === 'G0_0' && sdAfter.win[1] === 'G0_10' && sdAfter.has4 === false && sdAfter.toast === true && sdAfter.toastCount === '1' && sdAfter.undo && sdAfter.undo.photoId === 'G0_4' && sdAfter.undo.deletedWasCurrent === false && sdAfter.cards === 10, JSON.stringify({ mid: { badge: sdMid.stackBadgeShow, op: sdMid.stackBadgeOpacity, read: sdMid.gestureReadout }, cancel: sdCancel.pending, badge: { b: sdBadge.stackBadgeShow, op: sdBadge.stackBadgeOpacity }, fly: sdFly.flying, after: sdAfter }));
await clickSel('#toastUndo'); await sleep(380);
s = await snap();
const sdUndo = { pending: s.pending.slice(), count: s.stackCount, cur: s.stackCurrent, win: [s.stackWindow[0], s.stackWindow[9]], has4: await evalPage(`!!document.querySelector('.stack-card[data-photo-id="G0_4"]')`), toast: s.toastVisible, undo: s.stackUndo, cards: s.stackCards };
check('13d-2 堆叠态撤销：G0_4 回到原槽位（restore-in 200ms EaseOut），窗口恢复 G0_0..G0_9，共 30 张', sdUndo.pending.length === 0 && sdUndo.count === '共 30 张' && sdUndo.cur === 'G0_0' && sdUndo.win[0] === 'G0_0' && sdUndo.win[1] === 'G0_9' && sdUndo.has4 === true && sdUndo.toast === false && sdUndo.undo === null && sdUndo.cards === 10, JSON.stringify(sdUndo));

// 13e delete current top card (G0_0) via swipe up → cursor advances to G0_1; undo restores top
tg = await topGeo();
await swipeAt(tg.cx, tg.cy, 0, -200, { steps: 6, stepMs: 10 }); await sleep(520);
s = await snap();
const sdTop = { pending: s.pending.slice(), cur: s.stackCurrent, idx: s.stackIndex, win0: s.stackWindow[0], win9: s.stackWindow[9], count: s.stackCount, toast: s.toastVisible, undo: s.stackUndo };
check('13e 堆叠态删除顶牌（G0_0 上滑）：顶牌顺延到 G0_1（第 1/29 张），窗口 G0_1..G0_10，共 29 张', sdTop.pending.join(',') === 'G0_0' && sdTop.cur === 'G0_1' && sdTop.idx === 0 && sdTop.win0 === 'G0_1' && sdTop.win9 === 'G0_10' && sdTop.count === '共 29 张' && sdTop.toast === true && sdTop.undo && sdTop.undo.deletedWasCurrent === true, JSON.stringify(sdTop));
await clickSel('#toastUndo'); await sleep(380);
s = await snap();
const sdTopUndo = { pending: s.pending.slice(), cur: s.stackCurrent, win0: s.stackWindow[0], win9: s.stackWindow[9], count: s.stackCount, has0: await evalPage(`!!document.querySelector('.stack-card[data-photo-id="G0_0"]')`) };
check('13e-2 撤销恢复顶牌 G0_0 回原位（窗口 G0_0..G0_9，共 30 张）', sdTopUndo.pending.length === 0 && sdTopUndo.cur === 'G0_0' && sdTopUndo.win0 === 'G0_0' && sdTopUndo.win9 === 'G0_9' && sdTopUndo.count === '共 30 张' && sdTopUndo.has0 === true, JSON.stringify(sdTopUndo));

// 13f classic mapping on stack: vertical switch up; horizontal delete with tilt
await clickSel('.seg-btn[data-profile="ud"]'); await sleep(120);
tg = await topGeo();
await swipeAt(tg.cx, tg.cy, 0, -145, { steps: 6, stepMs: 10 }); await sleep(330);
s = await snap();
const udNext = { cur: s.stackCurrent, idx: s.stackIndex, win0: s.stackWindow[0], log: s.log.slice(-1)[0].text };
check('13f 堆叠态 + 备选映射「上下切换·左右删除」：上滑 145px → 下一张顶牌 G0_1（纵向切换轴，任一方向=下一张）', udNext.cur === 'G0_1' && udNext.idx === 1 && udNext.win0 === 'G0_1' && udNext.log.includes('切换轴(纵向') && udNext.log.includes('下一张顶牌（任一方向）'), JSON.stringify(udNext));
let g3 = await cardPointAt('G0_2');
await drag(g3.x, g3.y, 110, 0, { steps: 6, stepMs: 10 });
const hMid = await snap();
const hMidTf = await evalPage(`document.querySelector('.stack-card[data-photo-id="G0_2"]').style.transform`);
await up(g3.x + 110, g3.y); await sleep(520);
s = await snap();
const hAfter = { pending: s.pending.slice(), cur: s.stackCurrent, count: s.stackCount, toast: s.toastVisible };
check('13g 堆叠态 + 备选映射：按住 G0_2（露出部位）右滑 110px（≥22%W≈87）→ 红 X 徽标 + 横向倾斜（旋转叠加）→ 沿横向飞出待删 + toast', hMid.stackBadgeShow === true && Number(hMid.stackBadgeOpacity) === 1 && hMid.gestureReadout.includes('堆叠·删除轴(横向)') && /rotate\([\d.-]+deg\)/.test(hMidTf) && hMidTf.includes('translate3d(110px, 0px, 0px)') && hAfter.pending.join(',') === 'G0_2' && hAfter.cur === 'G0_1' && hAfter.count === '共 29 张' && hAfter.toast === true, JSON.stringify({ mid: { read: hMid.gestureReadout, tf: hMidTf, badge: hMid.stackBadgeShow, op: hMid.stackBadgeOpacity }, after: hAfter }));
await clickSel('#toastUndo'); await sleep(360);
s = await snap();
check('13g-2 备选映射堆叠态删除撤销：G0_2 恢复、共 30 张、顶牌仍 G0_1', s.pending.length === 0 && s.stackCount === '共 30 张' && s.stackCurrent === 'G0_1' && (await evalPage(`!!document.querySelector('.stack-card[data-photo-id="G0_2"]')`)) === true, JSON.stringify({ pending: s.pending, cur: s.stackCurrent }));
await clickSel('.seg-btn[data-profile="lr"]'); await sleep(120);

// 13h layout C stack gestures (only C remains)
tg = await topGeo();
await swipeAt(tg.cx, tg.cy, -80, 0, { steps: 4, stepMs: 10 }); await sleep(330);
s = await snap();
const cInfo2 = { cur: s.stackCurrent, win0: s.stackWindow[0], cards: s.stackCards };
check('13h 居中大堆叠：拖动顶牌（最上层）左滑 80px → 顶牌 G0_1 → G0_2，其余卡滑到新槽位，仍 10 张', cInfo2.cur === 'G0_2' && cInfo2.win0 === 'G0_2' && cInfo2.cards === 10, JSON.stringify(cInfo2));
const cTarget = await cardPointAt('G0_3');
await drag(cTarget.x, cTarget.y, 0, -200, { steps: 5, stepMs: 10 }); await up(cTarget.x, cTarget.y - 200); await sleep(520);
s = await snap();
const cDel = { pending: s.pending.slice(), cur: s.stackCurrent, count: s.stackCount, cards: s.stackCards };
check('13h-2 居中大堆叠：按住卡 G0_3（露出部位）上滑 → 红 X + 沿删除轴甩出待删（pending=G0_3）+ 共 29 张，其余卡滑到新槽位补位', cTarget.slot === 1 && cDel.pending.join(',') === 'G0_3' && cDel.cur === 'G0_2' && cDel.count === '共 29 张' && cDel.cards === 10, JSON.stringify({ target: cTarget, cDel }));
await clickSel('#toastUndo'); await sleep(360);

// 13i 1 张组 stack resultPull → result page → next group
await clickSel('.seg-btn[data-preview="single"]'); await sleep(260);
tg = await topGeo();
await swipeAt(tg.cx, tg.cy, -75, 0, { steps: 4, stepMs: 10 }); await sleep(380);
s = await snap();
const singleRes = { page: s.page, resultVisible: s.resultVisible, from: s.resultFrom, y: s.resultY, stackVisible: s.stackVisible };
await clickSel('#nextGroupBtn'); await sleep(380);
s = await snap();
const nextG2 = { page: s.page, cur: s.stackCurrent, idx: s.stackIndex, count: s.stackCount, cards: s.stackCards, title: s.groupTitle, from: s.resultFrom };
check('13i 堆叠态组尾（1 张组左滑过阈值）→ 结果页（来自堆叠，Y=0，堆叠隐藏）→ 下一组 → G1 大堆叠顶牌 G1_0、共 12 张、10 张', singleRes.page === 'result' && singleRes.resultVisible === true && singleRes.from === 'stack' && singleRes.y === '0' && singleRes.stackVisible === false && nextG2.page === 'stack' && nextG2.cur === 'G1_0' && nextG2.idx === 0 && nextG2.count === '共 12 张' && nextG2.cards === 10 && nextG2.title === '漫游 · 第 2 组' && nextG2.from === null, JSON.stringify({ singleRes, nextG2 }));

// 13j 拾忆 memory group cyclic switch + delete + undo
await clickSel('#tabShiji'); await sleep(220);
await evalPage(`document.querySelector('.mem-card[data-mem-id="M1"]').click()`); await sleep(260);
tg = await topGeo();
await swipeAt(tg.cx, tg.cy, -75, 0, { steps: 4, stepMs: 10 }); await sleep(330);
s = await snap();
const m1 = { cur: s.stackCurrent, idx: s.stackIndex, win: s.stackWindow.slice(), cards: s.stackCards };
for (let i = 0; i < 2; i++) { tg = await topGeo(); await swipeAt(tg.cx, tg.cy, -75, 0, { steps: 4, stepMs: 10 }); await sleep(330); }
s = await snap();
const mWrap = { cur: s.stackCurrent, idx: s.stackIndex, win: s.stackWindow.slice(), cards: s.stackCards };
check('13j 拾忆组堆叠态循环切换（M1 共 3 张）：左滑 1 次窗口循环为 [M1_1,M1_2,M1_0]，再滑 2 次回到 [M1_0,M1_1,M1_2]', m1.cur === 'M1_1' && m1.idx === 1 && m1.win.join(',') === 'M1_1,M1_2,M1_0' && m1.cards === 3 && mWrap.cur === 'M1_0' && mWrap.idx === 0 && mWrap.win.join(',') === 'M1_0,M1_1,M1_2' && mWrap.cards === 3, JSON.stringify({ m1, mWrap }));
const mg1 = await cardPointAt('M1_1');
await drag(mg1.x, mg1.y, 0, -200, { steps: 5, stepMs: 10 }); await up(mg1.x, mg1.y - 200); await sleep(520);
s = await snap();
const mDel = { pending: s.pending.slice(), cur: s.stackCurrent, count: s.stackCount, cards: s.stackCards, win: s.stackWindow.slice() };
check('13j-2 拾忆组堆叠态删除非顶牌 M1_1 → 剩 2 张（M1_0 顶牌，M1_2 补位），共 2 张，toast 撤销', mDel.pending.join(',') === 'M1_1' && mDel.cur === 'M1_0' && mDel.count === '共 2 张' && mDel.cards === 2 && mDel.win.join(',') === 'M1_0,M1_2', JSON.stringify(mDel));
await clickSel('#toastUndo'); await sleep(360);
s = await snap();
check('13j-3 拾忆组堆叠态撤销：恢复 3 张 [M1_0,M1_1,M1_2]', s.pending.length === 0 && s.stackCount === '共 3 张' && s.stackCards === 3 && s.stackWindow.join(',') === 'M1_0,M1_1,M1_2', JSON.stringify({ pending: s.pending, win: s.stackWindow }));

// 13k edge guard + tap still opens hero from stack
await page.goto(url, { settleMs: 300 }); await sleep(240);
const stageCy = await evalPage(`(() => { const r = document.querySelector('#stackStage').getBoundingClientRect(); return r.top + r.height * 0.42; })()`);
await drag(phone.x + 10, stageCy, 90, 0, { steps: 5, stepMs: 10 });
await up(phone.x + 100, stageCy); await sleep(380);
s = await snap();
const edgeOk = s.page === 'stack' && s.stackCurrent === 'G0_0' && s.stackIndex === 0 && s.pending.length === 0;
tg = await topGeo();
await down(tg.cx, tg.cy); await sleep(30); await up(tg.cx, tg.cy); await sleep(430);
s = await snap();
check('13k 堆叠态边缘 24dp 避让（x=10 起手滑动无效）；普通点按顶牌仍正常 hero 进全屏（G0_0 1/30），拖拽后不会误触点击', edgeOk && s.page === 'viewer' && s.viewerCurrent === 'G0_0' && s.progress === '1 / 30', JSON.stringify({ edgeOk, page: s.page, cur: s.viewerCurrent, prog: s.progress }));

// 13l reduced motion stack switch/delete
await page.goto(url, { settleMs: 300 }); await sleep(220);
await clickSel('#toggleReduced'); await sleep(60);
tg = await topGeo();
await drag(tg.cx, tg.cy, -80, 0, { steps: 4, stepMs: 8 }); await up(tg.cx - 80, tg.cy); await sleep(160);
s = await snap();
const rmSw = { cur: s.stackCurrent, flying: s.flying, busy: s.busy, log: s.log.slice(-1)[0].text };
tg = await topGeo();
await drag(tg.cx, tg.cy, 0, -200, { steps: 4, stepMs: 8 }); await up(tg.cx, tg.cy - 200); await sleep(200);
s = await snap();
const rmDel = { pending: s.pending.slice(), cur: s.stackCurrent, toast: s.toastVisible, count: s.stackCount };
check('13l 减少动态效果（堆叠态）：左滑直接就位 + 120ms 淡入（无 fly clone）；上滑 100ms 淡出后提交待删（G0_1 → pending，顶牌顺延 G0_2）', rmSw.cur === 'G0_1' && rmSw.flying === 0 && rmSw.busy === false && rmSw.log.includes('减少动态效果') && rmDel.pending.join(',') === 'G0_1' && rmDel.cur === 'G0_2' && rmDel.toast === true && rmDel.count === '共 29 张', JSON.stringify({ rmSw, rmDel }));


// 13m 堆叠态：左右任一方向都是下一张；回上一张走全屏
await page.goto(url, { settleMs: 300 }); await sleep(500);
tg = await topGeo();
await swipeAt(tg.cx, tg.cy, 75, 0, { steps: 4, stepMs: 10 }); await sleep(320);
s = await snap();
const both1 = { cur: s.stackCurrent, idx: s.stackIndex, win0: s.stackWindow[0] };
tg = await topGeo();
await swipeAt(tg.cx, tg.cy, -75, 0, { steps: 4, stepMs: 10 }); await sleep(320);
s = await snap();
const both2 = { cur: s.stackCurrent, idx: s.stackIndex, win0: s.stackWindow[0] };
check('13m 堆叠态从第 1 张起：右滑 +75 → 下一张 G0_1（不再有组首橡皮筋）；再左滑 -75 → 下一张 G0_2（两方向同为下一张）', both1.cur === 'G0_1' && both1.idx === 1 && both1.win0 === 'G0_1' && both2.cur === 'G0_2' && both2.idx === 2 && both2.win0 === 'G0_2', JSON.stringify({ both1, both2 }));
// 点顶牌进全屏 → 全屏右滑回上一张（全屏流语义保持不变）
const topPt = await cardPointAt((await snap()).stackCurrent);
await mouse('mousePressed', topPt.x, topPt.y); await sleep(25); await mouse('mouseReleased', topPt.x, topPt.y); await sleep(450);
s = await snap();
const vOpen = { page: s.page, cur: s.viewerCurrent, prog: s.progress };
await swipe(75, 0, { steps: 5, stepMs: 10 }); await sleep(330);
s = await snap();
const vBack = { cur: s.viewerCurrent, prog: s.progress };
check('13m-2 回上一张走全屏：点顶牌 G0_2 进全屏 3/30 → 全屏右滑（默认映射=上一张）回到 G0_1 2/30', vOpen.page === 'viewer' && vOpen.cur === 'G0_2' && vOpen.prog === '3 / 30' && vBack.cur === 'G0_1' && vBack.prog === '2 / 30', JSON.stringify({ vOpen, vBack }));

// 14 堆叠生成动画
await page.goto(url, { settleMs: 40 }); await sleep(35);
const genEarly = await evalPage(`(() => { const cards = [...document.querySelectorAll('.stack-card')]; const top = document.querySelector('.stack-card[data-idx="0"]'); return { n: cards.length, anims: cards.filter(c => c.getAnimations().length > 0).length, topAnims: top.getAnimations().length, topOpacity: Number(getComputedStyle(top).opacity), log: window.__liuDemo.snapshot().log.slice(-4).map(l => l.text) }; })()`);
await page.screenshot({ path: shotDir + '/14a-generation-mid.png' });
await sleep(750);
const genDone = await evalPage(`(() => { const cards = [...document.querySelectorAll('.stack-card')]; const top = document.querySelector('.stack-card[data-idx="0"]'); return { anims: cards.filter(c => c.getAnimations().length > 0).length, topOpacity: Number(getComputedStyle(top).opacity), tf: top.style.transform, bbox: (() => { const r = top.getBoundingClientRect(); return { w: Math.round(r.width), h: Math.round(r.height) }; })() }; })()`);
check('14a 堆叠生成动画：进入堆叠 10 张全部在动画中（底层→顶牌错峰 32ms、每张 320ms EaseOut 聚拢成摞；顶牌延迟 288ms 尚透明），约 750ms 后全部落位（0 残留动画、顶牌不透明、最终 −2°）', genEarly.n === 10 && genEarly.anims === 10 && genEarly.topAnims >= 1 && genEarly.topOpacity < 0.5 && genEarly.log.some(t => t.includes('堆叠生成动画')) && genDone.anims === 0 && genDone.topOpacity === 1 && genDone.tf === 'rotate(-2deg)', JSON.stringify({ genEarly: { anims: genEarly.anims, topOp: genEarly.topOpacity, log: genEarly.log.slice(-1) }, genDone }));

// 14b 生成动画可被手势打断
await page.goto(url, { settleMs: 40 }); await sleep(30);
tg = await topGeo();
await drag(tg.cx, tg.cy, -80, 0, { steps: 4, stepMs: 8 });
const genCancelAnims = await evalPage(`[...document.querySelectorAll('.stack-card')].filter(c => c.getAnimations().length > 0).length`);
await up(tg.cx - 80, tg.cy); await sleep(330);
s = await snap();
check('14b 生成动画可打断：动画进行中直接左滑 80px → 生成动画立即收口（0 残留），并完成下一张 G0_0 → G0_1', genCancelAnims === 0 && s.stackCurrent === 'G0_1' && s.stackIndex === 1 && s.stackWindow[0] === 'G0_1', JSON.stringify({ genCancelAnims, cur: s.stackCurrent }));

// 14c 减少动态效果：仅整屏 120ms 淡入，无卡片位移动画
await page.goto(url, { settleMs: 40 }); await sleep(40);
await clickSel('#toggleReduced'); await sleep(40);
await clickSel('.seg-btn[data-preview="single"]'); await sleep(50);
const rmGen = await evalPage(`(() => ({ cardAnims: [...document.querySelectorAll('.stack-card')].filter(c => c.getAnimations().length > 0).length, screenAnims: document.querySelector('#stackScreen').getAnimations().length, topOpacity: Number(getComputedStyle(document.querySelector('.stack-card[data-idx="0"]')).opacity) }))()`);
check('14c 减少动态效果下首次生成（预览 1 张组 S0）：卡片不位移（0 个卡片动画、立即可见），仅整屏 120ms 淡入', rmGen.cardAnims === 0 && rmGen.screenAnims >= 1 && rmGen.topOpacity === 1, JSON.stringify(rmGen));

// 14d 生成动画每个堆叠只播一次（重复回到同一堆叠不重播；新生成的堆叠才播）
await page.goto(url, { settleMs: 300 }); await sleep(800); // 首次打开 G0 已生成并播完
await clickSel('#tabShiji'); await sleep(220);
await evalPage(`document.querySelector('.mem-card[data-mem-id="M0"]').click()`); await sleep(45);
const m0Gen = await evalPage(`[...document.querySelectorAll('.stack-card')].filter(c => c.getAnimations().length > 0).length`);
await page.screenshot({ path: shotDir + '/14d-m0-generation.png' });
await sleep(520);
await clickSel('#stackBack'); await sleep(220);
await evalPage(`document.querySelector('.mem-card[data-mem-id="M0"]').click()`); await sleep(60);
const m0Again = await evalPage(`[...document.querySelectorAll('.stack-card')].filter(c => c.getAnimations().length > 0).length`);
await clickSel('#tabRoving'); await sleep(60);
const g0Again = await evalPage(`[...document.querySelectorAll('.stack-card')].filter(c => c.getAnimations().length > 0).length`);
await clickSel('.seg-btn[data-preview="single"]'); await sleep(45);
const s0Gen = await evalPage(`[...document.querySelectorAll('.stack-card')].filter(c => c.getAnimations().length > 0).length`);
await sleep(420);
await clickSel('.seg-btn[data-preview="normal"]'); await sleep(55);
const g0Prev = await evalPage(`[...document.querySelectorAll('.stack-card')].filter(c => c.getAnimations().length > 0).length`);
check('14d 生成动画只在该堆叠首次生成时播一次：拾忆 M0 首次 4 张在动画中；返回再选 M0 = 0；切回漫游 G0 = 0；预览 1 张组 S0 首次 = 1；再切回正常组 G0 = 0（不重播）', m0Gen === 4 && m0Again === 0 && g0Again === 0 && s0Gen === 1 && g0Prev === 0, JSON.stringify({ m0Gen, m0Again, g0Again, s0Gen, g0Prev }));
// 下一组 / 换组：新生成的堆叠播一次；换回已生成过的堆叠不重播
await clickSel('#btnResult'); await sleep(320);
await clickSel('#nextGroupBtn'); await sleep(45);
const g1Gen = await evalPage(`[...document.querySelectorAll('.stack-card')].filter(c => c.getAnimations().length > 0).length`);
await sleep(720);
await clickSel('#brandBtn'); await sleep(45);
const g2Gen = await evalPage(`[...document.querySelectorAll('.stack-card')].filter(c => c.getAnimations().length > 0).length`);
await sleep(720);
await clickSel('#brandBtn'); await sleep(60);
const g0Cycle = await evalPage(`[...document.querySelectorAll('.stack-card')].filter(c => c.getAnimations().length > 0).length`);
await sleep(700);
s = await snap();
const g0CycleState = { title: s.groupTitle, cur: s.stackCurrent, cards: s.stackCards };
check('14d-2 每次换一组（重新加载新照片）都播生成动画：结果页「下一组」→ G1 首次 10 张动画；「流」→ G2 首次 10 张；再换回 G0（演示循环回同一组）仍 10 张动画', g1Gen === 10 && g2Gen === 10 && g0Cycle === 10 && g0CycleState.title === '漫游 · 第 1 组' && g0CycleState.cur === 'G0_0' && g0CycleState.cards === 10, JSON.stringify({ g1Gen, g2Gen, g0Cycle, g0CycleState }));


// 15 首页漫游不显示组名/张数；点照片进全屏显示 viewerTop（返回 + 组名 + 进度）并有明确返回堆叠入口
await page.goto(url, { settleMs: 300 }); await sleep(750);
const homeTop0 = await evalPage(`(() => { const sr = document.querySelector('#stackStage').getBoundingClientRect(); const pr = document.querySelector('#phone').getBoundingClientRect(); return { head: getComputedStyle(document.querySelector('#stackHead')).display, stageTop: Math.round(sr.top - pr.top), title: document.querySelector('#stackTitle').textContent, countHidden: document.querySelector('#stackCount').hidden, topbarHidden: document.querySelector('#topbar').hidden }; })()`);
const hpt = await cardPointAt('G0_0');
await mouse('mousePressed', hpt.x, hpt.y); await sleep(25); await mouse('mouseReleased', hpt.x, hpt.y); await sleep(450);
s = await snap();
const homeViewer = await evalPage(`(() => ({ topbarHidden: document.querySelector('#topbar').hidden, viewerTopHidden: document.querySelector('#viewerTop').hidden, viewerTopDisplay: getComputedStyle(document.querySelector('#viewerTop')).display, backVisible: getComputedStyle(document.querySelector('#backBtn')).display !== 'none' && document.querySelector('#backBtn').getBoundingClientRect().width >= 44, title: document.querySelector('#viewerTitle').textContent, prog: document.querySelector('#viewerProgress').textContent }))()`);
check('15a 首页隐藏「漫游·第N组 / 共N张」，舞台从 y=92（顶栏下）开始；点照片进全屏后顶栏隐藏、顶部显示 viewerTop：返回按钮 +「漫游 · 第 1 组」+ 1 / 30（有明确返回堆叠入口）', homeTop0.head === 'none' && homeTop0.stageTop === 92 && homeTop0.title === '' && homeTop0.countHidden === true && homeTop0.topbarHidden === false && s.page === 'viewer' && s.viewerVisible === true && s.viewerCurrent === 'G0_0' && s.progress === '1 / 30' && homeViewer.topbarHidden === true && homeViewer.viewerTopHidden === false && homeViewer.viewerTopDisplay !== 'none' && homeViewer.backVisible === true && homeViewer.title === '漫游 · 第 1 组' && homeViewer.prog === '1 / 30', JSON.stringify({ homeTop0, viewer: { page: s.page, cur: s.viewerCurrent, prog: s.progress }, homeViewer }));
// 单击显隐控件：viewerTop 与底部日期地点一起隐藏 / 再点显示
await tapStage(); await sleep(430);
const chromeOff = await evalPage(`(() => ({ viewerChromeHidden: document.querySelector('#viewerScreen').classList.contains('chrome-hidden'), topbarHidden: document.querySelector('#topbar').hidden, topbarChromeHidden: document.querySelector('#topbar').classList.contains('chrome-hidden') }))()`);
await tapStage(); await sleep(430);
const chromeOn = await evalPage(`(() => ({ viewerChromeHidden: document.querySelector('#viewerScreen').classList.contains('chrome-hidden') }))()`);
check('15b 全屏单击显隐：点一下 → viewerTop 与底部日期地点隐藏（viewerScreen.chrome-hidden），顶栏保持隐藏；再点一下恢复显示', chromeOff.viewerChromeHidden === true && chromeOff.topbarHidden === true && chromeOff.topbarChromeHidden === false && chromeOn.viewerChromeHidden === false, JSON.stringify({ chromeOff, chromeOn }));
// 点返回按钮 → 反向 Hero 回堆叠（顶牌=当前张），首页仍无栈头
await clickSel('#backBtn'); await sleep(420);
s = await snap();
const backHome = await evalPage(`(() => ({ head: getComputedStyle(document.querySelector('#stackHead')).display, topbarHidden: document.querySelector('#topbar').hidden, topbarChromeHidden: document.querySelector('#topbar').classList.contains('chrome-hidden'), viewerTopHidden: document.querySelector('#viewerTop').hidden }))()`);
check('15c 全屏点返回按钮 → 反向 Hero 返回堆叠（顶牌=当前张 G0_0，首页仍无栈头、顶栏可见）', s.page === 'stack' && s.viewerVisible === false && s.stackCurrent === 'G0_0' && s.stackIndex === 0 && backHome.head === 'none' && backHome.topbarHidden === false && backHome.topbarChromeHidden === false && backHome.viewerTopHidden === false, JSON.stringify({ page: s.page, cur: s.stackCurrent, backHome }));
// 再次进全屏 → Esc 返回堆叠
const hpt2 = await cardPointAt('G0_0');
await mouse('mousePressed', hpt2.x, hpt2.y); await sleep(25); await mouse('mouseReleased', hpt2.x, hpt2.y); await sleep(450);
const escOpen = await evalPage(`window.__liuDemo.snapshot().page`);
await evalPage(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))`); await sleep(420);
s = await snap();
check('15d 全屏按 Esc（等价系统返回）→ 返回堆叠（顶牌=当前张 G0_0）', escOpen === 'viewer' && s.page === 'stack' && s.stackCurrent === 'G0_0' && s.stackIndex === 0 && s.topbarHidden === false, JSON.stringify({ escOpen, page: s.page, cur: s.stackCurrent }));
// 堆叠首页点「流」= 换一组 → 第 2 组堆叠 + 生成动画，顶栏可见、无栈头
await clickSel('#brandBtn'); await sleep(60);
const brandGen = await evalPage(`[...document.querySelectorAll('.stack-card')].filter(c => c.getAnimations().length > 0).length`);
await sleep(700);
s = await snap();
check('15e 堆叠首页点「流」= 换一组 → 第 2 组堆叠（G1，共 12 张）并播放生成动画（10 张全部在动画中），顶栏可见、无栈头', s.page === 'stack' && s.groupTitle === '漫游 · 第 2 组' && s.stackCurrent === 'G1_0' && s.stackCards === 10 && s.rovingIndex === 1 && brandGen === 10 && s.topbarHidden === false && s.stackTitle === '' && s.stackCountHidden === true, JSON.stringify({ brandGen, after: { page: s.page, title: s.groupTitle, cur: s.stackCurrent, cards: s.stackCards, idx: s.rovingIndex } }));
// 拾忆组内堆叠仍显示栈头（返回 + 组名 + 共 N 张）
await clickSel('#tabShiji'); await sleep(220);
await evalPage(`document.querySelector('.mem-card[data-mem-id="M0"]').click()`); await sleep(300);
s = await snap();
const memHead = await evalPage(`(() => ({ display: getComputedStyle(document.querySelector('#stackHead')).display, backVisible: !document.querySelector('#stackBack').hidden, title: document.querySelector('#stackTitle').textContent, count: document.querySelector('#stackCount').textContent, countHidden: document.querySelector('#stackCount').hidden, topbarHidden: document.querySelector('#topbar').hidden }))()`);
check('15f 拾忆选组后的堆叠仍显示栈头：返回按钮 + 组名「2025年5月 · 杭州」+「共 4 张」，顶栏隐藏', memHead.display !== 'none' && memHead.backVisible === true && memHead.title === '2025年5月 · 杭州' && memHead.count === '共 4 张' && memHead.countHidden === false && memHead.topbarHidden === true, JSON.stringify(memHead));


// 16 入口补齐（PM 评审 v1.9 → v1.10）：顶栏设置齿轮 + 待删除区；全屏 viewerTop 右侧待删除区；拾忆栈头右侧待删除区
await page.goto(url, { settleMs: 300 }); await sleep(750);
const tbInfo = await evalPage(`(() => { const q = (id) => { const el = document.querySelector(id); const r = el ? el.getBoundingClientRect() : null; return el ? { visible: r.width >= 44 && r.height >= 44 && getComputedStyle(el).display !== 'none', w: Math.round(r.width), h: Math.round(r.height), x: Math.round(r.left) } : null; }; const sw = document.querySelector('.mode-switch').getBoundingClientRect(); const pr = document.querySelector('#phone').getBoundingClientRect(); return { brand: q('#brandBtn'), gear: q('#gearBtn'), queue: q('#queueBtn'), switchCenter: Math.round(sw.left + sw.width / 2 - pr.left), phoneMid: Math.round(pr.width / 2), gearBeforeQueue: document.querySelector('#gearBtn').getBoundingClientRect().left < document.querySelector('#queueBtn').getBoundingClientRect().left, topbarVisible: !document.querySelector('#topbar').hidden }; })()`);
await clickSel('#gearBtn'); await sleep(80);
const gearToast = await evalPage(`({ show: document.querySelector('#phoneToast').classList.contains('show'), text: document.querySelector('#phoneToast').textContent })`);
await clickSel('#queueBtn'); await sleep(80);
const queueToast = await evalPage(`({ show: document.querySelector('#phoneToast').classList.contains('show'), text: document.querySelector('#phoneToast').textContent })`);
check('16a 首页顶栏（与 Release 1.17 一致）：流 + 居中的 漫游｜拾忆 + 右侧 48dp 设置齿轮 + 48dp 待删除区入口（含角标）；齿轮与待删除均可点', tbInfo.topbarVisible && tbInfo.brand.visible && tbInfo.gear.visible && tbInfo.gear.w === 48 && tbInfo.gear.h === 48 && tbInfo.queue.visible && tbInfo.queue.w === 48 && tbInfo.gearBeforeQueue && Math.abs(tbInfo.switchCenter - tbInfo.phoneMid) <= 1 && gearToast.show && gearToast.text.includes('设置入口') && queueToast.show && queueToast.text.includes('待删除区入口'), JSON.stringify({ tbInfo, gearToast, queueToast }));

// 16b 全屏 viewerTop 右侧待删除区入口（首页漫游 & 拾忆组内均有；带角标；可点）
await sleep(1700); // 等 phoneToast 消失
const hpt16 = await cardPointAt('G0_0');
await mouse('mousePressed', hpt16.x, hpt16.y); await sleep(25); await mouse('mouseReleased', hpt16.x, hpt16.y); await sleep(450);
await swipe(0, -200, { steps: 5, stepMs: 10 }); await sleep(560); // 标记 G0_0 待删 → G0_1
const vq = await evalPage(`(() => { const el = document.querySelector('#viewerQueueBtn'); const r = el.getBoundingClientRect(); const top = document.querySelector('#viewerTop').getBoundingClientRect(); const pr = document.querySelector('#phone').getBoundingClientRect(); const back = document.querySelector('#backBtn').getBoundingClientRect(); const badge = el.querySelector('.queue-count'); return { visible: r.width === 48 && r.height === 48 && getComputedStyle(document.querySelector('#viewerTop')).display !== 'none', w: Math.round(r.width), h: Math.round(r.height), rightGap: Math.round(pr.right - 16 - r.right), x: Math.round(r.left), onRightOfTitle: r.left > document.querySelector('#viewerTitle').getBoundingClientRect().left, backLeft: Math.round(back.left - pr.left), title: document.querySelector('#viewerTitle').textContent, prog: document.querySelector('#viewerProgress').textContent, badgeShown: !badge.hidden, badgeText: badge.textContent, viewerCurrent: window.__liuDemo.snapshot().viewerCurrent }; })()`);
await clickSel('#viewerQueueBtn'); await sleep(90);
const vqToast = await evalPage(`({ show: document.querySelector('#phoneToast').classList.contains('show'), text: document.querySelector('#phoneToast').textContent })`);
check('16b 全屏 viewerTop 右侧保留 48dp 待删除区入口（带角标）：首页漫游全屏三栏 返回 | 标题/进度 | 待删除；标记待删后角标同步为 1 且入口可点', vq.visible && vq.w === 48 && vq.h === 48 && vq.rightGap <= 1 && vq.onRightOfTitle && vq.title === '漫游 · 第 1 组' && vq.prog === '1 / 29' && vq.badgeShown && vq.badgeText === '1' && vqToast.show && vqToast.text.includes('待删除区入口'), JSON.stringify({ vq, vqToast }));

// 16c 拾忆选组后的堆叠栈头右侧待删除区入口（带角标；可点）
await page.goto(url, { settleMs: 300 }); await sleep(750);
await clickSel('#tabShiji'); await sleep(220);
await evalPage(`document.querySelector('.mem-card[data-mem-id="M0"]').click()`); await sleep(320);
const sq = await evalPage(`(() => { const el = document.querySelector('#stackQueueBtn'); const r = el.getBoundingClientRect(); const pr = document.querySelector('#phone').getBoundingClientRect(); const badge = el.querySelector('.queue-count'); return { headVisible: getComputedStyle(document.querySelector('#stackHead')).display !== 'none', visible: r.width === 48 && r.height === 48, w: Math.round(r.width), h: Math.round(r.height), rightGap: Math.round(pr.right - 16 - r.right), title: document.querySelector('#stackTitle').textContent, count: document.querySelector('#stackCount').textContent, backVisible: !document.querySelector('#stackBack').hidden, badgeShown: !badge.hidden }; })()`);
await clickSel('#stackQueueBtn'); await sleep(90);
const sqToast = await evalPage(`({ show: document.querySelector('#phoneToast').classList.contains('show'), text: document.querySelector('#phoneToast').textContent })`);
tg = await topGeo();
await swipeAt(tg.cx, tg.cy, 0, -200, { steps: 5, stepMs: 10 }); await sleep(560); // 标记顶牌待删
const sqBadge = await evalPage(`(() => { const badge = document.querySelector('#stackQueueBtn .queue-count'); return { shown: !badge.hidden, text: badge.textContent, count: document.querySelector('#stackCount').textContent }; })()`);
check('16c 拾忆选组后的堆叠栈头右侧保留 48dp 待删除区入口（返回 + 组名 + 共 N 张 + 待删除）；可点且删除一张后角标同步为 1', sq.headVisible && sq.visible && sq.w === 48 && sq.h === 48 && sq.rightGap <= 1 && sq.title === '2025年5月 · 杭州' && sq.count === '共 4 张' && sq.backVisible && sq.badgeShown === false && sqToast.show && sqToast.text.includes('待删除区入口') && sqBadge.shown && sqBadge.text === '1' && sqBadge.count === '共 3 张', JSON.stringify({ sq, sqToast, sqBadge }));

check('no page exceptions', page.consoleErrors.length === 0, page.consoleErrors.join(' | '));

const passed = checks.filter(c => c.ok).length;
console.log(`\n${passed}/${checks.length} checks passed`);
const failed = checks.filter(c => !c.ok);
if (failed.length) console.log('FAILED:', failed.map(f => f.name + ' :: ' + f.detail).join('\n'));
await browser.close();
process.exit(failed.length ? 1 : 0);
