// 전역 머리글·서랍·Home·목록·Git Guides 이벤트
const { start, check, settle, summary, BASE, REPO, ORG, NAME } = require('./lib');
const assert = (c, m) => { if (!c) throw new Error(m); };

(async () => {
  const t = await start();
  const p = t.page;
  const go = async (u) => { await p.goto(BASE + u); await settle(p); };

  await check(t, 'header: logo goes home', async () => {
    await go('/repos'); await p.getByLabel('assetGit home').click(); await settle(p);
    assert(new URL(p.url()).pathname === '/', 'not home: ' + p.url());
  });
  await check(t, 'header: "/" focuses search, Enter searches repos', async () => {
    await go('/'); await p.keyboard.press('/');
    const focused = await p.evaluate(() => document.activeElement?.getAttribute('placeholder'));
    assert(/search/i.test(focused || ''), 'focus not on search: ' + focused);
    await p.keyboard.type(NAME); await p.keyboard.press('Enter'); await settle(p);
    assert(p.url().includes('/repos?q=' + NAME), 'url ' + p.url());
    assert(await p.getByText(REPO).first().isVisible(), 'repo not listed');
  });
  await check(t, 'header: + menu items', async () => {
    await go('/');
    await p.getByRole('button', { name: /create new|\+/i }).first().click().catch(async () => { await p.locator('header').getByText('+').first().click(); });
    await p.waitForTimeout(400);
    const items = await p.locator('.ant-dropdown:visible .ant-dropdown-menu-item').allInnerTexts();
    assert(items.length > 0, 'no items');
    console.log('   + items:', items.join(' | '));
    await p.getByRole('menuitem', { name: 'New repository' }).click(); await settle(p);
    assert(p.url().endsWith('/repos/new'), 'url ' + p.url());
  });
  await check(t, 'header: issues / pulls icons', async () => {
    await go('/');
    await p.locator('header a[href="/issues"], header [aria-label*="ssues"]').first().click(); await settle(p);
    assert(new URL(p.url()).pathname === '/issues', 'issues url ' + p.url());
    await p.locator('header a[href="/pulls"], header [aria-label*="ull"]').first().click(); await settle(p);
    assert(new URL(p.url()).pathname === '/pulls', 'pulls url ' + p.url());
  });
  await check(t, 'header: avatar menu → Settings', async () => {
    await go('/');
    await p.locator('header [aria-label^="Account menu"]').click(); await p.waitForTimeout(400);
    const items = await p.locator('.ant-dropdown:visible .ant-dropdown-menu-item').allInnerTexts();
    console.log('   avatar items:', items.map((s) => s.replace(/\n/g, ' ')).join(' | '));
    await p.getByRole('menuitem', { name: 'Settings' }).click(); await settle(p);
    assert(new URL(p.url()).pathname === '/settings', 'url ' + p.url());
  });
  await check(t, 'header: system select', async () => {
    await go('/');
    const sel = p.locator('header .ant-select').first();
    await sel.click(); await p.waitForTimeout(300);
    const opts = await p.locator('.ant-select-dropdown:visible .ant-select-item-option').allInnerTexts();
    console.log('   systems:', opts.join(' | '));
    if (opts.length) { await p.locator('.ant-select-dropdown:visible .ant-select-item-option').first().click(); await settle(p); }
    else await p.keyboard.press('Escape');
  });
  // 서랍: 모든 항목을 차례로 눌러 본다
  await go('/');
  await p.locator('header button').first().click(); await p.waitForTimeout(500);
  const drawerItems = await p.locator('.ant-drawer:visible nav button').allInnerTexts();
  console.log('   drawer:', drawerItems.map((s) => s.replace(/\n/g, ' ')).join(' | '));
  await p.keyboard.press('Escape');
  for (const label of drawerItems.map((s) => s.split('\n')[0].trim()).filter(Boolean)) {
    await check(t, `drawer: ${label}`, async () => {
      await go('/'); await p.locator('header button').first().click(); await p.waitForTimeout(500);
      await p.locator('.ant-drawer:visible nav button', { hasText: label }).first().click(); await settle(p, 900);
      assert(await p.locator('.ant-drawer-open').count() === 0, 'drawer stayed open');
      console.log(`   ${label} → ${new URL(p.url()).pathname}${new URL(p.url()).search}`);
    });
  }

  // Home
  await check(t, 'home: sections render', async () => {
    await p.evaluate(() => localStorage.removeItem('assetgit.home.getting-started-hidden'));
    await go('/');
    for (const s of ['Top repositories', 'Getting started', 'Review requests', 'Your pull requests', 'Assigned issues', 'Latest notices'])
      assert(await p.getByText(s, { exact: true }).first().isVisible(), 'missing ' + s);
  });
  await check(t, 'home: repo filter', async () => {
    await go('/');
    await p.getByPlaceholder('Find a repository…').first().fill('zzz-none'); await p.waitForTimeout(300);
    assert(await p.locator(`aside a[href="/repos/${REPO}"]`).count() === 0, 'filter did not hide');
    await p.getByPlaceholder('Find a repository…').first().fill('samp'); await p.waitForTimeout(300);
    await p.locator(`aside a[href="/repos/${REPO}"]`).click(); await settle(p);
    assert(p.url().endsWith('/repos/' + REPO), 'url ' + p.url());
  });
  await check(t, 'home: guide links + View all', async () => {
    await go('/');
    await p.getByText('Read the guide →').first().click(); await settle(p);
    assert(p.url().includes('/guides/git-clone'), 'url ' + p.url());
    await go('/');
    await p.getByText('View all').first().click(); await settle(p);
    assert(p.url().includes('/pulls?filter=review_requested'), 'url ' + p.url());
  });
  await check(t, 'home: dismiss getting started persists', async () => {
    await go('/');
    await p.getByLabel('Dismiss').click(); await p.waitForTimeout(300);
    assert(!(await p.getByText('Getting started', { exact: true }).isVisible().catch(() => false)), 'still visible');
    await go('/');
    assert(!(await p.getByText('Getting started', { exact: true }).isVisible().catch(() => false)), 'reappeared after reload');
    await p.evaluate(() => localStorage.removeItem('assetgit.home.getting-started-hidden'));
  });

  // 내 이슈·PR
  await check(t, 'pulls: sidebar filters + state', async () => {
    await go('/pulls');
    for (const f of ['Assigned', 'Mentioned', 'Review requests', 'Created']) {
      await p.locator('aside nav button', { hasText: f }).click(); await settle(p, 600);
    }
    assert(p.url().includes('filter=created'), 'url ' + p.url());
    await p.getByText('Closed', { exact: true }).first().click(); await settle(p, 600);
    assert(p.url().includes('state=closed'), 'state url ' + p.url());
    console.log('   closed PRs listed:', await p.locator('section a[href*="/pulls/"]').count());
  });
  await check(t, 'pulls: open a PR from list', async () => {
    await go('/pulls?filter=created&state=closed');
    const a = p.locator('section a[href*="/pulls/"]').first();
    if (await a.count()) { await a.click(); await settle(p); assert(/\/pulls\/\d+$/.test(p.url()), 'url ' + p.url()); }
    else console.log('   (none created by me)');
  });
  await check(t, 'issues: search', async () => {
    await go('/issues');
    await p.getByPlaceholder(/Search all issues/).fill('anything'); await p.keyboard.press('Enter'); await settle(p, 600);
    assert(p.url().includes('q=anything'), 'url ' + p.url());
  });

  // 저장소 목록
  await check(t, 'repos: search + open', async () => {
    await go('/repos');
    await p.getByPlaceholder('Find a repository…').fill(NAME); await p.keyboard.press('Enter'); await settle(p);
    await p.getByRole('link', { name: REPO }).first().click(); await settle(p);
    assert(p.url().endsWith('/repos/' + REPO), 'url ' + p.url());
  });

  // Git Guides
  await check(t, 'guides: sidebar, cards, prev/next, copy', async () => {
    await go('/guides');
    await p.locator('main a[href="/guides/git-push"], a[href="/guides/git-push"]').first().click(); await settle(p, 400);
    assert(p.url().endsWith('/guides/git-push'), 'card url ' + p.url());
    await p.getByText('git pull →').click(); await settle(p, 400);
    assert(p.url().endsWith('/guides/git-pull'), 'next url ' + p.url());
    await p.locator('aside nav button', { hasText: 'Troubleshooting' }).click(); await settle(p, 400);
    assert(p.url().endsWith('/guides/troubleshooting'), 'side url ' + p.url());
    await p.locator('aside nav button', { hasText: 'Overview' }).click(); await settle(p, 400);
    assert(new URL(p.url()).pathname === '/guides', 'overview url ' + p.url());
    await go('/guides/git-clone');
    await p.getByRole('button', { name: 'Copy' }).first().click();
  });
  await check(t, 'guides: unknown slug shows overview', async () => {
    await go('/guides/nope');
    assert(await p.getByText('Git Guides', { exact: true }).first().isVisible(), 'no overview');
  });

  // 알림·내 설정·조직
  await check(t, 'notifications: tabs', async () => {
    await go('/notifications');
    for (const tab of await p.locator('.ant-tabs-tab').allInnerTexts()) { await p.locator('.ant-tabs-tab', { hasText: tab }).click(); await settle(p, 500); }
  });
  await check(t, 'settings: menu sections', async () => {
    await go('/settings');
    const items = await p.locator('.ant-menu-item, aside nav button, .ant-tabs-tab').allInnerTexts();
    console.log('   settings items:', items.join(' | '));
    for (const it of items) { await p.locator('.ant-menu-item, aside nav button, .ant-tabs-tab', { hasText: it }).first().click(); await settle(p, 500); }
  });
  await check(t, 'orgs: list → org → tabs', async () => {
    await go('/orgs');
    await p.locator('.ant-table-row', { hasText: ORG }).first().click(); await settle(p);
    assert(p.url().includes('/orgs/' + ORG), 'url ' + p.url());
    for (const tab of await p.locator('.ant-tabs-tab').allInnerTexts()) { await p.locator('.ant-tabs-tab', { hasText: tab }).click(); await settle(p, 500); }
  });
  await check(t, 'object locks: page + new lock modal cancel', async () => {
    await go('/ext/dbconfig/locks');
    const b = p.getByRole('button', { name: /lock/i }).first();
    if (await b.count()) { await b.click(); await p.waitForTimeout(400); await p.keyboard.press('Escape'); }
  });

  process.exitCode = summary();
  await t.browser.close();
})().catch((e) => { console.error(e); process.exit(1); });
