import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, ColorPicker, DatePicker, Form, Input, Modal, Popconfirm, Progress, Radio, Select, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { GIssue, GLabel, GMilestone, enc, g, useGList } from '../../api/gitea';
import { GreenButton } from '../../theme';
import { ago, fmtTime } from '../../util/format';

export const LabelTag = ({ l }: { l: GLabel }) => (
  <Tag color={`#${l.color.replace('#', '')}`} style={{ borderRadius: 12 }}>{l.name}</Tag>
);

/** 이슈(GitHub Issues): 목록·라벨·마일스톤. */
export default function IssuesTab({ owner, repo, canWrite }: { owner: string; repo: string; canWrite: boolean }) {
  const [view, setView] = useState<'issues' | 'labels' | 'milestones'>('issues');
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Radio.Group value={view} onChange={(e) => setView(e.target.value)} optionType="button"
        options={[{ value: 'issues', label: '이슈' }, { value: 'labels', label: '라벨' }, { value: 'milestones', label: '마일스톤' }]} />
      {view === 'issues' && <IssueList owner={owner} repo={repo} />}
      {view === 'labels' && <Labels base={`/repos/${enc(owner)}/${enc(repo)}/labels`} canWrite={canWrite} />}
      {view === 'milestones' && <Milestones owner={owner} repo={repo} canWrite={canWrite} />}
    </Space>
  );
}

function IssueList({ owner, repo }: { owner: string; repo: string }) {
  const nav = useNavigate();
  const [state, setState] = useState('open');
  const [q, setQ] = useState('');
  const [labels, setLabels] = useState<string[]>([]);
  const [milestone, setMilestone] = useState<string>();
  const [page, setPage] = useState(1);
  const base = `/repos/${enc(owner)}/${enc(repo)}`;
  const p = new URLSearchParams({ type: 'issues', state, page: String(page), limit: '20' });
  if (q) p.set('q', q);
  if (labels.length) p.set('labels', labels.join(','));
  if (milestone) p.set('milestones', milestone);
  const issues = useGList<GIssue>(`${base}/issues?${p}`);
  const allLabels = useGList<GLabel>(`${base}/labels?limit=100`);
  const ms = useGList<GMilestone>(`${base}/milestones?state=all&limit=100`);
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Space wrap>
        <Radio.Group value={state} onChange={(e) => { setState(e.target.value); setPage(1); }} optionType="button"
          options={[{ value: 'open', label: '열림' }, { value: 'closed', label: '닫힘' }, { value: 'all', label: '전체' }]} />
        <Input.Search placeholder="이슈 검색" allowClear style={{ width: 260 }} onSearch={(v) => { setQ(v); setPage(1); }} />
        <Select mode="multiple" placeholder="라벨" style={{ minWidth: 180 }} value={labels} onChange={(v) => { setLabels(v); setPage(1); }}
          options={(allLabels.data?.items ?? []).map((l) => ({ value: l.name, label: l.name }))} />
        <Select allowClear placeholder="마일스톤" style={{ width: 180 }} value={milestone} onChange={(v) => { setMilestone(v); setPage(1); }}
          options={(ms.data?.items ?? []).map((m) => ({ value: m.title, label: m.title }))} />
        <GreenButton onClick={() => nav(`/repos/${owner}/${repo}/issues/new`)}>새 이슈</GreenButton>
      </Space>
      {issues.isError && <Alert type="error" message={(issues.error as Error).message} />}
      <Table<GIssue>
        rowKey="id" size="small" loading={issues.isLoading} dataSource={issues.data?.items}
        pagination={{ current: page, pageSize: 20, total: issues.data?.total, onChange: setPage }}
        onRow={(r) => ({ onClick: () => nav(`/repos/${owner}/${repo}/issues/${r.number}`), style: { cursor: 'pointer' } })}
        locale={{ emptyText: '이슈가 없습니다' }}
        columns={[
          { title: '#', dataIndex: 'number', width: 70 },
          { title: '제목', render: (_, r) => <Space wrap size={4}><b>{r.title}</b>{r.labels.map((l) => <LabelTag key={l.id} l={l} />)}</Space> },
          { title: '상태', width: 80, render: (_, r) => (r.state === 'open' ? <Tag color="green">열림</Tag> : <Tag color="purple">닫힘</Tag>) },
          { title: '마일스톤', width: 140, render: (_, r) => r.milestone?.title },
          { title: '담당', width: 140, render: (_, r) => (r.assignees ?? []).map((a) => a.login).join(', ') },
          { title: '작성', width: 160, render: (_, r) => `${r.user.login} · ${ago(r.created_at)}` },
          { title: '댓글', dataIndex: 'comments', width: 60 },
        ]}
      />
    </Space>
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
    onSuccess: () => { setEdit(null); refresh(); message.success('저장했습니다'); },
    onError: (e: Error) => message.error(e.message),
  });
  const remove = useMutation({ mutationFn: (id: number) => g.del(`${base}/${id}`), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });
  return (
    <>
      {canWrite && <GreenButton onClick={() => { form.resetFields(); form.setFieldsValue({ color: '0969da' }); setEdit({}); }}>새 라벨</GreenButton>}
      <Table<GLabel> rowKey="id" size="small" loading={labels.isLoading} dataSource={labels.data?.items} pagination={false} style={{ marginTop: 12 }}
        columns={[
          { title: '라벨', render: (_, l) => <LabelTag l={l} /> },
          { title: '설명', dataIndex: 'description' },
          ...(canWrite ? [{ title: '', width: 140, render: (_: unknown, l: GLabel) => (
            <Space>
              <Button size="small" onClick={() => { form.setFieldsValue({ ...l, color: l.color.replace('#', '') }); setEdit(l); }}>고치기</Button>
              <Popconfirm title="지울까요?" onConfirm={() => remove.mutate(l.id)}><Button size="small" danger>지우기</Button></Popconfirm>
            </Space>) }] : []),
        ]} />
      <Modal open={!!edit} title={edit?.id ? '라벨 고치기' : '새 라벨'} onCancel={() => setEdit(null)} onOk={() => form.submit()} confirmLoading={save.isPending}>
        <Form form={form} layout="vertical" onFinish={save.mutate}>
          <Form.Item name="name" label="이름" rules={[{ required: true }]}><Input /></Form.Item>
          <Form.Item name="color" label="색" rules={[{ required: true }]}><ColorPicker format="hex" disabledAlpha /></Form.Item>
          <Form.Item name="description" label="설명"><Input /></Form.Item>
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
    mutationFn: (v: { title: string; description?: string; due?: { toISOString: () => string } }) => {
      const body = { title: v.title, description: v.description ?? '', due_on: v.due ? v.due.toISOString() : null };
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
        <Radio.Group value={state} onChange={(e) => setState(e.target.value)} optionType="button" options={[{ value: 'open', label: '열림' }, { value: 'closed', label: '닫힘' }]} />
        {canWrite && <GreenButton onClick={() => { form.resetFields(); setEdit({}); }}>새 마일스톤</GreenButton>}
      </Space>
      <Table<GMilestone> rowKey="id" size="small" loading={ms.isLoading} dataSource={ms.data?.items} pagination={false} style={{ marginTop: 12 }}
        locale={{ emptyText: '마일스톤이 없습니다' }}
        columns={[
          { title: '마일스톤', render: (_, m) => <><Typography.Text strong>{m.title}</Typography.Text><div style={{ color: '#59636e' }}>{m.description}</div></> },
          { title: '기한', width: 140, render: (_, m) => (m.due_on ? fmtTime(m.due_on).slice(0, 10) : '') },
          { title: '진행', width: 220, render: (_, m) => { const t = m.open_issues + m.closed_issues; return <Progress percent={t ? Math.round((m.closed_issues / t) * 100) : 0} size="small" format={() => `${m.closed_issues}/${t}`} />; } },
          ...(canWrite ? [{ title: '', width: 220, render: (_: unknown, m: GMilestone) => (
            <Space>
              <Button size="small" onClick={() => { form.setFieldsValue({ title: m.title, description: m.description }); setEdit(m); }}>고치기</Button>
              <Button size="small" onClick={() => toggle.mutate(m)}>{m.state === 'open' ? '닫기' : '다시 열기'}</Button>
              <Popconfirm title="지울까요?" onConfirm={() => remove.mutate(m.id)}><Button size="small" danger>지우기</Button></Popconfirm>
            </Space>) }] : []),
        ]} />
      <Modal open={!!edit} title={edit?.id ? '마일스톤 고치기' : '새 마일스톤'} onCancel={() => setEdit(null)} onOk={() => form.submit()} confirmLoading={save.isPending}>
        <Form form={form} layout="vertical" onFinish={save.mutate}>
          <Form.Item name="title" label="제목" rules={[{ required: true }]}><Input /></Form.Item>
          <Form.Item name="description" label="설명"><Input.TextArea rows={3} /></Form.Item>
          <Form.Item name="due" label="기한"><DatePicker /></Form.Item>
        </Form>
      </Modal>
    </>
  );
}
