import { BookOutlined } from '@ant-design/icons';
import type { ReactNode } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { SideNav, SidebarLayout, type SideItem } from '../../layout/GhNav';
import { CommandBlock, gh } from '../../theme';

/**
 * Git Guides(GitHub git-guides 자리). 이 시스템의 절차(feature → dev → main → 운영 반영 요청)에 맞춘 고정 도움말.
 * 예시 이름은 일반 이름만 쓴다(특정 프로젝트 이름·접속 정보를 넣지 않는다).
 */
interface Section { h: string; body?: ReactNode; cmd?: string[] }
interface Guide { slug: string; group: string; title: string; summary: string; sections: Section[] }

const C = ({ children }: { children: ReactNode }) => (
  <code style={{ fontFamily: gh.mono, fontSize: '85%', background: 'rgba(129,139,152,0.12)', padding: '0.2em 0.4em', borderRadius: 6 }}>{children}</code>
);

const tableStyle = { borderCollapse: 'collapse', width: '100%', fontSize: 14 } as const;
const tdStyle = { border: `1px solid ${gh.border}`, padding: '6px 12px', verticalAlign: 'top' } as const;
const thStyle = { ...tdStyle, background: gh.subtle, textAlign: 'left', fontWeight: 600 } as const;
const ulStyle = { margin: 0, paddingLeft: 20, lineHeight: 1.7 } as const;

const GUIDES: Guide[] = [
  {
    slug: 'install-git', group: 'Get started', title: 'Install Git',
    summary: 'Your PC only needs Git. Builds, DB checks and deployments run on the server.',
    sections: [
      { h: 'Install', body: <>Install Git for your OS from git-scm.com. You don't need a database client or any DB tools to push changes — the server applies them for you.</> },
      { h: 'Tell Git who you are', body: <>Use the same name and email as your account here, so your commits are linked to you.</>,
        cmd: ['git config --global user.name "Your Name"', 'git config --global user.email "you@example.com"'] },
      { h: 'Sign in for push', body: <>When Git asks for a password, use your account password or an access token from <Link to="/settings">Settings</Link>. Never put passwords or DB connection details in files you commit.</> },
    ],
  },
  {
    slug: 'git-clone', group: 'Get started', title: 'git clone',
    summary: 'Copy a repository to your PC.',
    sections: [
      { h: 'Find the clone URL', body: <>Open the repository, then copy the URL from <b>About</b> on the <b>Code</b> tab.</> },
      { h: 'Clone and start from dev', body: <><C>dev</C> is where team work comes together. Start your work from it.</>,
        cmd: ['git clone <clone URL>', 'cd <repository>', 'git switch dev'] },
    ],
  },
  {
    slug: 'git-branch', group: 'Everyday work', title: 'git branch',
    summary: 'One task, one branch. Never commit directly to dev or main.',
    sections: [
      { h: 'Branch names', body: (
        <table style={tableStyle}>
          <tbody>
            {[
              ['feature/<issue>-<short-name>', 'Normal work. Branch from dev, open a pull request into dev.'],
              ['hotfix/<issue>-<short-name>', 'Urgent production fix. Branch from main, open a pull request into main, then into dev too.'],
              ['dev', 'Team integration. Protected: pull requests only.'],
              ['main', 'What goes to production. Protected: pull requests only.'],
              ['v<version> tags', 'Created only by the server when a production release request is approved.'],
            ].map(([a, b]) => <tr key={a}><td style={tdStyle}><C>{a}</C></td><td style={tdStyle}>{b}</td></tr>)}
          </tbody>
        </table>
      ) },
      { h: 'Create your branch', cmd: ['git fetch origin', 'git switch -c feature/2481-order-status origin/dev'] },
      { h: 'Lock the DB objects first', body: <>Before you change a table, trigger or synonym, take an object lock in <Link to="/ext/dbconfig/locks">Object locks</Link>. A push that changes an unlocked table fails the check.</> },
    ],
  },
  {
    slug: 'db-changes', group: 'Everyday work', title: 'Where DB changes go',
    summary: 'Change files in the repository, never the database directly.',
    sections: [
      { h: 'File layout', body: (
        <table style={tableStyle}>
          <tbody>
            {[
              ['Procedures, functions, packages, views, triggers', 'db/objects/<BASE>/<type>/<name>.sql', 'CREATE OR REPLACE, one object per file'],
              ['Tables, columns, indexes, sequences, data', 'db/changes/V<14-digit time>__<desc>.sql + U<same time>__<desc>.sql', 'U undoes V'],
              ['Changes that lose data', 'db/changes/V…__risk_<desc>.sql', 'needs DBA approval'],
              ['Reference data (codes, menus)', 'db/seed/R__<desc>.sql', 'MERGE, safe to run twice'],
              ['Smoke tests', 'db/tests/<BASE>/<object>.sql', 'run in your personal schema, then rolled back'],
            ].map(([a, b, c]) => <tr key={a}><td style={tdStyle}>{a}</td><td style={tdStyle}><C>{b}</C></td><td style={{ ...tdStyle, color: gh.muted }}>{c}</td></tr>)}
          </tbody>
        </table>
      ) },
      { h: 'Rules', body: (
        <ul style={ulStyle}>
          <li>Write schema names as the base schema name (e.g. <C>MYAPP.</C>), not your personal schema.</li>
          <li>Don't run <C>CREATE OR REPLACE</C> on the base or shared work schema from a SQL tool. The daily drift check finds it and opens a pull request to absorb it.</li>
          <li>No <C>COMMIT</C> inside procedures, no <C>UPDATE</C>/<C>DELETE</C> without <C>WHERE</C>, no <C>INSERT</C> without a column list.</li>
          <li>To drop or change a column, use <b>Request column change</b> instead of writing the V file yourself.</li>
        </ul>
      ) },
    ],
  },
  {
    slug: 'git-commit', group: 'Everyday work', title: 'git add & git commit',
    summary: 'Save a snapshot of your changes.',
    sections: [
      { h: 'See what changed', cmd: ['git status', 'git diff'] },
      { h: 'Stage and commit', body: <>Start the message with the issue number so the pull request and issue link up.</>,
        cmd: ['git add db/objects db/changes db/tests', 'git commit -m "#2481 Add order status column"'] },
    ],
  },
  {
    slug: 'git-push', group: 'Everyday work', title: 'git push',
    summary: 'Upload your branch. The server then checks it against your personal schema.',
    sections: [
      { h: 'Push your branch', cmd: ['git push -u origin feature/2481-order-status'] },
      { h: 'What happens next', body: (
        <ul style={ulStyle}>
          <li>The <C>db-me</C> workflow runs on the server for you.</li>
          <li>Changed code objects are applied to your <b>personal schema</b>; everything else in it still points to the shared work schema.</li>
          <li>Compatible table changes are applied to the <b>shared work schema</b>. Breaking ones (NOT NULL without default, MODIFY, rename, <C>__risk_</C>) are held until merge.</li>
          <li>Smoke tests in <C>db/tests</C> run and are rolled back.</li>
        </ul>
      ) },
      { h: 'Check the result', body: <>Open the repository → <b>Actions</b> → <C>db-me</C>. If it failed, fix the files and push again. Then test with your personal schema account in your SQL tool or local web app.</> },
    ],
  },
  {
    slug: 'git-pull', group: 'Everyday work', title: 'git pull',
    summary: 'Bring other people\u2019s merged work into your branch.',
    sections: [
      { h: 'Merge the latest dev', cmd: ['git fetch origin', 'git merge origin/dev', 'git push'] },
      { h: 'Merge conflicts', body: <>Git marks the conflicting lines with <C>{'<<<<<<<'}</C> and <C>{'>>>>>>>'}</C>. Keep the right version, remove the markers, then <C>git add</C> and <C>git commit</C>. After you push, <C>db-me</C> brings your personal schema up to date and drops overrides that now match the shared schema.</> },
    ],
  },
  {
    slug: 'pull-requests', group: 'Review and release', title: 'Pull requests',
    summary: 'Ask for your branch to be merged into dev.',
    sections: [
      { h: 'Open a pull request', body: <>Repository → <b>Pull requests</b> → <b>New pull request</b>, base <C>dev</C>, compare your branch. The <C>db-pr</C> check runs on the CI schema and posts its findings as a comment.</> },
      { h: 'Review', body: (
        <ul style={ulStyle}>
          <li>One approval plus the code owner is required. Changes to <C>db/admin</C>, <C>db/config</C> or <C>__risk_</C> files need DBA approval.</li>
          <li>Pushing new commits dismisses existing approvals.</li>
          <li>Use <b>Squash and merge</b>: one task becomes one commit on dev.</li>
        </ul>
      ) },
      { h: 'After merge', body: <><C>db-deploy-dev</C> applies the change to the base schema and the shared work schema, and releases your object locks.</> },
    ],
  },
  {
    slug: 'production-release', group: 'Review and release', title: 'Production release',
    summary: 'Release main to production with a second person\u2019s approval.',
    sections: [
      { h: 'Steps', body: (
        <ol style={ulStyle}>
          <li>Open a pull request from <C>dev</C> to <C>main</C> and merge it.</li>
          <li>Repository → <b>Deployments</b> → <b>Request release</b>: enter tag <C>v&lt;version&gt;</C> and notes. The current main commit is pinned.</li>
          <li>Someone else in the <C>release</C> or <C>admins</C> team approves it. You can't approve your own request.</li>
          <li>The server creates the tag on the pinned commit, and <C>db-deploy-prod</C> starts.</li>
        </ol>
      ) },
      { h: 'Hotfix', body: <>Branch from main, open a pull request into main, release as above — then open the same fix as a pull request into dev, or the next release will bring the bug back.</>,
        cmd: ['git fetch origin', 'git switch -c hotfix/2490-rounding origin/main', 'git push -u origin hotfix/2490-rounding'] },
    ],
  },
  {
    slug: 'troubleshooting', group: 'Help', title: 'Troubleshooting',
    summary: 'Common check failures and how to fix them.',
    sections: [
      { h: 'Check messages', body: (
        <table style={tableStyle}>
          <thead><tr><th style={thStyle}>Message</th><th style={thStyle}>Fix</th></tr></thead>
          <tbody>
            {[
              ['Dangerous statement: commit', 'Remove it. If you really need it, add -- @lint-allow commit: <reason> (reviewers will see it).'],
              ['Object lock required', 'Take the lock in Object locks, then push again.'],
              ['Not applied to the shared work schema (applied at merge)', 'A breaking table change. Check the db-pr result on the pull request and tell your team before merging. Prefer nullable columns or defaults.'],
              ['insert-columns', 'Write the column list in INSERT.'],
              ['Missing undo script', 'Add U<same time>__<desc>.sql.'],
              ['Test failed', 'Fix the logic and push again.'],
              ['Tag push rejected', 'Tags are created only by approved release requests. Use Deployments → Request release.'],
            ].map(([a, b]) => <tr key={a}><td style={tdStyle}>{a}</td><td style={tdStyle}>{b}</td></tr>)}
          </tbody>
        </table>
      ) },
      { h: 'Start over in your personal schema', body: <>Repository → <b>Actions</b> → <C>db-me</C> → <b>Run workflow</b> with <C>action=clean</C> removes all your overrides.</> },
    ],
  },
];

export default function GitGuidesPage() {
  const { slug } = useParams();
  const nav = useNavigate();
  const guide = GUIDES.find((g) => g.slug === slug);

  const items: SideItem[] = [{ key: '', label: 'Overview', icon: <BookOutlined /> }];
  let last = '';
  for (const g of GUIDES) {
    if (g.group !== last) { items.push({ group: g.group }); last = g.group; }
    items.push({ key: g.slug, label: g.title });
  }

  return (
    <SidebarLayout side={<SideNav title="Git Guides" items={items} active={guide?.slug ?? ''} onSelect={(k) => nav(k ? `/guides/${k}` : '/guides')} />}>
      {guide ? <GuideView g={guide} /> : <Overview />}
    </SidebarLayout>
  );
}

function Overview() {
  const groups = [...new Set(GUIDES.map((g) => g.group))];
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <div>
        <h1 style={{ fontSize: 32, fontWeight: 600, margin: '0 0 8px' }}>Git Guides</h1>
        <div style={{ color: gh.muted, fontSize: 16 }}>
          How code and DB changes move from your PC to production: feature branch → dev → main → approved release.
        </div>
      </div>
      {groups.map((grp) => (
        <section key={grp}>
          <h2 style={{ fontSize: 16, fontWeight: 600, margin: '0 0 12px' }}>{grp}</h2>
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(240px, 1fr))', gap: 12 }}>
            {GUIDES.filter((g) => g.group === grp).map((g) => (
              <Link key={g.slug} to={`/guides/${g.slug}`} style={{ display: 'block', border: `1px solid ${gh.border}`, borderRadius: 6, padding: 16, color: gh.fg, background: '#fff' }}>
                <div style={{ fontWeight: 600, color: gh.accent, marginBottom: 4 }}>{g.title}</div>
                <div style={{ fontSize: 14, color: gh.muted }}>{g.summary}</div>
              </Link>
            ))}
          </div>
        </section>
      ))}
    </div>
  );
}

function GuideView({ g }: { g: Guide }) {
  const i = GUIDES.indexOf(g);
  const prev = GUIDES[i - 1];
  const next = GUIDES[i + 1];
  return (
    <article style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <header style={{ borderBottom: `1px solid ${gh.border}`, paddingBottom: 16 }}>
        <div style={{ color: gh.muted, fontSize: 12, marginBottom: 4 }}><Link to="/guides">Git Guides</Link> / {g.group}</div>
        <h1 style={{ fontSize: 32, fontWeight: 600, margin: '0 0 8px' }}>{g.title}</h1>
        <div style={{ color: gh.muted, fontSize: 16 }}>{g.summary}</div>
      </header>
      {g.sections.map((s) => (
        <section key={s.h} style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          <h2 style={{ fontSize: 20, fontWeight: 600, margin: 0 }}>{s.h}</h2>
          {s.body && <div style={{ fontSize: 14, lineHeight: 1.6 }}>{s.body}</div>}
          {s.cmd && <CommandBlock lines={s.cmd} />}
        </section>
      ))}
      <nav style={{ display: 'flex', justifyContent: 'space-between', borderTop: `1px solid ${gh.border}`, paddingTop: 16 }}>
        {prev ? <Link to={`/guides/${prev.slug}`}>← {prev.title}</Link> : <span />}
        {next ? <Link to={`/guides/${next.slug}`}>{next.title} →</Link> : <span />}
      </nav>
    </article>
  );
}
