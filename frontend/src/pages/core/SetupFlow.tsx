import { Fragment } from 'react';
import { Link } from 'react-router-dom';
import { gh } from '../../theme';

/**
 * 관리자 작업 절차도(처음 설정 → 매일 작업)와 관리 메뉴 관계도.
 * 단계마다: 어느 메뉴 · 누가 · 무엇을 · 왜(설정의 의미) · 결과.
 */
interface Step { n: number; title: string; menu?: { to: string; name: string }; who: string; doIt: string; why: string; result: string }
interface Phase { name: string; when: string; color: { fill: string; stroke: string }; steps: Step[] }

const PHASES: Phase[] = [
  {
    name: 'A. Once per server', when: 'Done by the server operator when assetGit is installed', color: { fill: '#f6f8fa', stroke: '#8c959f' },
    steps: [
      { n: 1, title: 'Check the Gitea server', menu: { to: '/admin/gitea-server', name: 'Gitea server' }, who: 'Admin',
        doIt: 'Look at Current status and press Test. In Gitea site admin → Runners, both runners must be online.',
        why: 'assetGit does everything in Gitea through a service account. If this link is broken, no later step works.',
        result: 'Test succeeds, runners online.' },
    ],
  },
  {
    name: 'B. Once per project', when: 'For every new project (system)', color: { fill: '#fbefff', stroke: '#c297ff' },
    steps: [
      { n: 2, title: 'Register the target system', menu: { to: '/admin/systems', name: 'Target systems' }, who: 'Admin',
        doIt: 'New system: system ID, name, Gitea organization, template repository, DB type.',
        why: 'Tells assetGit "this project exists". Teams, repositories, DB schemas and secrets all hang off this record.',
        result: 'A Gitea organization with 5 teams; you are in admins.' },
      { n: 3, title: 'Add people and teams', menu: { to: '/admin/users', name: 'Users' }, who: 'Admin',
        doIt: 'Approve sign-ups or Add user. Then Organizations → the organization → Teams: add members.',
        why: 'Teams decide who may push, who reviews DB changes, who approves production.',
        result: 'Everyone can sign in and sees the organization.' },
      { n: 4, title: 'Connect the webhook', menu: { to: '/admin/orgs', name: 'Manage organizations' }, who: 'Admin',
        doIt: 'On the organization row: assetGit webhook → Connect.',
        why: 'Gitea tells assetGit what happened (merge, review, release).',
        result: 'Locks are released on merge; notification emails go out.' },
      { n: 5, title: 'Create the repository', menu: { to: '/repos', name: '+ New repository' }, who: 'Admin',
        doIt: 'Create it inside the organization. The template is applied automatically.',
        why: 'This is where the SQL files live. The template brings the workflows and db/ folders.',
        result: 'dev and main exist and are protected.' },
    ],
  },
  {
    name: 'C. Database', when: 'After B, for a system with a DB type', color: { fill: '#ddf4ff', stroke: '#54aeff' },
    steps: [
      { n: 6, title: 'Register existing accounts', menu: { to: '/admin/db-connections', name: 'DB connections' }, who: 'Admin',
        doIt: 'Add connection for ADMIN (can create accounts) and DEV (the base schema): JDBC URL, account, password → Test → Sync.',
        why: 'Workflows apply changes with these accounts. ADMIN is needed to create the other schemas.',
        result: 'Stored encrypted; copied to Gitea as Actions secrets.' },
      { n: 7, title: 'Request WORK and CI schemas', menu: { to: '/admin/db-environments', name: 'DB environments' }, who: 'Admin → dba',
        doIt: 'Request new schema → a pull request opens → dba approves → admin merges → db-admin creates it. Then Test connection and Sync secrets on the card.',
        why: 'Schemas are created through Git, so who made what and when is recorded and reviewed. Nobody creates them by hand.',
        result: 'WORK and CI cards are green.' },
      { n: 8, title: 'Personal schemas', menu: { to: '/admin/db-environments', name: 'DB environments' }, who: 'Admin → dba',
        doIt: 'Request personal schema, one per developer.',
        why: 'Each developer tests in their own copy without breaking others.',
        result: 'The developer can push.' },
    ],
  },
  {
    name: 'D. Every day', when: 'Developers, from now on', color: { fill: '#dafbe1', stroke: '#4ac26b' },
    steps: [
      { n: 9, title: 'Lock → branch → push → PR → merge', menu: { to: '/guides/how-it-works', name: 'How assetGit works' }, who: 'Developers',
        doIt: 'Lock tables, branch from dev, push, open a pull request, merge after review.',
        why: 'Every DB change passes the same checks and is recorded in Git.',
        result: 'Base schema updated; locks released.' },
    ],
  },
];

export const SETUP_TEXT = PHASES.map((p) => `${p.name} ${p.when} ${p.steps.map((s) => `${s.title} ${s.menu?.name ?? ''} ${s.who} ${s.doIt} ${s.why} ${s.result}`).join(' ')}`).join(' ');

const small = { fontSize: 12, color: gh.muted, fontWeight: 600, marginTop: 6 } as const;

export function SetupFlow() {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
      {PHASES.map((p, i) => (
        <Fragment key={p.name}>
          {i > 0 && <div style={{ textAlign: 'center', color: gh.muted, fontSize: 18, lineHeight: 1 }}>▼</div>}
          <section style={{ border: `1.5px solid ${p.color.stroke}`, borderRadius: 8, background: p.color.fill, padding: 12 }}>
            <div style={{ display: 'flex', gap: 8, alignItems: 'baseline', flexWrap: 'wrap', marginBottom: 8 }}>
              <b style={{ fontSize: 15 }}>{p.name}</b><span style={{ fontSize: 12, color: gh.muted }}>{p.when}</span>
            </div>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(210px, 1fr))', gap: 8 }}>
              {p.steps.map((s, j) => (
                <div key={s.n} style={{ position: 'relative', background: '#fff', border: `1px solid ${gh.border}`, borderRadius: 6, padding: '10px 12px', fontSize: 13, lineHeight: 1.5 }}>
                  <div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                    <span style={{ flex: '0 0 22px', height: 22, borderRadius: 11, background: gh.accent, color: '#fff', fontSize: 12, fontWeight: 600, display: 'inline-flex', alignItems: 'center', justifyContent: 'center' }}>{s.n}</span>
                    <b>{s.title}</b>
                    {j < p.steps.length - 1 && <span style={{ marginLeft: 'auto', color: gh.muted }} title="then">→</span>}
                  </div>
                  <div style={{ marginTop: 4 }}>
                    {s.menu && <Link to={s.menu.to} style={{ fontSize: 12 }}>{s.menu.name}</Link>}
                    <span style={{ fontSize: 12, color: gh.muted }}> · {s.who}</span>
                  </div>
                  <div style={small}>Do</div><div>{s.doIt}</div>
                  <div style={small}>Why</div><div>{s.why}</div>
                  <div style={small}>Result</div><div style={{ color: gh.success }}>{s.result}</div>
                </div>
              ))}
            </div>
          </section>
        </Fragment>
      ))}
    </div>
  );
}

/* ---------- 관리 메뉴 관계도: assetGit 쪽 기록 ↔ Gitea 쪽 실제 ---------- */

function B({ x, y, w, h, title, lines, menu }: { x: number; y: number; w: number; h: number; title: string; lines: string[]; menu: string }) {
  return (
    <g>
      <rect x={x} y={y} width={w} height={h} rx={8} fill="#fff" stroke={gh.border} strokeWidth={1.5} />
      <text x={x + 12} y={y + 22} fontSize={14} fontWeight={600} fill={gh.fg}>{title}</text>
      {lines.map((l, i) => <text key={l} x={x + 12} y={y + 42 + i * 17} fontSize={12} fill={gh.muted}>{l}</text>)}
      <text x={x + 12} y={y + h - 10} fontSize={11} fill={gh.accent}>{menu}</text>
    </g>
  );
}
const T = ({ x, y, lines, anchor = 'start' }: { x: number; y: number; lines: string[]; anchor?: 'start' | 'middle' }) =>
  <>{lines.map((l, i) => <text key={l} x={x} y={y + i * 14} fontSize={11} fill={gh.fg} textAnchor={anchor}>{l}</text>)}</>;

export function MenuMap() {
  return (
    <svg viewBox="0 0 960 470" role="img" aria-label="How the admin menus relate" style={{ width: '100%', height: 'auto', maxWidth: 960, border: `1px solid ${gh.border}`, borderRadius: 8, background: '#fff' }}>
      <defs>
        <marker id="mm-arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
          <path d="M0,0 L10,5 L0,10 z" fill={gh.muted} />
        </marker>
      </defs>
      <rect x={10} y={10} width={940} height={195} rx={10} fill="#fbefff" stroke="#c297ff" />
      <text x={24} y={32} fontSize={13} fontWeight={600} fill={gh.fg}>assetGit — what the project is and how to reach its DB (Administration menus)</text>
      <B x={30} y={45} w={260} h={145} title="Target system" menu="Administration → Target systems"
        lines={['e.g. "test app"', 'DB type · template repository', 'status (active / inactive)', 'the project record itself']} />
      <B x={350} y={45} w={260} h={145} title="DB connections" menu="Administration → DB connections"
        lines={['one row per purpose', 'ADMIN · DEV · WORK · CI · PROD …', 'JDBC URL · account', 'password (encrypted)']} />
      <B x={670} y={45} w={260} h={145} title="DB environments" menu="Administration → DB environments"
        lines={['the same connections,', 'one card per purpose', 'shows what is missing', '→ Request new schema']} />
      <line x1={612} y1={118} x2={666} y2={118} stroke={gh.muted} strokeWidth={1.5} strokeDasharray="5 4" markerEnd="url(#mm-arrow)" markerStart="url(#mm-arrow)" />
      <T x={639} y={104} anchor="middle" lines={['same data']} />

      <rect x={10} y={265} width={940} height={195} rx={10} fill="#dafbe1" stroke="#4ac26b" />
      <text x={24} y={452} fontSize={13} fontWeight={600} fill={gh.fg}>Gitea — where the work happens (Organizations menu for everyone, Manage organizations for admins)</text>
      <B x={30} y={280} w={260} h={145} title="Organization" menu="Organizations → testapp"
        lines={['e.g. "testapp"', 'Repositories', 'Teams: developers, db-approvers,', '  dba, release, admins']} />
      <B x={350} y={280} w={260} h={145} title="Actions secrets" menu="Organization → Settings → Actions"
        lines={['DB_WORK_JDBC_URL, _USER,', '_PASSWORD …', 'read only by workflows', 'never shown to people']} />
      <B x={670} y={280} w={260} h={145} title="Webhook" menu="Manage organizations → assetGit webhook"
        lines={['sends events to assetGit:', 'merge, review, release, push', '→ locks released', '→ notification emails']} />

      <line x1={160} y1={192} x2={160} y2={276} stroke={gh.muted} strokeWidth={1.5} markerEnd="url(#mm-arrow)" />
      <T x={170} y={226} lines={['1 system = 1 organization', 'Save creates it + 5 teams']} />
      <line x1={480} y1={192} x2={480} y2={276} stroke={gh.muted} strokeWidth={1.5} markerEnd="url(#mm-arrow)" />
      <T x={490} y={226} lines={['Sync secrets copies', 'them here']} />
      <line x1={800} y1={276} x2={800} y2={192} stroke={gh.muted} strokeWidth={1.5} markerEnd="url(#mm-arrow)" />
      <T x={810} y={226} lines={['events come back', 'to assetGit']} />
    </svg>
  );
}

export const MENUMAP_TEXT = 'Target system DB connections DB environments Organization Actions secrets Webhook 1 system = 1 organization Sync secrets same data';

/* ---------- 관리 메뉴 포함 구조(트리): 무엇이 무엇 안에 들어 있는지 ---------- */

interface TNode { title: string; slug?: string; note: string; children?: TNode[] }

const TREE: TNode = {
  title: 'assetGit server', note: 'Installed once. Everything below lives on it.', children: [
    { title: 'Gitea server', slug: 'admin-gitea-server', note: 'The link from assetGit to Gitea' },
    { title: 'Gitea site admin', slug: 'admin-site', note: 'Runners, pipelines, cron, emails' },
    { title: 'Users', slug: 'admin-users', note: 'People and roles — shared by every system' },
    {
      title: 'Target system', slug: 'admin-target-systems', note: 'One per project (e.g. test app)', children: [
        {
          title: 'Organization', slug: 'organizations', note: 'Its Gitea workspace. Admins see all of them in Manage organizations.', children: [
            { title: 'Teams & members', slug: 'organizations', note: 'developers, db-approvers, dba, release, admins — filled from Users' },
            { title: 'Repositories', slug: 'organizations', note: 'SQL files and workflows, from the template' },
            { title: 'assetGit webhook', slug: 'admin-orgs', note: 'Connected in Manage organizations' },
          ],
        },
        {
          title: 'DB environments', slug: 'admin-db-environments', note: 'One card per purpose', children: [
            { title: 'DB connections', slug: 'admin-db-connections', note: 'One account per card: ADMIN, DEV, WORK, CI, PROD, READONLY' },
          ],
        },
      ],
    },
  ],
};

export const TREE_TEXT = (function flat(n: TNode): string { return `${n.title} ${n.note} ${(n.children ?? []).map(flat).join(' ')}`; })(TREE);

const DEPTH = [
  { fill: '#f6f8fa', stroke: '#8c959f' },
  { fill: '#fbefff', stroke: '#c297ff' },
  { fill: '#dafbe1', stroke: '#4ac26b' },
  { fill: '#ffffff', stroke: '#d1d9e0' },
];

function TreeBox({ n, depth }: { n: TNode; depth: number }) {
  const c = DEPTH[Math.min(depth, DEPTH.length - 1)];
  const leaf = !n.children?.length;
  return (
    <div style={{ flex: leaf ? '1 1 180px' : '1 1 100%', border: `1.5px solid ${c.stroke}`, background: c.fill, borderRadius: 8, padding: leaf ? '8px 12px' : 12, minWidth: 0 }}>
      <div style={{ display: 'flex', gap: 8, alignItems: 'baseline', flexWrap: 'wrap' }}>
        {n.slug ? <Link to={`/guides/${n.slug}`} style={{ fontWeight: 600 }}>{n.title}</Link> : <b>{n.title}</b>}
        <span style={{ fontSize: 12, color: gh.muted }}>{n.note}</span>
      </div>
      {!leaf && (
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, marginTop: 10 }}>
          {/* 잎(하위 없는 것)을 먼저 한 줄에, 하위가 있는 것은 아래에 넓게 */}
          {[...n.children!].sort((a, b) => Number(!!a.children) - Number(!!b.children)).map((ch) => <TreeBox key={ch.title} n={ch} depth={depth + 1} />)}
        </div>
      )}
    </div>
  );
}

/** 관리 메뉴를 포함 관계로: 서버 ⊃ 대상 시스템 ⊃ 조직(팀·저장소·웹훅) / DB 환경 ⊃ DB 접속 */
export function AdminTree() {
  return <TreeBox n={TREE} depth={0} />;
}
