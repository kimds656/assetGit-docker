import { useQuery } from '@tanstack/react-query';
import { Alert, Button, Empty, Input, Spin } from 'antd';
import { BookOutlined, CheckCircleFilled, CloseOutlined, ExclamationCircleOutlined, PullRequestOutlined, RocketOutlined, TagOutlined } from '@ant-design/icons';
import { useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../../api/client';
import { GIssue, useGList } from '../../api/gitea';
import { Notice } from '../../layout/notices';
import { Count } from '../../layout/GhNav';
import { isPortalAdmin, useSession } from '../../store/session';
import { GreenButton, gh } from '../../theme';
import { ago, plural, shortSha } from '../../util/format';

interface RepoLite { id: number; full_name: string; description?: string; updated_at?: string }
interface Found extends GIssue { repository?: { full_name: string } }
interface ReleaseReq { requestId: number; repo: string; tag: string; targetSha: string; status: string; requestedBy: string; requestedAt: string }

const GETTING_STARTED_KEY = 'assetgit.home.getting-started-hidden';
const LEVEL_COLOR: Record<Notice['level'], string> = { INFO: gh.accent, OK: gh.success, WARN: '#9a6700', ERROR: gh.danger };

/** SCM-010 홈(GitHub Home 꼴): 왼쪽 저장소, 가운데 시작 안내·내가 할 일, 오른쪽 공지. */
export default function HomePage() {
  const { user, systemId } = useSession();
  const me = user?.giteaUsername ?? '';
  const [hideStart, setHideStart] = useState(() => localStorage.getItem(GETTING_STARTED_KEY) === '1');

  const repos = useQuery({ queryKey: ['home-repos'], queryFn: () => api<{ items: RepoLite[]; total: number }>('/repos?page=1&limit=20') });
  const reviews = useGList<Found>('/repos/issues/search?type=pulls&state=open&review_requested=true&limit=10');
  const myPulls = useGList<Found>('/repos/issues/search?type=pulls&state=open&created=true&limit=10');
  const assigned = useGList<Found>('/repos/issues/search?type=issues&state=open&assigned=true&limit=10');
  const releases = useQuery({ queryKey: ['release-pending'], queryFn: () => api<ReleaseReq[]>('/release-requests/pending') });
  const notices = useQuery({
    queryKey: ['home-notices', systemId],
    queryFn: () => api<Notice[]>(`/notices?limit=8${systemId ? `&systemId=${systemId}` : ''}`),
  });

  const dismiss = () => { localStorage.setItem(GETTING_STARTED_KEY, '1'); setHideStart(true); };
  const firstRepo = repos.data?.items[0]?.full_name;

  return (
    <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'flex-start', minHeight: 'calc(100vh - 64px)' }}>
      <aside style={{ flex: '1 1 280px', maxWidth: 340, alignSelf: 'stretch', borderRight: `1px solid ${gh.border}`, background: '#fff', padding: '24px 16px', boxSizing: 'border-box' }}>
        <TopRepos repos={repos.data?.items} loading={repos.isLoading} total={repos.data?.total ?? 0} canCreate={isPortalAdmin(user)} />
      </aside>

      <main style={{ flex: '999 1 520px', minWidth: 0, padding: '24px 32px', boxSizing: 'border-box' }}>
        <div style={{ maxWidth: 820, margin: '0 auto', display: 'flex', flexDirection: 'column', gap: 24 }}>
          <h2 style={{ margin: 0, fontSize: 20, fontWeight: 600 }}>Home</h2>

          {!hideStart && <GettingStarted repo={firstRepo} onDismiss={dismiss} />}

          <Section icon={<PullRequestOutlined />} title="Review requests" more="/pulls?filter=review_requested" q={reviews}
            empty="No pull requests are waiting for your review." pulls />
          <Section icon={<PullRequestOutlined />} title="Your pull requests" more="/pulls?filter=created" q={myPulls}
            empty="You have no open pull requests." pulls />
          <Section icon={<ExclamationCircleOutlined />} title="Assigned issues" more="/issues?filter=assigned" q={assigned}
            empty="No open issues are assigned to you." />

          <ListBox icon={<RocketOutlined />} title="Production releases waiting for approval" count={releases.data?.length}>
            {releases.isError && <Alert type="error" message={(releases.error as Error).message} style={{ margin: 12 }} />}
            {releases.isLoading && <Spin style={{ display: 'block', margin: 16 }} />}
            {releases.data && !releases.data.length && <EmptyRow text="No production release requests are waiting." />}
            {releases.data?.map((r) => (
              <Row key={r.requestId} icon={<TagOutlined style={{ color: '#9a6700' }} />}>
                <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', alignItems: 'baseline' }}>
                  <Link to={`/repos/${r.repo}`} style={{ color: gh.muted }}>{r.repo}</Link>
                  <Link to={`/repos/${r.repo}?tab=prod`} style={{ color: gh.fg, fontWeight: 600 }}>{r.tag}</Link>
                  <code style={{ fontFamily: gh.mono, fontSize: 12, color: gh.muted }}>{shortSha(r.targetSha)}</code>
                </div>
                <Meta>
                  requested {ago(r.requestedAt)} by {r.requestedBy}
                  {r.requestedBy === me ? ' · needs approval from another member of release or admins' : ''}
                </Meta>
              </Row>
            ))}
          </ListBox>
        </div>
      </main>

      <aside style={{ flex: '1 1 280px', maxWidth: 360, padding: '24px 24px 24px 0', boxSizing: 'border-box' }}>
        <h3 style={{ fontSize: 14, fontWeight: 600, margin: '0 0 12px' }}>Latest notices</h3>
        {notices.isLoading && <Spin />}
        {notices.data && !notices.data.length && <div style={{ color: gh.muted, fontSize: 12 }}>No notices yet.</div>}
        <div style={{ display: 'flex', flexDirection: 'column' }}>
          {notices.data?.map((n) => (
            <div key={n.noticeId} style={{ position: 'relative', padding: '0 0 16px 16px', borderLeft: `2px solid ${gh.border}` }}>
              <span style={{ position: 'absolute', left: -5, top: 4, width: 8, height: 8, borderRadius: 8, background: LEVEL_COLOR[n.level] ?? gh.muted }} />
              <div style={{ color: gh.muted, fontSize: 12 }}>{ago(n.createdAt)}</div>
              <div style={{ fontSize: 14, fontWeight: 500 }}>
                {n.link ? <a href={n.link} style={{ color: gh.fg }}>{n.title}</a> : n.title}
              </div>
            </div>
          ))}
        </div>
        <Link to="/notifications" style={{ fontSize: 12 }}>View all notices →</Link>
      </aside>
    </div>
  );
}

/** 왼쪽: Top repositories(GitHub 대시보드 왼쪽 칸). */
function TopRepos({ repos, loading, total, canCreate }: { repos?: RepoLite[]; loading: boolean; total: number; canCreate: boolean }) {
  const [filter, setFilter] = useState('');
  const [all, setAll] = useState(false);
  const shown = (repos ?? []).filter((r) => r.full_name.toLowerCase().includes(filter.toLowerCase()));
  return (
    <div>
      <div style={{ display: 'flex', alignItems: 'center', marginBottom: 8 }}>
        <span style={{ flex: 1, fontWeight: 600 }}>Top repositories</span>
        {canCreate && <Link to="/repos/new"><GreenButton size="small" icon={<BookOutlined />}>New</GreenButton></Link>}
      </div>
      <Input size="small" placeholder="Find a repository…" value={filter} onChange={(e) => setFilter(e.target.value)} style={{ marginBottom: 8 }} />
      {loading && <Spin size="small" />}
      {repos && !repos.length && <div style={{ color: gh.muted, fontSize: 12 }}>No repositories yet.</div>}
      <ul style={{ listStyle: 'none', margin: 0, padding: 0 }}>
        {shown.slice(0, all ? shown.length : 7).map((r) => (
          <li key={r.id} style={{ padding: '6px 0', display: 'flex', gap: 8, alignItems: 'center' }}>
            <span style={{ width: 16, height: 16, borderRadius: 16, background: gh.subtle, border: `1px solid ${gh.border}`, flex: 'none' }} />
            <Link to={`/repos/${r.full_name}`} style={{ color: gh.fg, fontWeight: 600, fontSize: 14, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{r.full_name}</Link>
          </li>
        ))}
      </ul>
      {!all && shown.length > 7 && <Button type="link" size="small" style={{ padding: 0 }} onClick={() => setAll(true)}>Show more</Button>}
      {total > (repos?.length ?? 0) && <div><Link to="/repos" style={{ fontSize: 12 }}>All repositories ({total})</Link></div>}
    </div>
  );
}

/** 처음 쓰는 사람용 안내(GitHub "Start a new project"/"Learn Git" 자리). 닫으면 이 브라우저에서 다시 안 보인다. */
function GettingStarted({ repo, onDismiss }: { repo?: string; onDismiss: () => void }) {
  const steps: { title: string; body: ReactNode; guide: string }[] = [
    { title: 'Clone a repository', body: <>Copy the clone URL from a repository's <b>Code</b> tab and run <code>git clone</code>. Your PC only needs git.</>, guide: 'git-clone' },
    { title: 'Work on your own branch', body: <>Push to a <code>feature/*</code> branch. The server applies your DB changes to your personal schema and runs the checks.</>, guide: 'git-push' },
    { title: 'Open a pull request into dev', body: <>Reviewers approve it, then the pipeline applies it to the shared work schema and the development DB.</>, guide: 'pull-requests' },
    { title: 'Request a production release', body: <>From <b>Deployments</b>, request a release of main. Someone else in release or admins approves it and the tag is created.</>, guide: 'production-release' },
  ];
  return (
    <section style={{ position: 'relative', border: `1px solid ${gh.border}`, borderRadius: 6, padding: '16px 20px', background: '#fff' }}>
      <Button type="text" size="small" icon={<CloseOutlined />} onClick={onDismiss} aria-label="Dismiss" style={{ position: 'absolute', top: 8, right: 8 }} />
      <div style={{ fontWeight: 600, fontSize: 16, marginBottom: 4 }}>Getting started</div>
      <div style={{ color: gh.muted, marginBottom: 12 }}>How a change moves from your PC to production.</div>
      <ol style={{ margin: 0, paddingLeft: 0, listStyle: 'none', display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: 12 }}>
        {steps.map((s, i) => (
          <li key={s.title} style={{ border: `1px solid ${gh.border}`, borderRadius: 6, padding: 12, background: gh.subtle }}>
            <div style={{ display: 'flex', gap: 6, alignItems: 'center', fontWeight: 600, marginBottom: 6 }}>
              <span style={{ width: 20, height: 20, borderRadius: 20, background: gh.accent, color: '#fff', fontSize: 12, display: 'inline-flex', alignItems: 'center', justifyContent: 'center' }}>{i + 1}</span>
              {s.title}
            </div>
            <div style={{ fontSize: 12, color: gh.muted, lineHeight: 1.5 }}>{s.body}</div>
            <Link to={`/guides/${s.guide}`} style={{ fontSize: 12 }}>Read the guide →</Link>
          </li>
        ))}
      </ol>
      <div style={{ marginTop: 12, fontSize: 12 }}><Link to="/guides">All Git Guides</Link></div>
      {repo && <div style={{ marginTop: 4, fontSize: 12 }}><CheckCircleFilled style={{ color: gh.success }} /> Start with <Link to={`/repos/${repo}`}>{repo}</Link></div>}
    </section>
  );
}

type ListQ = ReturnType<typeof useGList<Found>>;

function Section({ icon, title, more, q, empty, pulls }: { icon: ReactNode; title: string; more: string; q: ListQ; empty: string; pulls?: boolean }) {
  return (
    <ListBox icon={icon} title={title} count={q.data?.total} more={more}>
      {q.isError && <Alert type="error" message={(q.error as Error).message} style={{ margin: 12 }} />}
      {q.isLoading && <Spin style={{ display: 'block', margin: 16 }} />}
      {q.data && !q.data.items.length && <EmptyRow text={empty} />}
      {q.data?.items.map((it) => {
        const repo = it.repository?.full_name ?? '';
        return (
          <Row key={it.id} icon={pulls ? <PullRequestOutlined style={{ color: '#1a7f37' }} /> : <ExclamationCircleOutlined style={{ color: '#1a7f37' }} />}>
            <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', alignItems: 'baseline' }}>
              <Link to={`/repos/${repo}`} style={{ color: gh.muted }}>{repo}</Link>
              <Link to={`/repos/${repo}/${pulls ? 'pulls' : 'issues'}/${it.number}`} style={{ color: gh.fg, fontWeight: 600 }}>{it.title}</Link>
            </div>
            <Meta>#{it.number} opened {ago(it.created_at)} by {it.user.login}{it.comments > 0 ? ` · ${plural(it.comments, 'comment')}` : ''}</Meta>
          </Row>
        );
      })}
    </ListBox>
  );
}

function ListBox({ icon, title, count, more, children }: { icon: ReactNode; title: string; count?: number; more?: string; children: ReactNode }) {
  return (
    <section style={{ border: `1px solid ${gh.border}`, borderRadius: 6, overflow: 'hidden', background: '#fff' }}>
      <div style={{ display: 'flex', alignItems: 'center', gap: 8, padding: '10px 16px', background: gh.subtle, borderBottom: `1px solid ${gh.border}` }}>
        <span style={{ color: gh.muted }}>{icon}</span>
        <span style={{ fontWeight: 600, flex: 1 }}>{title}</span>
        <Count n={count} />
        {more && <Link to={more} style={{ fontSize: 12 }}>View all</Link>}
      </div>
      {children}
    </section>
  );
}

function Row({ icon, children }: { icon: ReactNode; children: ReactNode }) {
  return (
    <div style={{ display: 'flex', gap: 12, padding: '10px 16px', borderBottom: `1px solid ${gh.border}` }}>
      <span style={{ marginTop: 2 }}>{icon}</span>
      <div style={{ flex: 1, minWidth: 0 }}>{children}</div>
    </div>
  );
}

const Meta = ({ children }: { children: ReactNode }) => <div style={{ color: gh.muted, fontSize: 12, marginTop: 4 }}>{children}</div>;
const EmptyRow = ({ text }: { text: string }) => <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={text} style={{ margin: '16px 0' }} />;
