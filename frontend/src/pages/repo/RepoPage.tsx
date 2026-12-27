import { useQuery } from '@tanstack/react-query';
import { Alert, Breadcrumb, Button, Card, Dropdown, Empty, Radio, Select, Space, Table, Tabs, Tag, Typography } from 'antd';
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
interface Pull { number: number; title: string; state: string; merged: boolean; user: { login: string }; head: { ref: string }; base: { ref: string }; updated_at: string }
interface Run { id: number; display_title?: string; title?: string; status: string; conclusion?: string; head_branch?: string; event?: string; path?: string; run_number?: number; started_at?: string; created_at?: string; html_url?: string }

export const stateTag = (status?: string, conclusion?: string) => {
  const v = conclusion || status || '';
  const color = v === 'success' ? 'green' : v === 'failure' || v === 'error' ? 'red' : v === 'cancelled' || v === 'skipped' ? 'default' : 'blue';
  const label: Record<string, string> = { success: '성공', failure: '실패', error: '오류', cancelled: '취소', skipped: '건너뜀', running: '실행 중', waiting: '대기', queued: '대기', pending: '대기', completed: '완료' };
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

  if (info.isError) return <Alert type="error" message={(info.error as Error).message} />;

  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Space align="baseline" wrap>
        <Typography.Title level={4} style={{ margin: 0 }}>{info.data?.full_name ?? `${owner}/${repo}`}</Typography.Title>
        <Typography.Text type="secondary">{info.data?.description}</Typography.Text>
        {d?.archived && <Tag color="orange">보관됨(읽기 전용)</Tag>}
        {d && <WatchStar owner={owner} repo={repo} stars={d.stars_count} watchers={d.watchers_count} />}
        {info.data && (
          <Typography.Text copyable={{ text: info.data.clone_url }} type="secondary" style={{ fontSize: 12 }}>
            {info.data.clone_url}
          </Typography.Text>
        )}
      </Space>
      <Tabs
        activeKey={tab}
        onChange={(k) => set('tab', k)}
        items={[
          { key: 'code', label: '코드', children: info.data?.empty
            ? <QuickSetup owner={owner} repo={repo} cloneUrl={info.data.clone_url} sshUrl={info.data.ssh_url} defaultBranch={info.data.default_branch} isAdmin={isPortalAdmin(user)} />
            : <CodeTab canWrite={canWrite} base={base} owner={owner} repo={repo} refName={ref} branches={branches.data?.items ?? []} path={sp.get('path') ?? ''} onRef={(r) => set('ref', r)} onPath={(p) => set('path', p)} /> },
          { key: 'commits', label: '커밋', children: <CommitsTab base={base} owner={owner} repo={repo} refName={ref} branches={branches.data?.items ?? []} onRef={(r) => set('ref', r)} /> },
          { key: 'branches', label: '브랜치', children: <BranchesTab owner={owner} repo={repo} canWrite={canWrite} branches={branches.data?.items ?? []} loading={branches.isLoading} defaultBranch={info.data?.default_branch} onOpen={(r) => { const n = new URLSearchParams(sp); n.set('tab', 'code'); n.set('ref', r); n.delete('path'); setSp(n); }} /> },
          ...(d?.has_issues !== false ? [{ key: 'issues', label: <>이슈 <Counter n={d?.open_issues_count} /></>, children: <IssuesTab owner={owner} repo={repo} canWrite={canWrite} /> }] : []),
          ...(d?.has_pull_requests !== false ? [{ key: 'pulls', label: <>PR <Counter n={d?.open_pr_counter} /></>, children: <PullsTab base={base} owner={owner} repo={repo} /> }] : []),
          ...(d?.has_actions !== false ? [{ key: 'runs', label: '파이프라인', children: <>
            <WorkflowsPanel owner={owner} repo={repo} canWrite={canWrite} branches={branchNames} defaultBranch={d?.default_branch} />
            <RunsTab base={base} />
          </> }] : []),
          ...(d?.has_projects !== false ? [{ key: 'projects', label: '프로젝트', children: <ProjectsTab base={`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}`} repoBase={`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}`} canWrite={canWrite} /> }] : []),
          ...(d?.has_wiki !== false ? [{ key: 'wiki', label: '위키', children: <WikiTab owner={owner} repo={repo} canWrite={canWrite} /> }] : []),
          ...(d?.has_releases !== false ? [{ key: 'releases', label: <>릴리스 <Counter n={d?.release_counter} /></>, children: <ReleasesTab owner={owner} repo={repo} canWrite={canWrite} branches={branchNames} /> }] : []),
          { key: 'prod', label: '운영 반영', children: <ProdReleaseTab owner={owner} repo={repo} /> },
          { key: 'activity', label: '활동', children: <ActivityTab path={repoFeedPath(owner, repo)} /> },
          ...(d?.permissions?.admin || isPortalAdmin(user)
            ? [{ key: 'settings', label: '설정', children: <SettingsTab owner={owner} repo={repo} isPortalAdmin={isPortalAdmin(user)} branches={branchNames} archived={d?.archived} /> }]
            : []),
        ]}
      />
    </Space>
  );
}

const Counter = ({ n }: { n?: number }) => (n ? <span style={{ marginLeft: 4, padding: '0 6px', borderRadius: 10, background: '#eff2f5', fontSize: 12 }}>{n}</span> : null);

function RefSelect({ refName, branches, onRef }: { refName: string; branches: Branch[]; onRef: (r: string) => void }) {
  return (
    <Select
      style={{ width: 240 }}
      value={refName || undefined}
      onChange={onRef}
      showSearch
      options={branches.map((b) => ({ value: b.name, label: b.name }))}
      placeholder="브랜치"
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
          <Dropdown menu={{ items: [{ key: 'upload', label: '파일 올리기' }], onClick: () => nav(`/repos/${props.owner}/${props.repo}/upload?ref=${encodeURIComponent(refName)}${path ? `&path=${encodeURIComponent(contents.data?.type === 'dir' ? path : path.split('/').slice(0, -1).join('/'))}` : ''}`) }}>
            <Button>파일 추가 ▾</Button>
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
            { title: '이름', dataIndex: 'name', render: (v, r) => (r.type === 'dir' ? `📁 ${v}` : v) },
            { title: '크기', dataIndex: 'size', width: 120, render: (v, r) => (r.type === 'dir' ? '' : `${v.toLocaleString()} B`) },
          ]}
        />
      )}
      {contents.data?.type === 'file' && (
        <Card size="small" title={contents.data.path} extra={<Link to={`?tab=commits&ref=${encodeURIComponent(refName)}&path=${encodeURIComponent(contents.data.path)}`}>이 파일의 커밋</Link>}>
          {contents.data.tooLarge && <Empty description="파일이 커서(1MB 초과) 화면에 보이지 않습니다." />}
          {contents.data.binary && <Empty description="글자 파일이 아니거나 UTF-8 이 아닙니다." />}
          {contents.data.content !== undefined && (
            <pre style={{ margin: 0, fontSize: 12, overflowX: 'auto', whiteSpace: 'pre' }}>{contents.data.content}</pre>
          )}
        </Card>
      )}
      {!refName && <Empty description="브랜치가 없습니다(빈 저장소)." />}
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
          { title: '메시지', render: (_, r) => firstLine(r.commit.message) },
          { title: '작성자', width: 160, render: (_, r) => r.author?.login ?? r.commit.author.name },
          { title: '시각', width: 160, render: (_, r) => fmtTime(r.commit.author.date) },
          { title: '커밋', width: 120, render: (_, r) => <Typography.Text code>{shortSha(r.sha)}</Typography.Text> },
        ]}
      />
    </Space>
  );
}

function PullsTab({ base, owner, repo }: { base: string; owner: string; repo: string }) {
  const [state, setState] = useState('open');
  const [page, setPage] = useState(1);
  const pulls = useQuery({ queryKey: ['pulls', base, state, page], queryFn: () => api<Page<Pull>>(`${base}/pulls?state=${state}&page=${page}`) });
  const nav = useNavigate();
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Space>
        <Radio.Group value={state} onChange={(e) => { setState(e.target.value); setPage(1); }} optionType="button"
          options={[{ value: 'open', label: '열림' }, { value: 'closed', label: '닫힘' }, { value: 'all', label: '전체' }]} />
        <Button type="primary" onClick={() => nav(`/repos/${owner}/${repo}/pulls/new`)}>PR 만들기</Button>
      </Space>
      {pulls.isError && <Alert type="error" message={(pulls.error as Error).message} />}
      <Table<Pull>
        rowKey="number"
        size="small"
        loading={pulls.isLoading}
        dataSource={pulls.data?.items}
        pagination={{ current: page, pageSize: 20, total: pulls.data?.total, onChange: setPage }}
        onRow={(r) => ({ onClick: () => nav(`/repos/${owner}/${repo}/pulls/${r.number}`), style: { cursor: 'pointer' } })}
        columns={[
          { title: '#', dataIndex: 'number', width: 70 },
          { title: '제목', dataIndex: 'title' },
          { title: '상태', width: 90, render: (_, r) => (r.merged ? <Tag color="purple">병합됨</Tag> : r.state === 'open' ? <Tag color="green">열림</Tag> : <Tag>닫힘</Tag>) },
          { title: '브랜치', width: 260, render: (_, r) => `${r.base.ref} ← ${r.head.ref}` },
          { title: '작성자', width: 120, render: (_, r) => r.user.login },
          { title: '바뀐 시각', width: 160, render: (_, r) => fmtTime(r.updated_at) },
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
        locale={{ emptyText: '실행 기록이 없습니다' }}
        columns={[
          { title: '#', width: 70, render: (_, r) => r.run_number ?? r.id },
          { title: '제목', render: (_, r) => r.display_title ?? r.title },
          { title: '워크플로', width: 200, render: (_, r) => (r.path ?? '').split('@')[0].split('/').pop() },
          { title: '브랜치', width: 180, dataIndex: 'head_branch' },
          { title: '계기', width: 120, dataIndex: 'event' },
          { title: '결과', width: 100, render: (_, r) => stateTag(r.status, r.conclusion) },
          { title: '시작', width: 160, render: (_, r) => fmtTime(r.started_at ?? r.created_at) },
        ]}
      />
    </>
  );
}
