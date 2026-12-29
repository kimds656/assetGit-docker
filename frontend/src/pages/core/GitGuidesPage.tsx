import { BookOutlined, SearchOutlined } from '@ant-design/icons';
import { Input } from 'antd';
import { Fragment, useEffect, useMemo, type ReactNode } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { SideNav, SidebarLayout, type SideItem } from '../../layout/GhNav';
import { CommandBlock, gh } from '../../theme';
import { setPageTitles } from '../../layout/pageTitles';
import { ArchDiagram, ArchLegend, FLOW_TEXT, FlowSteps, PARTS_TEXT } from './ArchDiagram';
import { anchorOf, searchGuides, termsOf, type SearchHit } from './guideSearch';

/**
 * Git Guides(GitHub git-guides 자리). 이 시스템의 절차(feature → dev → main → 운영 반영 요청)에 맞춘 고정 도움말.
 * 예시 이름은 일반 이름만 쓴다(특정 프로젝트 이름·접속 정보를 넣지 않는다).
 */
interface Section { h: string; body?: ReactNode; cmd?: string[] }
interface Guide { slug: string; group: string; title: string; summary: string; keywords?: string; sections: Section[] }

const C = ({ children }: { children: ReactNode }) => (
  <code style={{ fontFamily: gh.mono, fontSize: '85%', background: 'rgba(129,139,152,0.12)', padding: '0.2em 0.4em', borderRadius: 6 }}>{children}</code>
);

const tableStyle = { borderCollapse: 'collapse', width: '100%', fontSize: 14 } as const;
const tdStyle = { border: `1px solid ${gh.border}`, padding: '6px 12px', verticalAlign: 'top' } as const;
const thStyle = { ...tdStyle, background: gh.subtle, textAlign: 'left', fontWeight: 600 } as const;
const ulStyle = { margin: 0, paddingLeft: 20, lineHeight: 1.7 } as const;

const Steps = ({ children }: { children: ReactNode }) => <ol style={ulStyle}>{children}</ol>;
const rows = (r: ReactNode[][], head?: string[]) => (
  <table style={tableStyle}>
    {head && <thead><tr>{head.map((h) => <th key={h} style={thStyle}>{h}</th>)}</tr></thead>}
    <tbody>{r.map((cells, i) => <tr key={i}>{cells.map((c, j) => <td key={j} style={j === 0 ? { ...tdStyle, whiteSpace: 'nowrap', fontWeight: 500 } : tdStyle}>{c}</td>)}</tr>)}</tbody>
  </table>
);

/** 처음 보는 사람용: 전체 구성 · 메뉴 · 관리자 설정 순서 · 개발자 첫날 */
const START: Guide[] = [
  {
    slug: 'how-it-works', group: 'Start here', title: 'How assetGit works',
    summary: 'The big picture: the parts, how one change travels to production, and which schema each step touches.',
    keywords: `구성도 아키텍처 전체 구조 흐름 그림 형상관리 개요 architecture diagram overview flow ${FLOW_TEXT} ${PARTS_TEXT}`,
    sections: [
      { h: 'The picture', body: <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}><ArchDiagram /><ArchLegend /></div> },
      { h: 'The five parts', body: rows([
        ['① Developer PC', 'Git and your SQL tool. Nothing else to install.', 'Write SQL files, commit, push. Test in your personal schema.'],
        ['② Gitea', 'The Git server. One organization per target system.', 'Repositories, branches, pull requests, reviews, workflow results.'],
        ['③ assetGit portal', 'This site. It sits in front of Gitea and manages it.', 'Find your work, take object locks, manage systems, users and DB connections, approve releases.'],
        ['④ Runners', 'Workers on the server that run the workflows.', 'Nothing — they start by themselves on push, pull request and merge.'],
        ['⑤ Target database', 'The project database (Tibero, Oracle, PostgreSQL …), split into schemas by purpose.', 'Only your personal schema is yours to test in.'],
      ], ['Part', 'What it is', 'What you do there']) },
      { h: 'One change, start to finish', body: <FlowSteps /> },
      { h: 'Which schema is which', body: <>
        {rows([
          ['Personal', <><C>{'<org>_<ID>'}</C> — db-me, for you only</>, 'Every push to your branch'],
          ['Shared work (WORK)', 'db-me (safe table changes), db-deploy-dev', 'Push, merge into dev'],
          ['CI', 'db-pr', 'Every pull request'],
          ['Base (DEV)', 'db-deploy-dev', 'Merge into dev'],
          ['Production (PROD)', 'deploy-prod', 'Approved release only'],
        ], ['Schema', 'Changed by', 'When'])}
        <p style={{ margin: '8px 0 0' }}>Nobody runs DDL on the shared, base or production schema by hand. A daily drift check finds hand-made changes and opens a pull request to absorb them.</p>
      </> },
      { h: 'Words used here', body: (
        <ul style={ulStyle}>
          <li><b>Target system</b> — a project managed here. It owns one Gitea organization, its teams, repositories and DB schemas.</li>
          <li><b>Team</b> — <C>developers</C> push and open pull requests, <C>db-approvers</C> approve DB changes, <C>dba</C> approves admin and risky scripts, <C>release</C> approves production releases, <C>admins</C> manage everything.</li>
          <li><b>Object lock</b> — "I am changing this table". Others can't push changes to it until your pull request is merged.</li>
          <li><b>Workflow</b> — an automatic job (db-me, db-pr, db-deploy-dev, db-admin, deploy-prod) run by a runner. Results are in the repository's <b>Actions</b> tab.</li>
          <li><b>Actions secrets</b> — DB connection details handed to workflows. Kept encrypted; never in files.</li>
        </ul>
      ) },
    ],
  },
  {
    slug: 'menus', group: 'Start here', title: 'Menus at a glance',
    summary: 'What each menu on the left, in the header and inside a repository is for.',
    keywords: '메뉴 화면 기능 설명 좌측 메뉴 헤더 관리자 저장소 탭 menu screen',
    sections: [
      { h: 'Left menu — everyone', body: rows([
        [<Link to="/">Home</Link>, 'Your dashboard: repositories, recent activity and shortcuts.'],
        [<Link to="/issues">All issues</Link>, 'Issues from every repository you can see — created by you, assigned to you, or mentioning you.'],
        [<Link to="/pulls">All pull requests</Link>, 'Pull requests to write, to review, or waiting for you.'],
        [<Link to="/repos">All repositories</Link>, 'Every repository you can open. New repositories start from the system\u2019s template.'],
        [<Link to="/orgs">Organizations</Link>, 'One per target system: its repositories, teams and members.'],
        [<Link to="/notifications">Notifications</Link>, 'Reviews requested, comments, failed workflows, release approvals.'],
        [<Link to="/guides">Git Guides</Link>, 'This page. Use the search box on the left to find any topic.'],
        [<Link to="/ext/dbconfig/locks">Object locks</Link>, 'Lock the tables you will change before you push. Released automatically when your pull request is merged.'],
      ], ['Menu', 'What it is for']) },
      { h: 'Left menu — Administration (admins only)', body: rows([
        [<Link to="/admin/systems">Target systems</Link>, 'Register a project: Gitea organization, five default teams, template repository, DB type.'],
        [<Link to="/admin/users">Users</Link>, 'Approve sign-ups, add users, link Gitea accounts, grant admin.'],
        [<Link to="/admin/orgs">Manage organizations</Link>, 'All organizations, and the webhook that connects each one to assetGit.'],
        [<Link to="/admin/db-environments">DB environments</Link>, 'One card per purpose (WORK, CI, DEV, ADMIN, PROD, READONLY). Request new and personal schemas here.'],
        [<Link to="/admin/db-connections">DB connections</Link>, 'The connection list itself: add, test, and sync to Actions secrets. Passwords are encrypted and never shown again.'],
        [<Link to="/admin/gitea-server">Gitea server</Link>, 'How assetGit reaches Gitea: API URL, clone URL, service account token, webhook secret. Test the connection.'],
        [<Link to="/admin/site">Gitea site admin</Link>, 'Gitea itself: accounts and emails, runners, repositories left over after a restore.'],
      ], ['Menu', 'What it is for']) },
      { h: 'Header', body: (
        <ul style={ulStyle}>
          <li><b>☰</b> shows or hides the left menu.</li>
          <li><b>System selector</b> — which target system you are working on.</li>
          <li><b>Search</b> (press <C>/</C>) — repositories, issues and pull requests.</li>
          <li><b>+</b> — New repository, New organization, New object lock.</li>
          <li><b>Your avatar</b> — <Link to="/settings">Settings</Link> (password, access tokens for git push), your organizations, sign out.</li>
          <li>Under the header: where you are (<b>Home › … › page</b>). Each step is a link; <b>←</b> goes back one step.</li>
        </ul>
      ) },
      { h: 'Inside a repository', body: rows([
        ['Code', 'Files, branches, clone URL (in About).'],
        ['Issues · Pull requests', 'Work items and reviews. Start a pull request into dev here.'],
        ['Actions', 'Workflow results (db-me, db-pr …). Run workflow by hand, e.g. db-me with action=clean.'],
        ['Deployments', 'Production release requests and approvals.'],
        ['Projects · Wiki · Insights', 'Boards, documents and statistics.'],
        ['Settings', 'Collaborators, branch protection, secrets and variables (admins).'],
      ], ['Tab', 'What it is for']) },
    ],
  },
  {
    slug: 'admin-setup', group: 'Start here', title: 'Setting up a system (admins)',
    summary: 'The order to follow after the server is installed — from an empty server to developers pushing changes.',
    keywords: '설정 순서 초기 설정 관리자 셋업 시작 대상 시스템 등록 사용자 팀 저장소 DB 접속 스키마 환경 웹훅 러너 setup order admin',
    sections: [
      { h: 'Before you start', body: <>The server install script has already created the first admin account, the <C>platform</C> organization and the runners, and uploaded db-tools. Sign in as an admin. Follow the steps in order: each one needs the one before.</> },
      { h: 'Step 1 — Check the Gitea server', body: <Steps>
        <li><Link to="/admin/gitea-server">Gitea server</Link>: <b>Current status</b> shows the service account and a successful last test. If not, check the URLs and press Test.</li>
        <li><Link to="/admin/site">Gitea site admin</Link> → <b>Runners</b>: the build runner and the DB runner are listed as online.</li>
      </Steps> },
      { h: 'Step 2 — Register the target system', body: <Steps>
        <li><Link to="/admin/systems">Target systems</Link> → <b>New system</b>: short organization name (e.g. <C>myapp</C>), display name, DB type, template repository.</li>
        <li>Saving creates the Gitea organization and five teams, and puts you in <C>admins</C>.</li>
        <li>A system registered by an older version: <b>Edit → Save</b> once to add missing teams and your membership.</li>
      </Steps> },
      { h: 'Step 3 — Add users and put them in teams', body: <Steps>
        <li><Link to="/admin/users">Users</Link>: approve sign-ups, or <b>Add user</b>.</li>
        <li><Link to="/orgs">Organizations</Link> → your organization → <b>Teams</b>: add members.</li>
        <li>{rows([
          ['developers', 'Push branches, open pull requests'],
          ['db-approvers', 'Approve pull requests with DB changes'],
          ['dba', 'Approve db/admin, db/config and __risk_ files'],
          ['release', 'Approve production releases (not their own)'],
          ['admins', 'Everything, including merges of protected files'],
        ], ['Team', 'Can'])}</li>
      </Steps> },
      { h: 'Step 4 — Connect the webhook', body: <><Link to="/admin/orgs">Manage organizations</Link> → the organization → <b>Webhook → Connect</b>. Without it, object locks are not released on merge and no notification emails are sent.</> },
      { h: 'Step 5 — Create repositories', body: <><b>+ → New repository</b> in the organization. The template brings the workflows and the <C>db/</C> folders; <C>dev</C> and <C>main</C> are protected (pull requests only).</> },
      { h: 'Step 6 — Database: connections and schemas', body: <Steps>
        <li><Link to="/admin/db-connections">DB connections</Link> → <b>Add connection</b> for accounts that already exist: <b>ADMIN</b> (creates schemas) and <b>DEV</b> (the base schema). Press <b>Test</b>.</li>
        <li><Link to="/admin/db-environments">DB environments</Link> → <b>Request new schema</b> for <b>WORK</b> and then <b>CI</b>. This opens a pull request; dba approves, admins merge, and db-admin creates the schema.</li>
        <li>Back on each card: <b>Test connection</b>, then <b>Sync secrets</b> so workflows can use it.</li>
        <li>For the first load of WORK or CI use <b>Advanced</b> on the DB environments page (clone, compare, rebuild).</li>
      </Steps> },
      { h: 'Step 7 — Personal schemas', body: <><Link to="/admin/db-environments">DB environments</Link> → <b>Request personal schema</b>, one per developer (<C>{'<org>_<ID>'}</C>). Developers can push from now on.</> },
      { h: 'Later — production', body: <><b>PROD</b> (used only by deploy-prod) and <b>READONLY</b> (change history and drift pages) can wait until the first release. Make sure the <C>release</C> team has at least two people.</> },
      { h: 'Done when', body: (
        <ul style={ulStyle}>
          <li>Gitea server test succeeds and both runners are online.</li>
          <li>The system has its organization, teams with members, and a connected webhook.</li>
          <li>ADMIN, DEV, WORK and CI cards show a successful test and synced secrets.</li>
          <li>A developer's first push turns <C>db-me</C> green in <b>Actions</b>.</li>
        </ul>
      ) },
    ],
  },
  {
    slug: 'developer-start', group: 'Start here', title: 'Developer: first day',
    summary: 'What you need before your first push, and the loop you repeat after that.',
    keywords: '개발자 처음 시작 첫날 계정 가입 토큰 클론 개인 스키마 developer first day',
    sections: [
      { h: 'Ask your admin for', body: (
        <ul style={ulStyle}>
          <li>An approved account, and membership in the <C>developers</C> team of your system.</li>
          <li>Your personal schema (<C>{'<org>_<ID>'}</C>) and its password.</li>
        </ul>
      ) },
      { h: 'Set up your PC once', body: <Steps>
        <li><Link to="/guides/install-git">Install Git</Link> and tell Git your name and email.</li>
        <li>Create an access token in <Link to="/settings">Settings</Link> for git push.</li>
        <li><Link to="/guides/git-clone">Clone</Link> the repository and switch to <C>dev</C>.</li>
      </Steps> },
      { h: 'Then for every task', body: <Steps>
        <li><Link to="/ext/dbconfig/locks">Lock</Link> the tables you will change.</li>
        <li><Link to="/guides/git-branch">Branch</Link> from dev, edit files as in <Link to="/guides/db-changes">Where DB changes go</Link>.</li>
        <li><Link to="/guides/git-commit">Commit</Link> and <Link to="/guides/git-push">push</Link>; check <C>db-me</C> in Actions and test in your personal schema.</li>
        <li>Open a <Link to="/guides/pull-requests">pull request</Link> into dev.</li>
      </Steps> },
    ],
  },
];

/** 관리 메뉴 하나에 안내 하나. 화면을 열기 전에 무엇을 하는 곳인지, 어떤 순서로 쓰는지 */
const open = (to: string, name: string) => <>Open <Link to={to}>Administration → {name}</Link>.</>;
const ADMIN: Guide[] = [
  {
    slug: 'admin-target-systems', group: 'Administration', title: 'Target systems',
    summary: 'Register each project (system) that assetGit manages. This is always the first admin step.',
    keywords: '대상 시스템 등록 프로젝트 조직 팀 템플릿 DB 종류 관리자',
    sections: [
      { h: 'Open', body: open('/admin/systems', 'Target systems') },
      { h: 'What one system gives you', body: (
        <ul style={ulStyle}>
          <li>One <b>Gitea organization</b> (the short name you enter, e.g. <C>myapp</C>) that holds all its repositories.</li>
          <li>Five default teams: <C>developers</C>, <C>db-approvers</C>, <C>dba</C>, <C>release</C>, <C>admins</C>. You are added to <C>admins</C>.</li>
          <li>A <b>template repository</b>: new repositories start with its workflows and <C>db/</C> folders.</li>
          <li>A <b>DB type</b> (Tibero, Oracle …) used by the DB checks. Leave it empty for a system without DB versioning.</li>
        </ul>
      ) },
      { h: 'Register', body: <Steps>
        <li><b>New system</b> → organization name, display name, DB type, template repository → Save.</li>
        <li>Then: <Link to="/guides/admin-users">Users</Link> → repositories → <Link to="/guides/admin-db-connections">DB connections</Link> → <Link to="/guides/admin-db-environments">DB environments</Link>.</li>
      </Steps> },
      { h: 'Edit, deactivate', body: <><b>Edit → Save</b> also repairs the organization: it creates missing teams and adds you to <C>admins</C> (use it if the organization link shows "not found"). Set <b>Inactive</b> to hide a finished project without deleting anything.</> },
    ],
  },
  {
    slug: 'admin-users', group: 'Administration', title: 'Users',
    summary: 'Approve sign-ups, add accounts, set roles and teams, suspend people who left.',
    keywords: '사용자 계정 가입 승인 권한 역할 팀 정지 AD 로컬 관리자 감사',
    sections: [
      { h: 'Open', body: open('/admin/users', 'Users') },
      { h: 'Add or approve', body: <Steps>
        <li>New sign-ups wait for approval in the list. Approve them, or use <b>Add user</b>.</li>
        <li>Login type: <b>Corporate AD</b> (signs in with the AD password) or <b>Local account</b> (contractors, etc.).</li>
        <li>Each user gets a Gitea account with the same name, used for git push and pull requests.</li>
      </Steps> },
      { h: 'Roles and teams', body: rows([
        ['Portal admin', 'Sees the Administration menu and can change everything.'],
        ['Auditor', 'Can view records (history, approvals) but not change them.'],
        ['Teams button', 'Shows and changes the user\u2019s teams in every organization in one place.'],
      ]) },
      { h: 'Someone leaves', body: <>Set <b>Suspended</b>: it blocks both assetGit and Gitea login but keeps their history. The lower list shows Gitea accounts not linked to an assetGit login (service or old accounts).</> },
    ],
  },
  {
    slug: 'admin-orgs', group: 'Administration', title: 'Manage organizations',
    summary: 'All Gitea organizations, and the webhook that connects each one to assetGit.',
    keywords: '조직 관리 웹훅 연결 공개 비공개 팀 권한',
    sections: [
      { h: 'Open', body: open('/admin/orgs', 'Manage organizations') },
      { h: 'Connect the webhook (once per organization)', body: <>Click the organization's <b>webhook</b> → <b>Connect</b>. It sends pull requests, reviews, releases, pipeline results, pushes and issues to assetGit. Without it object locks are not released on merge and notification emails are not sent. <b>Resync</b> fixes a broken one.</> },
      { h: 'Teams and members', body: <>Open the organization (<Link to="/orgs">Organizations</Link> → name) → <b>Teams</b>. Pick a team on the left; add members, or <b>Edit</b> its permission per feature (code, issues, pull requests, Actions …).</> },
      { h: 'New organization', body: <>Normally created by <Link to="/guides/admin-target-systems">Target systems</Link>. Create one here only for shared things such as <C>platform</C>. Visibility: Public, Internal (signed-in users) or Private (members only).</> },
    ],
  },
  {
    slug: 'admin-db-environments', group: 'Administration', title: 'DB environments',
    summary: 'One card per DB purpose. Request new schemas here; they are created through a pull request, not by hand.',
    keywords: 'DB 환경 스키마 요청 생성 공용 작업 개인 CI 운영 읽기 전용 관리자 계정 비밀값 동기화',
    sections: [
      { h: 'Open', body: <>{open('/admin/db-environments', 'DB environments')} Choose the system at the top right.</> },
      { h: 'The cards', body: rows([
        ['WORK', 'Shared work schema — the team\u2019s common dev DB. Used by db-me on push.'],
        ['CI', 'CI schema — checks pull requests (db-pr).'],
        ['DEV', 'Base schema — what is merged into dev (db-deploy-dev).'],
        ['ADMIN', 'Admin account — runs db/admin scripts such as creating schemas (db-admin).'],
        ['PROD (later)', 'Production — used only by deploy-prod.'],
        ['READONLY (later)', 'Read-only account for the change history and drift pages.'],
      ], ['Card', 'What it is for']) },
      { h: 'Order', body: <Steps>
        <li>Register <b>ADMIN</b> and <b>DEV</b> first (existing accounts) in <Link to="/guides/admin-db-connections">DB connections</Link>.</li>
        <li><b>Request new schema</b> for WORK, then CI. A pull request with <C>{'db/admin/A…__create_<schema>.sql'}</C> opens; dba approves, admins merge, db-admin creates it.</li>
        <li>On each card: <b>Test connection</b>, then <b>Sync secrets</b>.</li>
        <li><b>Request personal schema</b> for each developer.</li>
      </Steps> },
      { h: 'Advanced', body: <>Shown after WORK is registered: compare the shared work schema with its source, sync differences, reload test data, or rebuild the CI schema. Each opens a request; nothing runs on the DB directly from this page.</> },
    ],
  },
  {
    slug: 'admin-db-connections', group: 'Administration', title: 'DB connections',
    summary: 'The list of DB accounts per purpose. Passwords are encrypted and only reach workflows as Actions secrets.',
    keywords: 'DB 접속 정보 연결 등록 비밀번호 테스트 동기화 시크릿 JDBC',
    sections: [
      { h: 'Open', body: open('/admin/db-connections', 'DB connections') },
      { h: 'Add a connection', body: <Steps>
        <li><b>Add connection</b>: system, purpose (WORK, CI, DEV, ADMIN, PROD, READONLY, …), JDBC URL, account, password.</li>
        <li><b>Actions sync</b>: organization-wide secrets (normal), or "Do not sync" for accounts only assetGit uses.</li>
        <li><b>Test</b>, then <b>Sync</b>. Workflows read <C>{'DB_<PURPOSE>_JDBC_URL · USER · PASSWORD'}</C>.</li>
      </Steps> },
      { h: 'Rules', body: (
        <ul style={ulStyle}>
          <li>The password is never shown again. To change it, Edit and type a new one, then Sync.</li>
          <li>Delete does not remove secrets already synced to Gitea.</li>
          <li>The placement check warns when the shared work schema is on a different server from the admin account.</li>
          <li>Connection details live only here — never in files, issues or chat.</li>
        </ul>
      ) },
    ],
  },
  {
    slug: 'admin-gitea-server', group: 'Administration', title: 'Gitea server',
    summary: 'How assetGit reaches Gitea. Check it first when something between the two stops working.',
    keywords: 'Gitea 서버 연결 설정 주소 토큰 서비스 계정 웹훅 비밀 마스터 키',
    sections: [
      { h: 'Open', body: open('/admin/gitea-server', 'Gitea server') },
      { h: 'Current status', body: <>Where the settings come from (config file or saved here), the service account, whether a token and webhook secret are set, the last test and who changed it.</> },
      { h: 'Connection settings', body: rows([
        ['API URL', 'How the assetGit server reaches Gitea (internal address).'],
        ['Clone URL', 'What developers use for git clone (https).'],
        ['SSH clone URL', 'Optional.'],
        ['Service account token', 'assetGit\u2019s own Gitea account token. Created by the install script.'],
        ['Webhook signing secret', 'Proves webhook calls really come from Gitea.'],
      ]) },
      { h: 'If saving fails', body: <>"No master key" means the server lacks <C>secrets/master_key</C>. That is fixed on the server by an operator, not here.</> },
    ],
  },
  {
    slug: 'admin-site', group: 'Administration', title: 'Gitea site admin',
    summary: 'Gitea itself: runners, pipelines, scheduled tasks, emails and leftover repositories.',
    keywords: 'Gitea 사이트 관리 러너 파이프라인 크론 이메일 시스템 웹훅 미등록 저장소',
    sections: [
      { h: 'Open', body: open('/admin/site', 'Gitea site admin') },
      { h: 'Tabs', body: rows([
        ['Runners', 'Build and DB runners and whether they are online. Create a registration token to add one; delete stale ones.'],
        ['All pipelines', 'Every workflow run in every repository — find a stuck or failed run.'],
        ['Cron tasks', 'Gitea\u2019s scheduled jobs. Run now if needed.'],
        ['System webhooks', 'Webhooks for all repositories.'],
        ['Emails', 'All Gitea account emails. Change them in Users (assetGit is updated too).'],
        ['Unadopted repositories', 'Repositories on disk but not in Gitea after a restore: adopt or delete.'],
      ], ['Tab', 'What it is for']) },
    ],
  },
];

const GUIDES: Guide[] = [
  ...START,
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
  ...ADMIN,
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

/** 기존 안내에 한국어로도 찾을 수 있게 붙이는 낱말 */
const KO: Record<string, string> = {
  'install-git': '설치 깃 처음 이름 이메일 토큰',
  'git-clone': '클론 복제 내려받기',
  'git-branch': '브랜치 이름 규칙 잠금',
  'db-changes': 'DB 변경 파일 위치 폴더 규칙 테이블 프로시저',
  'git-commit': '커밋 저장',
  'git-push': '푸시 올리기 개인 스키마 확인',
  'git-pull': '풀 병합 충돌 최신',
  'pull-requests': 'PR 풀리퀘스트 리뷰 승인 병합 머지',
  'production-release': '운영 반영 배포 릴리스 태그 승인 핫픽스',
  troubleshooting: '오류 문제 해결 실패 메시지',
};
setPageTitles(Object.fromEntries(GUIDES.map((g) => [`/guides/${g.slug}`, g.title])));
const SEARCH_DOCS = GUIDES.map((g) => ({ ...g, keywords: `${g.keywords ?? ''} ${KO[g.slug] ?? ''}` }));

export default function GitGuidesPage() {
  const { slug } = useParams();
  const nav = useNavigate();
  const [params, setParams] = useSearchParams();
  const q = params.get('q') ?? '';
  const guide = GUIDES.find((g) => g.slug === slug);

  const items: SideItem[] = [{ key: '', label: 'Overview', icon: <BookOutlined /> }];
  let last = '';
  for (const g of GUIDES) {
    if (g.group !== last) { items.push({ group: g.group }); last = g.group; }
    items.push({ key: g.slug, label: g.title });
  }

  const side = (
    <>
      <div style={{ fontSize: 20, fontWeight: 600, padding: '4px 8px 8px' }}>Git Guides</div>
      <div style={{ padding: '0 8px 8px' }}>
        <Input allowClear autoFocus={!slug} value={q} placeholder="Search all guides" prefix={<SearchOutlined style={{ color: gh.muted }} />}
          onChange={(e) => setParams(e.target.value ? { q: e.target.value } : {}, { replace: true })} />
      </div>
      <SideNav items={items} active={q ? '\u0000' : guide?.slug ?? ''} onSelect={(k) => nav(k ? `/guides/${k}` : '/guides')} />
    </>
  );

  return (
    <SidebarLayout side={side}>
      {q.trim() ? <Results q={q} /> : guide ? <GuideView g={guide} /> : <Overview />}
    </SidebarLayout>
  );
}

/** 찾은 낱말을 노란 바탕으로 */
function Mark({ text, q }: { text: string; q: string }) {
  const terms = termsOf(q).map((t) => t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
  if (!terms.length) return <>{text}</>;
  const parts = text.split(new RegExp(`(${terms.join('|')})`, 'gi'));
  return <>{parts.map((p, i) => (i % 2 ? <mark key={i} style={{ background: '#fff8c5', padding: 0 }}>{p}</mark> : <Fragment key={i}>{p}</Fragment>))}</>;
}

function Results({ q }: { q: string }) {
  const hits = useMemo(() => searchGuides(SEARCH_DOCS, q), [q]);
  const link = (h: SearchHit) => `/guides/${h.slug}${h.anchor ? `#${h.anchor}` : ''}`;
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <h1 style={{ fontSize: 24, fontWeight: 600, margin: 0 }}>
        {hits.length ? `${hits.length} result${hits.length > 1 ? 's' : ''}` : 'No results'} for “{q.trim()}”
      </h1>
      {!hits.length && <div style={{ color: gh.muted }}>Try fewer or shorter words — every word must appear. Korean words like 설정, 운영 반영, 구성도 also work.</div>}
      {hits.map((h, i) => (
        <Link key={i} to={link(h)} style={{ display: 'block', border: `1px solid ${gh.border}`, borderRadius: 6, padding: '12px 16px', color: gh.fg, background: '#fff' }}>
          <div style={{ fontSize: 12, color: gh.muted }}>{h.group} › {h.title}</div>
          <div style={{ fontWeight: 600, color: gh.accent, margin: '2px 0 4px' }}><Mark text={h.section ?? h.title} q={q} /></div>
          <div style={{ fontSize: 14, color: gh.muted }}><Mark text={h.snippet} q={q} /></div>
        </Link>
      ))}
    </div>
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
          New here? Start with <Link to="/guides/how-it-works">How assetGit works</Link>. Admins setting up a system: <Link to="/guides/admin-setup">Setting up a system</Link>.
        </div>
      </div>
      <ArchDiagram />
      <ArchLegend />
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
  const { hash } = useLocation();
  const i = GUIDES.indexOf(g);
  const prev = GUIDES[i - 1];
  const next = GUIDES[i + 1];
  // 검색 결과에서 온 경우 그 단락으로 이동하고 잠깐 강조
  useEffect(() => {
    const el = hash ? document.getElementById(hash.slice(1)) : null;
    if (!el) { window.scrollTo(0, 0); return; }
    el.scrollIntoView({ block: 'start' });
    el.style.transition = 'background 1.5s';
    el.style.background = '#fff8c5';
    const t = setTimeout(() => { el.style.background = ''; }, 1200);
    return () => clearTimeout(t);
  }, [g.slug, hash]);
  return (
    <article style={{ display: 'flex', flexDirection: 'column', gap: 24 }}>
      <header style={{ borderBottom: `1px solid ${gh.border}`, paddingBottom: 16 }}>
        <div style={{ color: gh.muted, fontSize: 12, marginBottom: 4 }}><Link to="/guides">Git Guides</Link> / {g.group}</div>
        <h1 style={{ fontSize: 32, fontWeight: 600, margin: '0 0 8px' }}>{g.title}</h1>
        <div style={{ color: gh.muted, fontSize: 16 }}>{g.summary}</div>
      </header>
      {g.sections.map((s) => (
        <section key={s.h} id={anchorOf(s.h)} style={{ display: 'flex', flexDirection: 'column', gap: 8, scrollMarginTop: 72, borderRadius: 6 }}>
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
