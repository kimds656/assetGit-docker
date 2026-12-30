import { gh } from '../../theme';

/** Git Guides 구성도. 이미지 파일 대신 SVG 로 그려서 화면 폭에 맞춰 늘고 줄며, 글자도 또렷하다. */

const C = {
  pc: { fill: '#f6f8fa', stroke: '#8c959f' },
  gitea: { fill: '#dafbe1', stroke: '#4ac26b' },
  portal: { fill: '#fbefff', stroke: '#c297ff' },
  runner: { fill: '#fff8c5', stroke: '#d4a72c' },
  db: { fill: '#ddf4ff', stroke: '#54aeff' },
  prod: { fill: '#ffebe9', stroke: '#ff8182' },
};

function Box({ x, y, w, h, c, title, lines }: { x: number; y: number; w: number; h: number; c: { fill: string; stroke: string }; title: string; lines: string[] }) {
  return (
    <g>
      <rect x={x} y={y} width={w} height={h} rx={8} fill={c.fill} stroke={c.stroke} strokeWidth={1.5} />
      <text x={x + 12} y={y + 22} fontSize={14} fontWeight={600} fill={gh.fg}>{title}</text>
      {lines.map((l, i) => <text key={l} x={x + 12} y={y + 44 + i * 18} fontSize={12} fill={gh.muted}>{l}</text>)}
    </g>
  );
}

function Label({ x, y, lines, anchor = 'middle' }: { x: number; y: number; lines: string[]; anchor?: 'start' | 'middle' | 'end' }) {
  return <>{lines.map((l, i) => <text key={l} x={x} y={y + i * 14} fontSize={11} fill={gh.fg} textAnchor={anchor}>{l}</text>)}</>;
}

const DBS = [
  { title: 'Personal schema', lines: ['Full copy of WORK structure', 'db-me · on every push'], c: C.db },
  { title: 'Shared work (WORK)', lines: ['Approved baseline', 'db-deploy-dev · on merge'], c: C.db },
  { title: 'CI schema', lines: ['Checks pull requests', 'db-pr · on pull request'], c: C.db },
  { title: 'Base schema (DEV)', lines: ['What is merged into dev', 'db-deploy-dev · on merge'], c: C.db },
  { title: 'Production (PROD)', lines: ['Live database', 'deploy-prod · on release'], c: C.prod },
];

export function ArchDiagram() {
  const dbX = (i: number) => 14 + i * 188;
  return (
    <svg viewBox="0 0 960 575" role="img" aria-label="assetGit architecture" style={{ width: '100%', height: 'auto', maxWidth: 960, border: `1px solid ${gh.border}`, borderRadius: 8, background: '#fff' }}>
      <defs>
        <marker id="ag-arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
          <path d="M0,0 L10,5 L0,10 z" fill={gh.muted} />
        </marker>
      </defs>

      <Box x={20} y={45} w={200} h={130} c={C.pc} title="① Developer PC" lines={['Git: clone · commit · push', 'SQL tool for testing', 'No DB passwords in files']} />
      <Box x={330} y={30} w={280} h={170} c={C.gitea} title="② Gitea (Git server)" lines={['Organization = one target system', 'Repositories and branches', 'feature/* → dev → main', 'Pull requests and reviews', 'Actions: workflows and secrets']} />
      <Box x={700} y={30} w={245} h={170} c={C.portal} title="③ assetGit portal (this site)" lines={['Target systems · users · teams', 'DB connections (encrypted)', 'Object locks', 'Release requests and approval', 'Notifications · change history']} />

      {/* PC ↔ Gitea */}
      <line x1={222} y1={92} x2={326} y2={92} stroke={gh.muted} strokeWidth={1.5} markerEnd="url(#ag-arrow)" />
      <Label x={274} y={84} lines={['git push']} />
      <line x1={326} y1={130} x2={222} y2={130} stroke={gh.muted} strokeWidth={1.5} markerEnd="url(#ag-arrow)" />
      <Label x={274} y={148} lines={['clone · pull']} />

      {/* portal ↔ Gitea */}
      <line x1={698} y1={78} x2={614} y2={78} stroke={gh.muted} strokeWidth={1.5} markerEnd="url(#ag-arrow)" />
      <Label x={655} y={52} lines={['orgs · teams', 'secrets']} />
      <line x1={614} y1={150} x2={698} y2={150} stroke={gh.muted} strokeWidth={1.5} markerEnd="url(#ag-arrow)" />
      <Label x={655} y={168} lines={['webhook', 'events']} />

      {/* Gitea → runners */}
      <line x1={470} y1={202} x2={470} y2={256} stroke={gh.muted} strokeWidth={1.5} markerEnd="url(#ag-arrow)" />
      <Label x={480} y={226} anchor="start" lines={['push · pull request · merge', 'starts a workflow']} />
      <Box x={330} y={260} w={280} h={100} c={C.runner} title="④ Runners (on the server)" lines={['Run workflows with db-tools', 'db-me · db-pr · db-deploy-dev', 'db-admin · deploy-prod']} />

      {/* portal → release */}
      <path d="M822,202 L822,310 L614,310" fill="none" stroke={gh.muted} strokeWidth={1.5} strokeDasharray="5 4" markerEnd="url(#ag-arrow)" />
      <Label x={830} y={236} anchor="start" lines={['approved release', '→ tag v… on main', '→ deploy-prod']} />

      {/* runners → DB bus */}
      <line x1={470} y1={360} x2={470} y2={400} stroke={gh.muted} strokeWidth={1.5} />
      <line x1={dbX(0) + 85} y1={400} x2={dbX(4) + 85} y2={400} stroke={gh.muted} strokeWidth={1.5} />
      {DBS.map((_, i) => <line key={i} x1={dbX(i) + 85} y1={400} x2={dbX(i) + 85} y2={436} stroke={gh.muted} strokeWidth={1.5} markerEnd="url(#ag-arrow)" />)}
      <text x={56} y={392} fontSize={12} fontWeight={600} fill={gh.fg}>⑤ Target database (Tibero · Oracle · PostgreSQL …)</text>
      {DBS.map((d, i) => <Box key={d.title} x={dbX(i)} y={440} w={170} h={92} c={d.c} title={d.title} lines={d.lines} />)}

      {/* PC → personal schema (manual) */}
      <line x1={40} y1={177} x2={40} y2={436} stroke={gh.muted} strokeWidth={1.5} strokeDasharray="5 4" markerEnd="url(#ag-arrow)" />
      <Label x={48} y={270} anchor="start" lines={['you test here', 'with your SQL tool']} />

      <text x={20} y={560} fontSize={11} fill={gh.muted}>Solid arrows run automatically. Dashed arrows need a person (testing, release approval). Nobody changes the shared, base or production schema by hand.</text>
    </svg>
  );
}

/** 한 건의 변경이 처음부터 운영까지 가는 순서. */
const FLOW: { n: number; t: string; d: string; where: string }[] = [
  { n: 1, t: 'Lock', d: 'Take object locks for what you will change (recommended)', where: 'Object locks' },
  { n: 2, t: 'Branch', d: 'feature/<issue>-<name> from dev', where: 'Your PC' },
  { n: 3, t: 'Push', d: 'db-me applies it to your personal schema only', where: 'Gitea Actions' },
  { n: 4, t: 'Pull request', d: 'db-pr checks it on the CI schema; a reviewer approves', where: 'Gitea' },
  { n: 5, t: 'Merge to dev', d: 'db-deploy-dev updates the base and shared work schemas; locks are released', where: 'Gitea' },
  { n: 6, t: 'dev → main', d: 'Pull request from dev into main', where: 'Gitea' },
  { n: 7, t: 'Release', d: 'Request release, a second person approves, the tag starts deploy-prod', where: 'Deployments' },
];

export const FLOW_TEXT = FLOW.map((f) => `${f.t} ${f.d} ${f.where}`).join(' ');

export function FlowSteps() {
  return (
    <ol style={{ listStyle: 'none', margin: 0, padding: 0, display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(170px, 1fr))', gap: 8 }}>
      {FLOW.map((f) => (
        <li key={f.n} style={{ border: `1px solid ${f.n === 7 ? '#ff8182' : gh.border}`, borderRadius: 8, padding: '10px 12px', background: f.n === 7 ? '#fff5f5' : gh.subtle }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 4 }}>
            <span style={{ width: 22, height: 22, borderRadius: 11, background: gh.accent, color: '#fff', fontSize: 12, fontWeight: 600, display: 'inline-flex', alignItems: 'center', justifyContent: 'center' }}>{f.n}</span>
            <b>{f.t}</b>
          </div>
          <div style={{ fontSize: 13 }}>{f.d}</div>
          <div style={{ fontSize: 12, color: gh.muted, marginTop: 4 }}>{f.where}</div>
        </li>
      ))}
    </ol>
  );
}

/** 구성도 읽는 법: 번호별 설명과 화살표 뜻. 그림 바로 아래에 둔다. */
const PARTS: { n: string; t: string; d: string; c: { fill: string; stroke: string } }[] = [
  { n: '①', t: 'Developer PC', c: C.pc, d: 'You edit SQL files in a Git repository and push them. You test only in your own personal schema (a full copy of the shared structure) with your SQL tool and local web app, using the connection files from Settings → DB connection.' },
  { n: '②', t: 'Gitea', c: C.gitea, d: 'The Git server that keeps every version. Each target system is one organization. Branches go feature → dev → main, and every merge happens through a reviewed pull request.' },
  { n: '③', t: 'assetGit portal', c: C.portal, d: 'This site. It creates organizations and teams in Gitea, keeps DB connections encrypted and hands them to Gitea as secrets, manages object locks and release approvals. Gitea sends it webhook events (merges, reviews, releases) so locks are released and notifications sent.' },
  { n: '④', t: 'Runners', c: C.runner, d: 'Workers on the server. A push, pull request or merge in Gitea starts a workflow; the runner applies or checks the DB change with db-tools, using the secrets from ③.' },
  { n: '⑤', t: 'Target database', c: C.db, d: 'One project database split into schemas by purpose. Each schema is changed by exactly one kind of workflow, so what is in the DB always matches what is in Git.' },
];

export const PARTS_TEXT = PARTS.map((p) => `${p.t} ${p.d}`).join(' ');

export function ArchLegend() {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
      <div style={{ fontWeight: 600 }}>How to read the picture</div>
      <ol style={{ listStyle: 'none', margin: 0, padding: 0, display: 'flex', flexDirection: 'column', gap: 6 }}>
        {PARTS.map((p) => (
          <li key={p.n} style={{ display: 'flex', gap: 10, alignItems: 'flex-start', fontSize: 14, lineHeight: 1.6 }}>
            <span style={{ flex: '0 0 auto', minWidth: 150, padding: '0 8px', borderRadius: 6, background: p.c.fill, border: `1px solid ${p.c.stroke}`, fontWeight: 600 }}>{p.n} {p.t}</span>
            <span>{p.d}</span>
          </li>
        ))}
      </ol>
      <div style={{ fontSize: 14, lineHeight: 1.6 }}>
        <b>Follow the arrows for one change:</b> ① push → ② Gitea starts a workflow → ④ the runner applies it to your personal schema in ⑤ → after review and merge, the runner updates the base schema → an approved release in ③ tags main and ④ deploys it to production.
        <span style={{ color: gh.muted }}> Solid arrows run by themselves; dashed arrows need a person.</span>
      </div>
    </div>
  );
}
