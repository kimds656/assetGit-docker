// 앞에서 건너뛴 화면: DB 환경 요청 창(저장소 고른 뒤), 객체 잠금 입력 검사, 업로드 파일 선택, Wiki 새 페이지, 알림 탭.
// 쓰기 요청은 모두 막는다(막히면 E2E_BLOCKED 오류가 화면에 떠야 정상).
const { start, check, settle, summary, BASE, REPO, ORG, NAME } = require('./lib');
const fs = require('fs'); const path = require('path');
const assert = (c, m) => { if (!c) throw new Error(m); };
const R = REPO;

(async () => {
  const t = await start();
  const p = t.page;
  const sent = [];
  await p.route('**/api/**', (route) => {
    const m = route.request().method();
    if (m === 'GET' || route.request().url().includes('/api/gitea/markdown')) return route.continue();
    sent.push(`${m} ${route.request().url().replace(BASE, '')}`);
    return route.fulfill({ status: 418, contentType: 'application/json', body: JSON.stringify({ code: 'E2E_BLOCKED', message: 'blocked by e2e' }) });
  });
  const go = async (u) => { await p.goto(BASE + u); await settle(p); };
  const ignore418 = () => { t.log.splice(0, t.log.length, ...t.log.filter((l) => !/418|teapot|E2E_BLOCKED/.test(l))); };

  await check(t, 'DB environments: pick repo → every request dialog', async () => {
    await go('/admin/db-environments');
    const sel = p.locator('.ant-select', { hasText: 'Repository with db/' }).first();
    if (!(await sel.count())) { console.log('   no shared work schema box (no system configured)'); return; }
    await sel.click(); await p.waitForTimeout(300);
    await p.locator('.ant-select-dropdown:visible .ant-select-item-option').first().click(); await p.waitForTimeout(300);
    const names = ['Request sync from source', 'Request data reload', 'Request production data reload', 'Request shared rebuild', 'Request CI rebuild', 'Request shared initial clone', 'Request CI initial clone'];
    const out = [];
    for (const n of names) {
      const b = p.getByRole('button', { name: n, exact: true });
      if (!(await b.count())) { out.push(`${n}: missing`); continue; }
      assert(await b.isEnabled(), n + ' still disabled after picking repo');
      await b.click(); await p.waitForTimeout(500);
      const modal = p.locator('.ant-modal-wrap:visible .ant-modal').last();
      assert(await modal.count(), n + ': no dialog');
      const title = (await modal.locator('.ant-modal-title').innerText()).trim();
      const ok = modal.locator('.ant-modal-footer button').last();
      sent.length = 0;
      await ok.click(); await p.waitForTimeout(600);
      const errs = await modal.locator('.ant-form-item-explain-error').allInnerTexts();
      out.push(`${n} → "${title}" : ${errs.length ? 'validation: ' + errs.join('/') : sent.length ? 'submitted (blocked) ' + sent[0] : 'nothing'}`);
      const shownErr = await modal.locator('.ant-alert-error').count();
      if (sent.length) assert(shownErr || await p.locator('.ant-message-error').count(), n + ': server error not shown to user');
      await modal.getByRole('button', { name: 'Cancel' }).first().click().catch(() => p.keyboard.press('Escape'));
      await p.waitForTimeout(400);
    }
    console.log('   ' + out.join('\n   '));
    ignore418();
  });

  await check(t, 'object locks: empty Lock shows validation, blocked lock shows error', async () => {
    await go('/ext/dbconfig/locks');
    await p.locator('header .ant-select').first().click(); await p.waitForTimeout(300);
    await p.locator('.ant-select-dropdown:visible .ant-select-item-option').first().click(); await settle(p, 600);
    await go('/ext/dbconfig/locks');
    assert(!(await p.getByText('Choose a system at the top.').count()), 'system choice lost after reload');
    sent.length = 0;
    await p.getByRole('button', { name: 'Lock', exact: true }).click(); await p.waitForTimeout(500);
    const errs = await p.locator('.ant-form-item-explain-error').count();
    assert(errs > 0, 'no validation');
    assert(!sent.length, 'sent with empty form');
    await p.getByPlaceholder('Schema').fill('MYAPP');
    await p.getByPlaceholder(/Object name/).fill('E2E_OBJ');
    await p.getByPlaceholder(/Working branch/).fill('feature/e2e');
    const typeSel = p.locator('form .ant-select').first(); await typeSel.click(); await p.waitForTimeout(200);
    await p.locator('.ant-select-dropdown:visible .ant-select-item-option').first().click();
    await p.getByRole('button', { name: 'Lock', exact: true }).click(); await p.waitForTimeout(800);
    assert(sent.length === 1, 'expected one request, got ' + sent.length);
    const shown = await p.locator('.ant-alert-error, .ant-message-error').count();
    assert(shown, 'failure not shown to user');
    ignore418();
  });

  await check(t, 'upload: pick files → list → commit (blocked) shows error', async () => {
    await go(`/repos/${R}/upload`);
    const f = path.join(require('os').tmpdir(), 'e2e-upload.txt'); fs.writeFileSync(f, 'e2e');
    await p.locator('input[type=file]').first().setInputFiles(f); await p.waitForTimeout(500);
    assert(await p.getByText('e2e-upload.txt').count(), 'file not listed');
    sent.length = 0;
    await p.getByRole('button', { name: 'Commit changes' }).click(); await p.waitForTimeout(1000);
    assert(sent.length, 'commit did not send');
    assert(await p.locator('.ant-alert-error, .ant-message-error').count(), 'failure not shown');
    ignore418();
  });

  await check(t, 'wiki: new page editor opens, empty save validated', async () => {
    await go(`/repos/${R}?tab=wiki`);
    const b = p.getByRole('button', { name: /Create the first page|New page/ }).first();
    await b.click(); await p.waitForTimeout(500);
    const inputs = await p.locator('main input, main textarea').count();
    assert(inputs >= 2, 'editor not shown');
    await p.locator('main input').first().fill('');
    sent.length = 0;
    const save = p.getByRole('button', { name: /Save|Create|Publish/ }).last();
    if (await save.count()) { await save.click(); await p.waitForTimeout(500); }
    const errs = await p.locator('.ant-form-item-explain-error').count();
    console.log(`   empty save: ${errs ? 'validation' : sent.length ? 'SENT ' + sent[0] : 'nothing'}`);
    assert(!sent.length || errs, 'empty wiki page sent');
    ignore418();
  });

  await check(t, 'closed PR page: no merge/review actions', async () => {
    await go(`/repos/${R}/pulls/5`);
    assert(!(await p.getByRole('button', { name: /Merge pull request|Squash and merge/ }).count()), 'merge button on closed PR');
    for (const tb of await p.locator('.ant-tabs-tab').allInnerTexts()) { await p.locator('.ant-tabs-tab', { hasText: tb }).first().click(); await settle(p, 600); }
  });

  await check(t, 'notifications: mark all read (blocked) handled', async () => {
    await go('/notifications');
    const b = p.getByRole('button', { name: /Mark all as read/ });
    if (await b.count()) { sent.length = 0; await b.first().click(); await p.waitForTimeout(600); console.log('   sent:', sent.join(', ') || 'nothing'); }
    ignore418();
  });

  process.exitCode = summary();
  await t.browser.close();
})().catch((e) => { console.error(e); process.exit(1); });
