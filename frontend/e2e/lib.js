// 공용: Edge(headless)로 로그인하고, 화면마다 콘솔 오류·페이지 오류·실패한 API 응답을 모은다.
const { chromium } = require('playwright-core');
const path = require('path');
const BASE = process.env.BASE || 'http://localhost:5174';
// 시험할 저장소(조직/이름). 예: E2E_REPO=icam/sample
const REPO = process.env.E2E_REPO;
if (!REPO || !/^[^/]+\/[^/]+$/.test(REPO)) { console.error('E2E_REPO=<조직>/<저장소> 를 지정하세요'); process.exit(2); }
const [ORG, NAME] = REPO.split('/');
// 실행 중인 예전 서버 컨테이너(12-22)에 없는 API: 새 서버가 필요
const OLD_BACKEND = ['/api/release-requests', '/release-requests', '/api/admin/systems'];
const known = new Set();
const SHOTS = path.join(__dirname, 'shots');
require('fs').mkdirSync(SHOTS, { recursive: true });

async function start() {
  const browser = await chromium.launch({ channel: 'msedge', headless: true });
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 }, locale: 'en-US' });
  const page = await ctx.newPage();
  const log = [];
  page.on('console', (m) => {
    const x = m.text();
    if (m.type() !== 'error' && !/^Warning:/.test(x)) return;
    if (/ERR_NAME_NOT_RESOLVED|status of 404 \(Not Found\)/.test(x)) return; // 아바타(gitea:3000)·404 는 아래 응답 검사에서 본다
    log.push(`console: ${x.slice(0, 300)}`);
  });
  page.on('pageerror', (e) => log.push(`pageerror: ${e.message.slice(0, 300)}`));
  page.on('response', async (r) => {
    const u = r.url();
    if (u.includes('/api/') && r.status() >= 400) {
      if (r.status() === 404 && /\/user\/starred\//.test(u)) return;            // 별표 안 함 = 404 (Gitea 정상)
      if (r.status() === 404 && OLD_BACKEND.some((x) => u.includes(x))) { known.add(u.replace(BASE, '')); return; }
      let body = ''; try { body = (await r.text()).slice(0, 200); } catch {}
      log.push(`api ${r.status()} ${r.request().method()} ${u.replace(BASE, '')} ${body}`);
    }
  });
  page.setDefaultTimeout(10000);
  await page.goto(BASE + '/login', { timeout: 60000 }); // 개발 서버 첫 적재는 느리다
  await page.waitForTimeout(1500);
  const btn = page.getByRole('button', { name: /sign in/i });
  await btn.click();
  await page.waitForURL((u) => !u.pathname.startsWith('/login'), { timeout: 15000 });
  log.length = 0;
  return { browser, ctx, page, log };
}

const results = [];
async function check(t, name, fn) {
  t.log.length = 0;
  let err = null;
  try { await fn(t.page); } catch (e) { err = e.message.split('\n')[0].slice(0, 300); }
  await t.page.waitForTimeout(400);
  const issues = [...t.log];
  if (err) issues.unshift(`FAIL: ${err}`);
  const file = name.replace(/[^A-Za-z0-9]+/g, '_').slice(0, 60) + '.png';
  try { await t.page.screenshot({ path: path.join(SHOTS, file), fullPage: false }); } catch {}
  results.push({ name, ok: !issues.length, issues });
  console.log(`${issues.length ? 'XX' : 'ok'} ${name}${issues.length ? '\n   - ' + issues.join('\n   - ') : ''}`);
}

async function settle(page, ms = 1200) {
  await page.waitForLoadState('networkidle').catch(() => {});
  await page.waitForTimeout(ms);
}

function summary() {
  const bad = results.filter((r) => !r.ok);
  console.log(`\n== ${results.length - bad.length}/${results.length} ok`);
  if (known.size) console.log('old backend (skipped):', [...known].join(', '));
  return bad.length;
}

module.exports = { start, check, settle, summary, BASE, known, REPO, ORG, NAME };
