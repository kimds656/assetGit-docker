// 1차: 모든 화면을 열어 오류를 모은다. 저장소는 첫 번째 것을 쓴다.
const { start, check, settle, summary, BASE } = require('./lib');

(async () => {
  const t = await start();
  const repos = await t.page.evaluate(async () => (await (await fetch('/api/repos?page=1&limit=50')).json()));
  const list = repos.items || [];
  console.log('repos:', list.map((r) => r.full_name).join(', '));
  const repo = list[0]?.full_name;
  const orgs = await t.page.evaluate(async () => (await (await fetch('/api/gitea/user/orgs')).json()));
  const org = orgs[0]?.username;
  console.log('org:', org);

  const pages = [
    ['Home', '/'], ['Repositories', '/repos'], ['All issues', '/issues'], ['All pull requests', '/pulls'],
    ['PR review requests', '/pulls?filter=review_requested'], ['Organizations', '/orgs'], ['Notifications', '/notifications'],
    ['My settings', '/settings'], ['Git Guides', '/guides'], ['Guide git-push', '/guides/git-push'],
    ['Object locks', '/ext/dbconfig/locks'], ['New repository', '/repos/new'],
    ['Admin systems', '/admin/systems'], ['Admin users', '/admin/users'], ['Admin orgs', '/admin/orgs'],
    ['Admin DB environments', '/admin/db-environments'], ['Admin DB connections', '/admin/db-connections'],
    ['Admin Gitea server', '/admin/gitea-server'], ['Admin site', '/admin/site'],
  ];
  if (org) pages.push(['Org page', `/orgs/${org}`]);
  if (repo) {
    for (const tab of ['code', 'issues', 'pulls', 'runs', 'projects', 'wiki', 'prod', 'activity', 'settings', 'commits', 'branches', 'releases']) {
      pages.push([`Repo ${tab}`, `/repos/${repo}?tab=${tab}`]);
    }
    pages.push(['Repo new PR', `/repos/${repo}/pulls/new`], ['Repo upload', `/repos/${repo}/upload`]);
  }
  for (const [name, url] of pages) {
    await check(t, name, async (p) => { await p.goto(BASE + url); await settle(p); });
  }
  summary();
  await t.browser.close();
})().catch((e) => { console.error(e); process.exit(1); });
