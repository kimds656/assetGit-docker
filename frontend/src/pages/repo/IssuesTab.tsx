import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, ColorPicker, DatePicker, Empty, Form, Input, Modal, Pagination, Popconfirm, Progress, Radio, Select, Space, Spin, Table, Tag, Typography } from 'antd';
import { ExclamationCircleOutlined, PullRequestOutlined } from '@ant-design/icons';
import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import dayjs from 'dayjs';
import { GIssue, GLabel, GMilestone, enc, g, useGList } from '../../api/gitea';
import { GreenButton, gh } from '../../theme';
import { ago, fmtTime, plural } from '../../util/format';

export const LabelTag = ({ l }: { l: GLabel }) => (
  <Tag color={`#${l.color.replace('#', '')}`} style={{ borderRadius: 12 }}>{l.name}</Tag>
);

export type IssueView = 'issues' | 'labels' | 'milestones';

/** 이슈(GitHub Issues): 목록·라벨·마일스톤. 어느 것을 볼지는 저장소 화면의 왼쪽 메뉴가 정한다. */
export default function IssuesTab({ owner, repo, canWrite, view = 'issues', who, type = 'issues' }: {
  owner: string; repo: string; canWrite: boolean; view?: IssueView; who?: Record<string, string>; type?: 'issues' | 'pulls';
}) {
  if (view === 'labels') return <Labels base={`/repos/${enc(owner)}/${enc(repo)}/labels`} canWrite={canWrite} />;
  if (view === 'milestones') return <Milestones owner={owner} repo={repo} canWrite={canWrite} />;
  return <IssueList key={`${type}-${JSON.stringify(who ?? {})}`} owner={owner} repo={repo} who={who} type={type} />;
}

interface Found extends GIssue { repository?: { full_name: string }; pull_request?: { merged?: boolean } | null }

/** GitHub 이슈·PR 목록 상자: 위에 검색칸, 회색 머리줄(Open·Closed + 필터), 한 줄에 하나. */
function IssueList({ owner, repo, who, type }: { owner: string; repo: string; who?: Record<string, string>; type: 'issues' | 'pulls' }) {
  const nav = useNavigate();
  const [state, setState] = useState('open');
  const [q, setQ] = useState('');
  const [labels, setLabels] = useState<string[]>([]);
  const [milestone, setMilestone] = useState<string>();
  const [page, setPage] = useState(1);
  const base = `/repos/${enc(owner)}/${enc(repo)}`;
  const pulls = type === 'pulls';
  const p = new URLSearchParams({ type, state, page: String(page), limit: '25' });
  if (q) p.set('q', q);
  if (labels.length) p.set('labels', labels.join(','));
  if (milestone) p.set('milestones', milestone);
  // 리뷰 요청은 저장소 목록 API 에 조건이 없어 전체 검색 API 로 찾고 이 저장소만 남긴다.
  const review = !!who?.review_requested;
  let path = `${base}/issues?${p}`;
  if (review) {
    const r = new URLSearchParams({ type, state, review_requested: 'true', owner, limit: '50' });
    if (q) r.set('q', q);
    path = `/repos/issues/search?${r}`;
  } else if (who) {
    Object.entries(who).forEach(([k, v]) => p.set(k, v));
    path = `${base}/issues?${p}`;
  }
  const issues = useGList<Found>(path);
  const rows = review ? (issues.data?.items ?? []).filter((i) => i.repository?.full_name === `${owner}/${repo}`) : issues.data?.items;
  const allLabels = useGList<GLabel>(`${base}/labels?limit=100`);
  const ms = useGList<GMilestone>(`${base}/milestones?state=all&limit=100`);
  const word = pulls ? 'pull requests' : 'issues';
  const filterBtn = { border: 0, background: 'none', color: gh.muted, padding: 0, cursor: 'pointer', font: 'inherit' } as const;
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap' }}>
        <Typography.Title level={4} style={{ margin: 0, fontSize: 20 }}>{pulls ? 'Pull requests' : 'Issues'}</Typography.Title>
        <GreenButton onClick={() => nav(`/repos/${owner}/${repo}/${pulls ? 'pulls' : 'issues'}/new`)}>{pulls ? 'New pull request' : 'New issue'}</GreenButton>
      </div>
      <Input.Search allowClear placeholder={`Search all ${word}`} addonBefore={`is:${pulls ? 'pr' : 'issue'} state:${state}`} onSearch={(v) => { setQ(v); setPage(1); }} />
      <section style={{ border: `1px solid ${gh.border}`, borderRadius: 6, overflow: 'hidden' }}>
        <div style={{ background: gh.subtle, borderBottom: `1px solid ${gh.border}`, padding: '8px 16px', display: 'flex', alignItems: 'center', gap: 16, flexWrap: 'wrap' }}>
          {(['open', 'closed'] as const).map((st) => (
            <button key={st} type="button" onClick={() => { setState(st); setPage(1); }} style={{ ...filterBtn, color: state === st ? gh.fg : gh.muted, fontWeight: state === st ? 600 : 400 }}>
              {st === 'open' ? 'Open' : 'Closed'}
            </button>
          ))}
          <span style={{ flex: 1 }} />
          <Select mode="multiple" variant="borderless" placeholder="Label" style={{ minWidth: 110 }} value={labels} onChange={(v) => { setLabels(v); setPage(1); }}
            options={(allLabels.data?.items ?? []).map((l) => ({ value: l.name, label: l.name }))} />
          <Select allowClear variant="borderless" placeholder="Milestones" style={{ minWidth: 120 }} value={milestone} onChange={(v) => { setMilestone(v); setPage(1); }}
            options={(ms.data?.items ?? []).map((m) => ({ value: m.title, label: m.title }))} />
        </div>
        {issues.isError && <Alert type="error" message={(issues.error as Error).message} style={{ margin: 12 }} />}
        {issues.isLoading && <Spin style={{ display: 'block', margin: 24 }} />}
        {rows && !rows.length && <Empty style={{ margin: 32 }} description={`No ${word} matched your search`} />}
        {rows?.map((r) => {
          const merged = !!r.pull_request?.merged;
          const color = r.state === 'open' ? '#1a7f37' : merged || !pulls ? gh.done : gh.danger;
          return (
            <div key={r.id} onClick={() => nav(`/repos/${owner}/${repo}/${pulls ? 'pulls' : 'issues'}/${r.number}`)}
              style={{ display: 'flex', gap: 12, padding: '10px 16px', borderBottom: `1px solid ${gh.border}`, cursor: 'pointer' }}>
              <span style={{ color, marginTop: 3 }}>{pulls ? <PullRequestOutlined /> : <ExclamationCircleOutlined />}</span>
              <div style={{ flex: 1, minWidth: 0 }}>
                <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', alignItems: 'center' }}>
                  <Link to={`/repos/${owner}/${repo}/${pulls ? 'pulls' : 'issues'}/${r.number}`} onClick={(e) => e.stopPropagation()} style={{ fontWeight: 600, fontSize: 16, color: gh.fg }}>{r.title}</Link>
                  {r.labels.map((l) => <LabelTag key={l.id} l={l} />)}
                </div>
                <div style={{ color: gh.muted, fontSize: 12, marginTop: 4 }}>
                  #{r.number} {r.state === 'open' ? `opened ${ago(r.created_at)}` : `${merged ? 'merged' : 'closed'} ${ago(r.closed_at ?? r.updated_at)}`} by {r.user.login}
                  {r.milestone ? ` · ${r.milestone.title}` : ''}
                </div>
              </div>
              <span style={{ color: gh.muted, fontSize: 12, display: 'flex', gap: 12 }}>
                {(r.assignees ?? []).map((a) => a.login).join(', ')}
                {r.comments > 0 && <span>{plural(r.comments, 'comment')}</span>}
              </span>
            </div>
          );
        })}
      </section>
      {!review && (issues.data?.total ?? 0) > 25 && <Pagination align="center" current={page} pageSize={25} total={issues.data?.total} onChange={setPage} showSizeChanger={false} />}
    </div>
  );
}

/** 라벨 관리. base = /repos/{o}/{r}/labels 또는 /orgs/{org}/labels(조직 공통 라벨). */
export function Labels({ base, canWrite }: { base: string; canWrite: boolean }) {
  const labels = useGList<GLabel>(`${base}?limit=100`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [edit, setEdit] = useState<Partial<GLabel> | null>(null);
  const [form] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['gl'] });
  const save = useMutation({
    mutationFn: (v: { name: string; color: string | { toHex: () => string }; description?: string; exclusive?: boolean }) => {
      const color = typeof v.color === 'string' ? v.color.replace('#', '') : v.color.toHex();
      const body = { name: v.name, color: `#${color}`, description: v.description ?? '', exclusive: !!v.exclusive };
      return edit?.id ? g.patch(`${base}/${edit.id}`, body) : g.post(base, body);
    },
    onSuccess: () => { setEdit(null); refresh(); message.success('Saved'); },
    onError: (e: Error) => message.error(e.message),
  });
  const remove = useMutation({ mutationFn: (id: number) => g.del(`${base}/${id}`), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });
  return (
    <>
      {canWrite && <GreenButton onClick={() => { form.resetFields(); form.setFieldsValue({ color: '0969da' }); setEdit({}); }}>New label</GreenButton>}
      <Table<GLabel> rowKey="id" size="small" loading={labels.isLoading} dataSource={labels.data?.items} pagination={false} style={{ marginTop: 12 }}
        columns={[
          { title: 'Label', render: (_, l) => <LabelTag l={l} /> },
          { title: 'Description', dataIndex: 'description' },
          ...(canWrite ? [{ title: '', width: 140, render: (_: unknown, l: GLabel) => (
            <Space>
              <Button size="small" onClick={() => { form.setFieldsValue({ ...l, color: l.color.replace('#', '') }); setEdit(l); }}>Edit</Button>
              <Popconfirm title="Delete this?" onConfirm={() => remove.mutate(l.id)}><Button size="small" danger>Delete</Button></Popconfirm>
            </Space>) }] : []),
        ]} />
      <Modal open={!!edit} title={edit?.id ? 'Edit label' : 'New label'} onCancel={() => setEdit(null)} onOk={() => form.submit()} confirmLoading={save.isPending}>
        <Form form={form} layout="vertical" onFinish={save.mutate}>
          <Form.Item name="name" label="Name" rules={[{ required: true }]}><Input /></Form.Item>
          <Form.Item name="color" label="Color" rules={[{ required: true }]}><ColorPicker format="hex" disabledAlpha /></Form.Item>
          <Form.Item name="description" label="Description"><Input /></Form.Item>
        </Form>
      </Modal>
    </>
  );
}

function Milestones({ owner, repo, canWrite }: { owner: string; repo: string; canWrite: boolean }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}/milestones`;
  const [state, setState] = useState('open');
  const ms = useGList<GMilestone>(`${base}?state=${state}&limit=100`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [edit, setEdit] = useState<Partial<GMilestone> | null>(null);
  const [form] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['gl'] });
  const save = useMutation({
    mutationFn: (v: { title: string; description?: string; due?: dayjs.Dayjs }) => {
      // Gitea 는 받은 시각의 날짜 부분만 쓴다(그날 23:59:59). 시간대 때문에 하루 밀리지 않게 그 날짜의 UTC 정오로 보낸다.
      const body = { title: v.title, description: v.description ?? '', due_on: v.due ? `${v.due.format('YYYY-MM-DD')}T12:00:00Z` : null };
      return edit?.id ? g.patch(`${base}/${edit.id}`, body) : g.post(base, body);
    },
    onSuccess: () => { setEdit(null); refresh(); },
    onError: (e: Error) => message.error(e.message),
  });
  const toggle = useMutation({ mutationFn: (m: GMilestone) => g.patch(`${base}/${m.id}`, { state: m.state === 'open' ? 'closed' : 'open' }), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });
  const remove = useMutation({ mutationFn: (id: number) => g.del(`${base}/${id}`), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });
  return (
    <>
      <Space>
        <Radio.Group value={state} onChange={(e) => setState(e.target.value)} optionType="button" options={[{ value: 'open', label: 'Open' }, { value: 'closed', label: 'Closed' }]} />
        {canWrite && <GreenButton onClick={() => { form.resetFields(); setEdit({}); }}>New milestone</GreenButton>}
      </Space>
      <Table<GMilestone> rowKey="id" size="small" loading={ms.isLoading} dataSource={ms.data?.items} pagination={false} style={{ marginTop: 12 }}
        locale={{ emptyText: 'No milestones' }}
        columns={[
          { title: 'Milestone', render: (_, m) => <><Typography.Text strong>{m.title}</Typography.Text><div style={{ color: '#59636e' }}>{m.description}</div></> },
          { title: 'Due date', width: 140, render: (_, m) => (m.due_on ? fmtTime(m.due_on).slice(0, 10) : 'No due date') },
          { title: 'Progress', width: 220, render: (_, m) => { const t = m.open_issues + m.closed_issues; return <Progress percent={t ? Math.round((m.closed_issues / t) * 100) : 0} size="small" format={() => `${m.closed_issues}/${t}`} />; } },
          ...(canWrite ? [{ title: '', width: 220, render: (_: unknown, m: GMilestone) => (
            <Space>
              <Button size="small" onClick={() => { form.setFieldsValue({ title: m.title, description: m.description, due: m.due_on ? dayjs(m.due_on) : undefined }); setEdit(m); }}>Edit</Button>
              <Button size="small" onClick={() => toggle.mutate(m)}>{m.state === 'open' ? 'Close' : 'Reopen'}</Button>
              <Popconfirm title="Delete this?" onConfirm={() => remove.mutate(m.id)}><Button size="small" danger>Delete</Button></Popconfirm>
            </Space>) }] : []),
        ]} />
      <Modal open={!!edit} title={edit?.id ? 'Edit milestone' : 'New milestone'} onCancel={() => setEdit(null)} onOk={() => form.submit()} confirmLoading={save.isPending}>
        <Form form={form} layout="vertical" onFinish={save.mutate}>
          <Form.Item name="title" label="Title" rules={[{ required: true }]}><Input /></Form.Item>
          <Form.Item name="description" label="Description"><Input.TextArea rows={3} /></Form.Item>
          <Form.Item name="due" label="Due date"><DatePicker /></Form.Item>
        </Form>
      </Modal>
    </>
  );
}
