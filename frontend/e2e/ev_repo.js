// 저장소 화면 이벤트. 만드는 것은 모두 e2e- 이름이고 끝에 지운다.
const { start, check, settle, summary, BASE, REPO, ORG, NAME } = require('./lib');
const assert = (c, m) => { if (!c) throw new Error(m); };
const R = REPO;
const STAMP = Date.now().toString(36);

(async () => {
  const t = await start();
  const p = t.page;
  const go = async (u) => { await p.goto(BASE + u); await settle(p); };
  const tab = (name) => p.locator('nav[aria-label="Repository"] button', { hasText: name }).first();
  const side = (name) => p.locator('aside nav button', { hasText: name }).first();
  const api = (path, method = 'GET') => p.evaluate(async ([u, m]) => {
    const x = document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))?.split('=')[1] ?? '';
    const r = await fetch('/api/gitea' + u, { method: m, headers: { 'X-XSRF-TOKEN': decodeURIComponent(x) } });
    return { s: r.status, b: r.status === 204 ? null : await r.json().catch(() => null) };
  }, [path, method]);

  await check(t, 'repo: every tab', async () => {
    await go('/repos/' + R);
    const names = await p.locator('nav[aria-label="Repository"] button').allInnerTexts();
    console.log('   tabs:', names.map((s) => s.replace(/\n/g, ' ')).join(' | '));
    for (const n of names.map((s) => s.split('\n')[0].trim())) {
      await tab(n).click(); await settle(p, 700);
      const on = await p.locator('nav[aria-label="Repository"] button[aria-current="page"]').innerText();
      assert(on.startsWith(n), `tab ${n} not active (active=${on})`);
    }
  });
  await check(t, 'code: branches/tags/commits links + folder + file', async () => {
    await go('/repos/' + R);
    await p.getByText(/\d+ Branch/).first().click(); await settle(p, 700);
    assert(p.url().includes('tab=branches'), 'branches url ' + p.url());
    await go('/repos/' + R);
    await p.getByText(/Commits?$/).first().click(); await settle(p, 700);
    assert(p.url().includes('tab=commits'), 'commits url ' + p.url());
    const first = p.locator('.ant-table-row').first();
    if (await first.count()) { await first.locator('a').first().click(); await settle(p, 700); assert(/\/commits\/[0-9a-f]+$/.test(p.url()), 'commit url ' + p.url()); }
    await go('/repos/' + R);
    await p.getByText('db', { exact: true }).first().click(); await settle(p, 700);
    console.log('   folder →', p.url().replace(BASE, ''));
    await go('/repos/' + R);
    await p.getByText('README.md', { exact: true }).first().click(); await settle(p, 700);
    console.log('   file →', p.url().replace(BASE, ''));
    await p.getByText('History').first().click(); await settle(p, 700);
    assert(p.url().includes('tab=commits') && p.url().includes('path='), 'history url ' + p.url());
  });
  await check(t, 'code: Add file → Upload files, clone URL copy', async () => {
    await go('/repos/' + R);
    await p.getByRole('button', { name: /Add file/ }).click(); await p.waitForTimeout(300);
    await p.getByRole('menuitem', { name: 'Upload files' }).click(); await settle(p);
    assert(p.url().includes('/upload'), 'upload url ' + p.url());
    await go('/repos/' + R);
    const copy = p.locator('.ant-typography-copy').first();
    if (await copy.count()) await copy.click();
  });
  await check(t, 'code: watch / star toggle and back', async () => {
    await go('/repos/' + R);
    for (const [on, off] of [[/^☆ Star|^Star/, /Unstar/], [/^Watch/, /Unwatch/]]) {
      const b = p.getByRole('button', { name: on }).first();
      if (!(await b.count())) { console.log('   skip', on); continue; }
      await b.click(); await settle(p, 700);
      const u = p.getByRole('button', { name: off }).first();
      assert(await u.count(), 'did not toggle to ' + off);
      await u.click(); await settle(p, 700);
      assert(await p.getByRole('button', { name: on }).count(), 'did not toggle back');
    }
  });

  // 이슈: 만들기 → 댓글 → 수정 → 닫기 → 다시 열기 → 지우기
  let issueNo = null;
  await check(t, 'issues: sidebar filters', async () => {
    await go(`/repos/${R}?tab=issues`);
    for (const n of ['Assigned to me', 'Created by me', 'Mentioned', 'Milestones', 'Labels', 'Issues']) { await side(n).click(); await settle(p, 600); }
    await p.getByText('Closed', { exact: true }).first().click(); await settle(p, 600);
    await p.getByText('Open', { exact: true }).first().click(); await settle(p, 600);
  });
  await check(t, 'issues: create, comment, edit, close, reopen', async () => {
    await go(`/repos/${R}?tab=issues`);
    await p.getByRole('button', { name: 'New issue' }).click(); await settle(p);
    assert(p.url().endsWith('/issues/new'), 'new url ' + p.url());
    await p.getByLabel('Title').fill(`e2e-issue-${STAMP}`);
    await p.getByLabel(/Description/).fill('created by e2e check');
    await p.getByRole('button', { name: 'Submit new issue' }).click(); await settle(p);
    const m = p.url().match(/\/issues\/(\d+)$/); assert(m, 'not on issue page: ' + p.url()); issueNo = Number(m[1]);
    await p.getByPlaceholder(/Leave a comment/).fill('e2e comment'); await p.getByRole('button', { name: 'Comment', exact: true }).click(); await settle(p);
    assert(await p.getByText('e2e comment').count(), 'comment not shown');
    await p.getByRole('button', { name: 'Edit', exact: true }).first().click();
    const title = p.locator('main input').first();
    await title.fill(`e2e-issue-${STAMP}-edited`); await p.getByRole('button', { name: 'Save' }).click(); await settle(p);
    assert(await p.getByText(`e2e-issue-${STAMP}-edited`).count(), 'title not updated');
    await p.getByRole('button', { name: 'Close issue' }).click(); await settle(p);
    assert(await p.getByRole('button', { name: 'Reopen issue' }).count(), 'not closed');
    await p.getByRole('button', { name: 'Reopen issue' }).click(); await settle(p);
    assert(await p.getByRole('button', { name: 'Close issue' }).count(), 'not reopened');
    await p.locator('button', { hasText: 'Delete' }).last().click(); await settle(p); // 댓글 지우기
    assert(!(await p.getByText('e2e comment').count()), 'comment not deleted');
  });
  await check(t, 'issues: list shows new issue, search finds it', async () => {
    await go(`/repos/${R}?tab=issues`);
    assert(await p.getByText(`e2e-issue-${STAMP}-edited`).count(), 'not in list');
    await p.getByPlaceholder('Search all issues').fill('e2e-issue'); await p.keyboard.press('Enter'); await settle(p, 700);
    assert(await p.getByText(`e2e-issue-${STAMP}-edited`).count(), 'not found by search');
  });

  // 라벨·마일스톤
  await check(t, 'labels: create, edit, filter issue list, delete', async () => {
    await go(`/repos/${R}?tab=issues`); await side('Labels').click(); await settle(p, 600);
    await p.getByRole('button', { name: 'New label' }).click(); await p.waitForTimeout(300);
    await p.locator('.ant-modal:visible').getByLabel('Name').fill(`e2e-label-${STAMP}`);
    await p.locator('.ant-modal:visible').getByRole('button', { name: 'OK' }).click(); await settle(p);
    assert(await p.getByText(`e2e-label-${STAMP}`).count(), 'label not created');
    const row = p.locator('.ant-table-row', { hasText: `e2e-label-${STAMP}` });
    await row.getByRole('button', { name: 'Edit' }).click(); await p.waitForTimeout(300);
    await p.locator('.ant-modal:visible').getByLabel('Description').fill('edited');
    await p.locator('.ant-modal:visible').getByRole('button', { name: 'OK' }).click(); await settle(p);
    assert(await row.getByText('edited').count(), 'label not edited');
    await row.getByRole('button', { name: 'Delete' }).click(); await p.waitForTimeout(300);
    await p.locator('.ant-popconfirm:visible').getByRole('button', { name: /OK|Yes/ }).click(); await settle(p);
    assert(!(await p.getByText(`e2e-label-${STAMP}`).count()), 'label not deleted');
  });
  await check(t, 'milestones: create with due date, edit keeps it, close, reopen, delete', async () => {
    await go(`/repos/${R}?tab=issues`); await side('Milestones').click(); await settle(p, 600);
    await p.getByRole('button', { name: 'New milestone' }).click(); await p.waitForTimeout(300);
    const m = p.locator('.ant-modal:visible');
    await m.getByLabel('Title').fill(`e2e-ms-${STAMP}`);
    await m.locator('.ant-picker input').click(); await m.locator('.ant-picker input').fill('2027-01-31'); await p.keyboard.press('Enter');
    await m.getByRole('button', { name: 'OK' }).click(); await settle(p);
    const row = () => p.locator('.ant-table-row', { hasText: `e2e-ms-${STAMP}` });
    assert(await row().count(), 'milestone not created');
    assert(await row().getByText('2027-01-31').count(), 'due date not saved: ' + await row().innerText());
    await row().getByRole('button', { name: 'Edit' }).click(); await p.waitForTimeout(300);
    await p.locator('.ant-modal:visible').getByLabel('Description').fill('edited');
    await p.locator('.ant-modal:visible').getByRole('button', { name: 'OK' }).click(); await settle(p);
    assert(await row().getByText('2027-01-31').count(), 'due date lost after edit');
    await row().getByRole('button', { name: 'Close', exact: true }).click(); await settle(p);
    assert(!(await row().count()), 'still in open list');
    await p.getByText('Closed', { exact: true }).last().click(); await settle(p, 600);
    await row().getByRole('button', { name: 'Reopen' }).click(); await settle(p);
    await p.locator('label', { hasText: /^Open$/ }).last().click(); await settle(p, 600);
    await row().getByRole('button', { name: 'Delete' }).click(); await p.waitForTimeout(300);
    await p.locator('.ant-popconfirm:visible').getByRole('button', { name: /OK|Yes/ }).click(); await settle(p);
    assert(!(await row().count()), 'not deleted');
  });
  // 브랜치
  await check(t, 'branches: create, search, compare link, delete', async () => {
    await go(`/repos/${R}?tab=branches`);
    await p.getByRole('button', { name: 'New branch' }).click(); await p.waitForTimeout(400);
    await p.getByPlaceholder('SR-1234-acct-inquiry').fill(`e2e-${STAMP}`); await p.waitForTimeout(200);
    await p.getByRole('button', { name: 'Create new branch' }).click(); await settle(p);
    await p.getByPlaceholder('Search branches...').fill(`e2e-${STAMP}`); await p.waitForTimeout(400);
    assert(await p.getByText(`feature/e2e-${STAMP}`).count(), 'branch not listed');
    const row = p.locator('.ant-table-row', { hasText: `feature/e2e-${STAMP}` }).first();
    const del = row.locator('button').last();
    await del.click(); await p.waitForTimeout(300);
    await p.locator('.ant-popconfirm:visible').getByRole('button', { name: 'Delete branch' }).click(); await settle(p);
    const left = await api(`/repos/${R}/branches?limit=50`);
    assert(!left.b.some((b) => b.name === `feature/e2e-${STAMP}`), 'branch still exists');
  });

  // PR
  await check(t, 'pulls: sidebar + open closed PR + PR tabs', async () => {
    await go(`/repos/${R}?tab=pulls`);
    for (const n of ['Authored by me', 'Assigned to me', 'Involves me', 'Review requests', 'Pull requests']) { await side(n).click(); await settle(p, 600); }
    await p.getByText('Closed', { exact: true }).first().click(); await settle(p, 700);
    const a = p.locator('a[href*="/pulls/"]').first();
    assert(await a.count(), 'no closed PR listed');
    await a.click(); await settle(p);
    for (const tb of await p.locator('.ant-tabs-tab').allInnerTexts()) { await p.locator('.ant-tabs-tab', { hasText: tb }).first().click(); await settle(p, 700); }
  });
  await check(t, 'pulls: new PR compare page', async () => {
    await go(`/repos/${R}/pulls/new`);
    const sels = p.locator('.ant-select');
    console.log('   selects:', await sels.count());
  });

  // Actions·Deployments·Insights·Projects·Wiki
  await check(t, 'actions: workflows list + run modal cancel', async () => {
    await go(`/repos/${R}?tab=runs`);
    const run = p.getByRole('button', { name: 'Run workflow' }).first();
    if (await run.count()) { await run.click(); await p.waitForTimeout(400); await p.keyboard.press('Escape'); await p.waitForTimeout(300); }
    else console.log('   no workflows');
  });
  await check(t, 'deployments: production env sidebar', async () => {
    await go(`/repos/${R}?tab=prod`);
    await side('production').click(); await settle(p, 600);
  });
  await check(t, 'projects + wiki open', async () => {
    await go(`/repos/${R}?tab=projects`); await go(`/repos/${R}?tab=wiki`);
  });

  // Settings: 왼쪽 메뉴 모두 열기 (저장은 하지 않음)
  await check(t, 'settings: every section', async () => {
    await go(`/repos/${R}?tab=settings`);
    const items = (await p.locator('main nav:not([aria-label="Repository"]) button').allInnerTexts()).map((s) => s.trim()).filter(Boolean);
    console.log('   settings:', items.join(' | '));
    for (const n of items) { await p.locator('main nav:not([aria-label="Repository"]) button', { hasText: n }).first().click(); await settle(p, 600); }
  });

  // 정리: 이슈 지우기(관리자 권한이 없으면 닫아 둔다)
  await check(t, 'cleanup', async () => {
    if (issueNo) {
      const d = await api(`/repos/${R}/issues/${issueNo}`, 'DELETE');
      if (d.s !== 204) { await p.evaluate(() => 0); console.log('   issue delete status', d.s, '→ closing instead'); }
    }
  });
  if (issueNo) {
    const st = await api(`/repos/${R}/issues/${issueNo}`);
    if (st.s === 200 && st.b.state === 'open') {
      await p.evaluate(async ([o, n]) => {
        const x = document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))?.split('=')[1] ?? '';
        await fetch(`/api/gitea/repos/${o}/issues/${n}`, { method: 'PATCH', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(x) }, body: JSON.stringify({ state: 'closed' }) });
      }, [R, issueNo]);
      console.log(`   issue #${issueNo} left closed`);
    }
  }
  process.exitCode = summary();
  await t.browser.close();
})().catch((e) => { console.error(e); process.exit(1); });
