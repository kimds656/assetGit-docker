import { useQuery } from '@tanstack/react-query';
import { Alert, Breadcrumb, Button, Card, Dropdown, Empty, Select, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api } from '../../api/client';
import { Page, firstLine, fmtTime, shortSha } from '../../util/format';
import { isPortalAdmin, useSession } from '../../store/session';
import BranchesTab from './BranchesTab';
import QuickSetup from './QuickSetup';
import SettingsTab from './SettingsTab';
import IssuesTab from './IssuesTab';
import ReleasesTab from './ReleasesTab';
import ProdReleaseTab from './ProdReleaseTab';
import WikiTab from './WikiTab';
import ProjectsTab from './ProjectsTab';
import ActivityTab, { repoFeedPath } from './ActivityTab';
import WorkflowsPanel from './WorkflowsPanel';
import WatchStar from './WatchStar';
import type { ReactNode } from 'react';
import {
  BookOutlined, BranchesOutlined, FileOutlined, FolderFilled, CodeOutlined, DeploymentUnitOutlined, ExclamationCircleOutlined, EyeOutlined, HistoryOutlined,
  LineChartOutlined, PlayCircleOutlined, ProjectOutlined, PullRequestOutlined, SettingOutlined, StarOutlined, TagOutlined,
} from '@ant-design/icons';
import { Band, Count, SideItem, SideNav, SidebarLayout, UnderlineNav } from '../../layout/GhNav';
import { Label, gh } from '../../theme';
import type { IssueView } from './IssuesTab';

interface Repo {
  full_name: string; description: string; default_branch: string; html_url: string; clone_url: string; ssh_url: string; empty: boolean; archived?: boolean;
  has_issues?: boolean; has_wiki?: boolean; has_projects?: boolean; has_releases?: boolean; has_actions?: boolean; has_pull_requests?: boolean;
  open_issues_count?: number; open_pr_counter?: number; release_counter?: number; stars_count?: number; watchers_count?: number; forks_count?: number;
  permissions?: { admin: boolean; push: boolean; pull: boolean };
}
interface Branch { name: string; protected: boolean; commit: { id: string; message: string; timestamp: string; author?: { name: string; username?: string } } }
interface Entry { name: string; path: string; type: string; size: number }
interface Contents { type: 'dir' | 'file'; path: string; entries?: Entry[]; content?: string; binary?: boolean; tooLarge?: boolean; size?: number }
interface Commit { sha: string; commit: { message: string; author: { name: string; date: string } }; author?: { login: string } }
interface Run { id: number; display_title?: string; title?: string; status: string; conclusion?: string; head_branch?: string; event?: string; path?: string; run_number?: number; started_at?: string; created_at?: string; html_url?: string }

export const stateTag = (status?: string, conclusion?: string) => {
  const v = conclusion || status || '';
  const color = v === 'success' ? 'green' : v === 'failure' || v === 'error' ? 'red' : v === 'cancelled' || v === 'skipped' ? 'default' : 'blue';
  const label: Record<string, string> = { success: 'Success', failure: 'Failure', error: 'Error', cancelled: 'Cancelled', skipped: 'Skipped', running: 'In progress', waiting: 'Waiting', queued: 'Queued', pending: 'Pending', completed: 'Completed' };
  return <Tag color={color}>{label[v] ?? v}</Tag>;
};

/** SCM-110·120·130·200·400: 저장소 한 개의 코드·커밋·브랜치·PR·파이프라인. */
export default function RepoPage() {
  const { owner = '', repo = '' } = useParams();
  const [sp, setSp] = useSearchParams();
  const tab = sp.get('tab') ?? 'code';
  const base = `/repos/${owner}/${repo}`;
  const info = useQuery({ queryKey: ['repo', owner, repo], queryFn: () => api<Repo>(base) });
  const user = useSession((s) => s.user);
  // 브랜치는 50개씩 쪽으로 온다. 브랜치 화면의 분류(내 것·활성·오래됨)를 위해 모두 읽는다(최대 1,000개).
  const branches = useQuery({
    queryKey: ['branches', owner, repo],
    queryFn: async () => {
      const all: Branch[] = [];
      for (let page = 1; page <= 20; page++) {
        const r = await api<Page<Branch>>(`${base}/branches?page=${page}`);
        all.push(...r.items);
        if (r.items.length < 50 || all.length >= r.total) break;
      }
      return { items: all, total: all.length } as Page<Branch>;
    },
    enabled: info.data?.empty === false,
  });
  const canWrite = !!info.data?.permissions?.push && !info.data?.archived;
  const d = info.data;
  const branchNames = (branches.data?.items ?? []).map((b) => b.name);
  const ref = sp.get('ref') ?? info.data?.default_branch ?? '';

  const set = (k: string, v: string | null) => {
    const next = new URLSearchParams(sp);
    if (v === null || v === '') next.delete(k);
    else next.set(k, v);
    setSp(next, { replace: k !== 'tab' });
  };

  if (info.isError) return <div style={{ padding: 24 }}><Alert type="error" message={(info.error as Error).message} /></div>;

  // GitHub 저장소 탭 순서. 커밋·브랜치·릴리스는 Code 안의 화면이라 Code 탭이 켜진다.
  const top = ['commits', 'branches', 'releases'].includes(tab) ? 'code' : tab;
  const me = user?.giteaUsername ?? '';
  const view = sp.get('view') ?? '';
  const go = (t: string, v?: string) => { const n = new URLSearchParams(); n.set('tab', t); if (v) n.set('view', v); setSp(n); };
  const navItems = [
    { key: 'code', label: 'Code', icon: <CodeOutlined /> },
    ...(d?.has_issues !== false ? [{ key: 'issues', label: 'Issues', icon: <ExclamationCircleOutlined />, count: d?.open_issues_count }] : []),
    ...(d?.has_pull_requests !== false ? [{ key: 'pulls', label: 'Pull requests', icon: <PullRequestOutlined />, count: d?.open_pr_counter }] : []),
    ...(d?.has_actions !== false ? [{ key: 'runs', label: 'Actions', icon: <PlayCircleOutlined /> }] : []),
    ...(d?.has_projects !== false ? [{ key: 'projects', label: 'Projects', icon: <ProjectOutlined /> }] : []),
    ...(d?.has_wiki !== false ? [{ key: 'wiki', label: 'Wiki', icon: <BookOutlined /> }] : []),
    { key: 'prod', label: 'Deployments', icon: <DeploymentUnitOutlined /> },
    { key: 'activity', label: 'Insights', icon: <LineChartOutlined /> },
    ...(d?.permissions?.admin || isPortalAdmin(user) ? [{ key: 'settings', label: 'Settings', icon: <SettingOutlined /> }] : []),
  ];
  const issueSide = (kind: 'issues' | 'pulls'): SideItem[] => kind === 'issues'
    ? [{ key: '', label: 'Issues' }, { key: 'assigned', label: 'Assigned to me' }, { key: 'created', label: 'Created by me' }, { key: 'mentioned', label: 'Mentioned' },
      { divider: true }, { key: 'milestones', label: 'Milestones' }, { key: 'labels', label: 'Labels' }]
    : [{ key: '', label: 'Pull requests' }, { key: 'created', label: 'Authored by me' }, { key: 'assigned', label: 'Assigned to me' }, { key: 'mentioned', label: 'Involves me' },
      { key: 'review', label: 'Review requests' }, { divider: true }, { key: 'milestones', label: 'Milestones' }, { key: 'labels', label: 'Labels' }];
  const who = (v: string): Record<string, string> | undefined =>
    v === 'assigned' ? { assigned_by: me } : v === 'created' ? { created_by: me } : v === 'mentioned' ? { mentioned_by: me } : v === 'review' ? { review_requested: 'true' } : undefined;
  const page = (children: ReactNode) => <div style={{ padding: '24px 32px', maxWidth: 1280, margin: '0 auto', boxSizing: 'border-box' }}>{children}</div>;

  let body: ReactNode;
  if (top === 'code') {
    const sub = tab === 'commits' ? <CommitsTab base={base} owner={owner} repo={repo} refName={ref} branches={branches.data?.items ?? []} onRef={(r) => set('ref', r)} />
      : tab === 'branches' ? <BranchesTab owner={owner} repo={repo} canWrite={canWrite} branches={branches.data?.items ?? []} loading={branches.isLoading} defaultBranch={d?.default_branch} onOpen={(r) => { const n = new URLSearchParams(); n.set('tab', 'code'); n.set('ref', r); setSp(n); }} />
      : tab === 'releases' ? <ReleasesTab owner={owner} repo={repo} canWrite={canWrite} branches={branchNames} />
      : null;
    body = page(
      <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap', paddingBottom: 16, borderBottom: `1px solid ${gh.border}` }}>
          <span style={{ fontSize: 20, fontWeight: 600 }}>{repo}</span>
          {d && <Label>{d.archived ? 'Public archive' : (d as { private?: boolean }).private ? 'Private' : 'Internal'}</Label>}
          <span style={{ flex: 1 }} />
          {d && <WatchStar owner={owner} repo={repo} stars={d.stars_count} watchers={d.watchers_count} />}
        </div>
        {sub ? <>{sub}</> : (
          <div style={{ display: 'flex', gap: 24, flexWrap: 'wrap', alignItems: 'flex-start' }}>
            <div style={{ flex: '999 1 600px', minWidth: 0, display: 'flex', flexDirection: 'column', gap: 12 }}>
              {!d?.empty && (
                <div style={{ display: 'flex', gap: 16, flexWrap: 'wrap' }}>
                  <a onClick={() => go('branches')}><BranchesOutlined /> <b>{branchNames.length}</b> Branches</a>
                  <a onClick={() => go('releases')}><TagOutlined /> Tags</a>
                  <a onClick={() => set('tab', 'commits')}><HistoryOutlined /> Commits</a>
                </div>
              )}
              {d?.empty
                ? <QuickSetup owner={owner} repo={repo} cloneUrl={d.clone_url} sshUrl={d.ssh_url} defaultBranch={d.default_branch} isAdmin={isPortalAdmin(user)} />
                : <CodeTab canWrite={canWrite} base={base} owner={owner} repo={repo} refName={ref} branches={branches.data?.items ?? []} path={sp.get('path') ?? ''} onRef={(r) => set('ref', r)} onPath={(p) => set('path', p)} />}
            </div>
            <aside style={{ flex: '1 1 280px', maxWidth: 320, display: 'flex', flexDirection: 'column', gap: 16 }}>
              <SideBox title="About">
                <div style={{ color: d?.description ? gh.fg : gh.muted, fontStyle: d?.description ? 'normal' : 'italic' }}>{d?.description || 'No description provided.'}</div>
                {d && <Typography.Text copyable={{ text: d.clone_url }} style={{ fontSize: 12, color: gh.muted, wordBreak: 'break-all' }}>{d.clone_url}</Typography.Text>}
                <a onClick={() => go('activity')}><LineChartOutlined /> Activity</a>
                <span style={{ color: gh.muted }}><StarOutlined /> {d?.stars_count ?? 0} stars · <EyeOutlined /> {d?.watchers_count ?? 0} watching</span>
              </SideBox>
              {d?.has_releases !== false && (
                <SideBox title={<>Releases <Count n={d?.release_counter ?? 0} /></>}>
                  <a onClick={() => go('releases')}>{d?.release_counter ? 'See all releases' : 'No releases published'}</a>
                </SideBox>
              )}
              <SideBox title="Deployments">
                <a onClick={() => go('prod')}>production — request or approve a release</a>
              </SideBox>
            </aside>
          </div>
        )}
      </div>,
    );
  } else if (top === 'issues' || top === 'pulls') {
    const v = ['milestones', 'labels'].includes(view) ? view as IssueView : 'issues';
    body = (
      <SidebarLayout side={<SideNav items={issueSide(top)} active={view} onSelect={(k) => go(['milestones', 'labels'].includes(k) ? 'issues' : top, k)} />}>
        <IssuesTab owner={owner} repo={repo} canWrite={canWrite} view={v} who={who(view)} type={top} />
      </SidebarLayout>
    );
  } else if (top === 'runs') {
    body = (
      <SidebarLayout side={<SideNav items={[{ key: '', label: 'All workflows', icon: <PlayCircleOutlined /> }]} active="" onSelect={() => go('runs')} />}>
        <Typography.Title level={4} style={{ marginTop: 0, fontSize: 20 }}>All workflows</Typography.Title>
        <WorkflowsPanel owner={owner} repo={repo} canWrite={canWrite} branches={branchNames} defaultBranch={d?.default_branch} />
        <RunsTab base={base} />
      </SidebarLayout>
    );
  } else if (top === 'prod') {
    body = (
      <SidebarLayout side={<SideNav items={[{ group: 'Environments' }, { key: 'production', label: 'production', icon: <DeploymentUnitOutlined /> }]} active="production" onSelect={() => go('prod')} />}>
        <ProdReleaseTab owner={owner} repo={repo} />
      </SidebarLayout>
    );
  } else if (top === 'activity') {
    body = (
      <SidebarLayout side={<SideNav items={[{ key: 'pulse', label: 'Pulse', icon: <LineChartOutlined /> }]} active="pulse" onSelect={() => go('activity')} />}>
        <Typography.Title level={4} style={{ marginTop: 0, fontSize: 20 }}>Pulse</Typography.Title>
        <ActivityTab path={repoFeedPath(owner, repo)} />
      </SidebarLayout>
    );
  } else if (top === 'projects') {
    body = page(<ProjectsTab base={`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}`} repoBase={`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}`} canWrite={canWrite} />);
  } else if (top === 'wiki') {
    body = page(<WikiTab owner={owner} repo={repo} canWrite={canWrite} />);
  } else if (top === 'settings' && (d?.permissions?.admin || isPortalAdmin(user))) {
    body = page(<SettingsTab owner={owner} repo={repo} isPortalAdmin={isPortalAdmin(user)} branches={branchNames} archived={d?.archived} />);
  } else {
    body = page(<Alert type="info" message="Not available" />);
  }

  return (
    <>
      <Band><UnderlineNav items={navItems} active={top} onSelect={(k) => go(k)} /></Band>
      {d?.archived && <Alert banner type="warning" message="This repository has been archived. It is now read-only." />}
      {body}
    </>
  );
}

function SideBox({ title, children }: { title: ReactNode; children: ReactNode }) {
  return (
    <section style={{ display: 'flex', flexDirection: 'column', gap: 8, paddingBottom: 16, borderBottom: `1px solid ${gh.border}` }}>
      <h2 style={{ margin: 0, fontSize: 16, fontWeight: 600 }}>{title}</h2>
      {children}
    </section>
  );
}


function RefSelect({ refName, branches, onRef }: { refName: string; branches: Branch[]; onRef: (r: string) => void }) {
  return (
    <Select
      style={{ width: 240 }}
      value={refName || undefined}
      onChange={onRef}
      showSearch
      options={branches.map((b) => ({ value: b.name, label: b.name }))}
      placeholder="Branch"
    />
  );
}

function CodeTab(props: { canWrite: boolean; base: string; owner: string; repo: string; refName: string; branches: Branch[]; path: string; onRef: (r: string) => void; onPath: (p: string) => void }) {
  const { base, refName, path, onPath } = props;
  const q = new URLSearchParams();
  if (path) q.set('path', path);
  if (refName) q.set('ref', refName);
  const contents = useQuery({
    queryKey: ['contents', base, refName, path],
    queryFn: () => api<Contents>(`${base}/contents?${q}`),
    enabled: !!refName,
  });
  const parts = path ? path.split('/') : [];
  const nav = useNavigate();

  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Space wrap>
        <RefSelect refName={refName} branches={props.branches} onRef={props.onRef} />
        {props.canWrite && (
          <Dropdown menu={{ items: [{ key: 'upload', label: 'Upload files' }], onClick: () => nav(`/repos/${props.owner}/${props.repo}/upload?ref=${encodeURIComponent(refName)}${path ? `&path=${encodeURIComponent(contents.data?.type === 'dir' ? path : path.split('/').slice(0, -1).join('/'))}` : ''}`) }}>
            <Button>Add file ▾</Button>
          </Dropdown>
        )}
        <Breadcrumb
          items={[
            { title: <a onClick={() => onPath('')}>{props.repo}</a> },
            ...parts.map((p, i) => ({ title: i === parts.length - 1 ? p : <a onClick={() => onPath(parts.slice(0, i + 1).join('/'))}>{p}</a> })),
          ]}
        />
      </Space>
      {contents.isError && <Alert type="error" message={(contents.error as Error).message} />}
      {contents.data?.type === 'dir' && (
        <Table<Entry>
          rowKey="path"
          size="small"
          pagination={false}
          loading={contents.isLoading}
          dataSource={[...(contents.data.entries ?? [])].sort((a, b) => (a.type === b.type ? a.name.localeCompare(b.name) : a.type === 'dir' ? -1 : 1))}
          onRow={(r) => ({ onClick: () => onPath(r.path), style: { cursor: 'pointer' } })}
          columns={[
            { title: 'Name', dataIndex: 'name', render: (v, r) => (r.type === 'dir' ? <><FolderFilled style={{ color: '#54aeff' }} /> {v}</> : <><FileOutlined style={{ color: gh.muted }} /> {v}</>) },
            { title: 'Size', dataIndex: 'size', width: 120, render: (v, r) => (r.type === 'dir' ? '' : `${v.toLocaleString()} B`) },
          ]}
        />
      )}
      {contents.data?.type === 'file' && (
        <Card size="small" title={contents.data.path} extra={<Link to={`?tab=commits&ref=${encodeURIComponent(refName)}&path=${encodeURIComponent(contents.data.path)}`}>History</Link>}>
          {contents.data.tooLarge && <Empty description="File is too large to display (over 1 MB)." />}
          {contents.data.binary && <Empty description="Binary or non-UTF-8 file." />}
          {contents.data.content !== undefined && (
            <pre style={{ margin: 0, fontSize: 12, overflowX: 'auto', whiteSpace: 'pre' }}>{contents.data.content}</pre>
          )}
        </Card>
      )}
      {!refName && <Empty description="This repository is empty." />}
    </Space>
  );
}

function CommitsTab(props: { base: string; owner: string; repo: string; refName: string; branches: Branch[]; onRef: (r: string) => void }) {
  const [sp] = useSearchParams();
  const path = sp.get('path') ?? '';
  const [page, setPage] = useState(1);
  const q = new URLSearchParams({ page: String(page) });
  if (props.refName) q.set('sha', props.refName);
  if (path) q.set('path', path);
  const commits = useQuery({ queryKey: ['commits', props.base, props.refName, path, page], queryFn: () => api<Page<Commit>>(`${props.base}/commits?${q}`), enabled: !!props.refName });
  const nav = useNavigate();
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Space>
        <RefSelect refName={props.refName} branches={props.branches} onRef={props.onRef} />
        {path && <Tag>{path}</Tag>}
      </Space>
      {commits.isError && <Alert type="error" message={(commits.error as Error).message} />}
      <Table<Commit>
        rowKey="sha"
        size="small"
        loading={commits.isLoading}
        dataSource={commits.data?.items}
        pagination={{ current: page, pageSize: 30, total: commits.data?.total, onChange: setPage }}
        onRow={(r) => ({ onClick: () => nav(`/repos/${props.owner}/${props.repo}/commits/${r.sha}`), style: { cursor: 'pointer' } })}
        columns={[
          { title: 'Message', render: (_, r) => <Link to={`/repos/${props.owner}/${props.repo}/commits/${r.sha}`} onClick={(e) => e.stopPropagation()} style={{ color: gh.fg, fontWeight: 600 }}>{firstLine(r.commit.message)}</Link> },
          { title: 'Author', width: 160, render: (_, r) => r.author?.login ?? r.commit.author.name },
          { title: 'Date', width: 160, render: (_, r) => fmtTime(r.commit.author.date) },
          { title: 'Commit', width: 120, render: (_, r) => <Typography.Text code>{shortSha(r.sha)}</Typography.Text> },
        ]}
      />
    </Space>
  );
}

function RunsTab({ base }: { base: string }) {
  const [page, setPage] = useState(1);
  const runs = useQuery({ queryKey: ['runs', base, page], queryFn: () => api<Page<Run>>(`${base}/actions/runs?page=${page}`) });
  return (
    <>
      {runs.isError && <Alert type="error" message={(runs.error as Error).message} style={{ marginBottom: 12 }} />}
      <Table<Run>
        rowKey="id"
        size="small"
        loading={runs.isLoading}
        dataSource={runs.data?.items}
        pagination={{ current: page, pageSize: 20, total: runs.data?.total, onChange: setPage }}
        locale={{ emptyText: 'No workflow runs yet' }}
        columns={[
          { title: '#', width: 70, render: (_, r) => r.run_number ?? r.id },
          { title: 'Run', render: (_, r) => r.display_title ?? r.title },
          { title: 'Workflow', width: 200, render: (_, r) => (r.path ?? '').split('@')[0].split('/').pop() },
          { title: 'Branch', width: 180, dataIndex: 'head_branch' },
          { title: 'Event', width: 120, dataIndex: 'event' },
          { title: 'Status', width: 100, render: (_, r) => stateTag(r.status, r.conclusion) },
          { title: 'Started', width: 160, render: (_, r) => fmtTime(r.started_at ?? r.created_at) },
        ]}
      />
    </>
  );
}
