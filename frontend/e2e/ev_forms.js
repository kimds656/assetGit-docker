// 관리·조직·설정 화면: 창을 여는 단추를 모두 눌러 → 빈 칸으로 확인(입력 검사) → 취소.
// 쓰기 요청(POST/PUT/PATCH/DELETE)은 모두 막는다: 막힌 요청이 생기면 "빈 칸인데 서버로 보냄"으로 기록한다.
const { start, check, settle, summary, BASE, REPO, ORG, NAME } = require('./lib');
const R = REPO;

(async () => {
  const t = await start();
  const p = t.page;
  const blocked = [];
  await p.route('**/api/**', (route) => {
    const m = route.request().method();
    if (m === 'GET' || route.request().url().includes('/api/gitea/markdown')) return route.continue();
    blocked.push(`${m} ${route.request().url().replace(BASE, '')}`);
    return route.fulfill({ status: 418, contentType: 'application/json', body: JSON.stringify({ code: 'E2E_BLOCKED', message: 'blocked by e2e' }) });
  });
  const go = async (u) => { await p.goto(BASE + u); await settle(p); };
  const OPEN = /^(New|Add|Create|Edit|Request|Invite|Register|Change|Rename|Transfer|Draft|Upload|\+|Generate|Set up|Configure|Run workflow)/i;
  const SKIP = /Sign out|Delete|Remove|Archive|Revoke|Disable|Enable|Approve|Reject|Merge|Close|Reopen|Apply|Sync|Finish|Test|Cancel/i;

  async function explore(name, url, before) {
    await check(t, name, async () => {
      await go(url);
      if (before) await before();
      const labels = [...new Set((await p.locator('main button:visible').allInnerTexts()).map((s) => s.trim()).filter((s) => s && OPEN.test(s) && !SKIP.test(s)))];
      const done = [];
      for (const label of labels) {
        blocked.length = 0;
        const b = p.locator('main button:visible', { hasText: label }).first();
        if (!(await b.count())) continue;
        await b.click().catch(() => {}); await p.waitForTimeout(500);
        const modal = p.locator('.ant-modal-wrap:visible .ant-modal, .ant-drawer-open .ant-drawer-content').last();
        if (await modal.count()) {
          const ok = modal.getByRole('button', { name: /^(OK|Save|Create|Add|Submit|Request|Invite|Generate|Register|Change|Rename|Transfer)/ }).last();
          let note = 'opened';
          if (await ok.count()) {
            await ok.click().catch(() => {}); await p.waitForTimeout(500);
            const errs = await modal.locator('.ant-form-item-explain-error').count();
            note = errs ? `validation(${errs})` : 'no-validation';
            if (blocked.length) note += ` SENT-EMPTY: ${blocked.join(', ')}`;
          }
          const cancel = modal.getByRole('button', { name: /^Cancel$/ }).first();
          if (await cancel.count()) await cancel.click(); else await p.keyboard.press('Escape');
          await p.waitForTimeout(400);
          done.push(`${label}: ${note}`);
        } else {
          done.push(`${label}: ${blocked.length ? 'SENT ' + blocked.join(', ') : 'navigated/' + new URL(p.url()).pathname + new URL(p.url()).search}`);
          await go(url); if (before) await before();
        }
      }
      console.log(`   ${name}:\n     ${done.join('\n     ') || '(no create/edit buttons)'}`);
      const bad = done.filter((d) => /SENT/.test(d) && !/^Edit:/.test(d)); // 수정 창은 기존 값이 채워져 있어 저장이 나가는 게 정상
      if (bad.length) throw new Error('sent without input: ' + bad.join(' ; '));
      t.log.splice(0, t.log.length, ...t.log.filter((l) => !/418|teapot|E2E_BLOCKED/.test(l))); // 시험이 막은 요청
    });
  }

  for (const [n, u] of [['admin users', '/admin/users'], ['admin orgs', '/admin/orgs'], ['admin DB environments', '/admin/db-environments'],
    ['admin DB connections', '/admin/db-connections'], ['admin Gitea server', '/admin/gitea-server'], ['admin site', '/admin/site'],
    ['org page', '/orgs/' + ORG], ['object locks', '/ext/dbconfig/locks'], ['wiki', `/repos/${R}?tab=wiki`], ['projects', `/repos/${R}?tab=projects`],
    ['releases', `/repos/${R}?tab=releases`], ['new PR', `/repos/${R}/pulls/new`]]) {
    await explore(n, u);
  }
  // 내 설정·조직 탭·저장소 설정 메뉴: 메뉴마다
  const sub = async (n, url, sel) => {
    await go(url);
    const items = (await p.locator(sel).allInnerTexts()).map((s) => s.trim()).filter(Boolean);
    for (const it of items) await explore(`${n} › ${it}`, url, async () => { await p.locator(sel, { hasText: it }).first().click(); await settle(p, 600); });
  };
  await sub('my settings', '/settings', '.ant-menu-item, .ant-tabs-tab');
  await sub('org', '/orgs/' + ORG, '.ant-tabs-tab');
  await sub('repo settings', `/repos/${R}?tab=settings`, 'main nav:not([aria-label="Repository"]) button');

  process.exitCode = summary();
  await t.browser.close();
})().catch((e) => { console.error(e); process.exit(1); });
