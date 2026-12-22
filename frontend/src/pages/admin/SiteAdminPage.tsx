import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Input, Modal, Popconfirm, Space, Table, Tabs, Tag, Typography } from 'antd';
import { useState } from 'react';
import { g } from '../../api/gitea';
import { Webhooks } from '../repo/RepoSettings';
import { gh } from '../../theme';
import { ago, fmtTime } from '../../util/format';
import { stateTag } from '../repo/RepoPage';

interface Cron { name: string; schedule: string; next: string; prev: string; exec_times: number }
interface Runner { id: number; name: string; status: string; busy: boolean; labels: { name: string }[]; version?: string; ephemeral?: boolean }
interface Email { email: string; user_id: number; username: string; primary: boolean; verified: boolean }
interface Run { id: number; display_title?: string; status: string; conclusion?: string; repository?: { full_name: string }; head_branch?: string; event?: string; started_at?: string; created_at?: string }
interface Unadopted { name: string }

/** 관리 → Gitea 사이트 관리(Gitea 의 Site Administration): 예약 작업·실행기·전체 실행·시스템 웹훅·이메일·패키지·버려진 저장소. */
export default function SiteAdminPage() {
  const ver = useQuery({ queryKey: ['gver'], queryFn: () => g.get<{ version: string }>('/version') });
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Typography.Title level={4} style={{ margin: 0 }}>Gitea 사이트 관리 <Tag>Gitea {ver.data?.version}</Tag></Typography.Title>
      <Tabs items={[
        { key: 'cron', label: '예약 작업', children: <CronTab /> },
        { key: 'runners', label: '실행기(runner)', children: <RunnersTab /> },
        { key: 'runs', label: '전체 파이프라인', children: <RunsTab /> },
        { key: 'hooks', label: '시스템 웹훅', children: <Webhooks base="/admin" title="시스템 웹훅(모든 저장소)" /> },
        { key: 'emails', label: '이메일', children: <EmailsTab /> },
        { key: 'unadopted', label: '버려진 저장소', children: <UnadoptedTab /> },
      ]} />
    </Space>
  );
}

function CronTab() {
  const cron = useQuery({ queryKey: ['admin', 'cron'], queryFn: () => g.get<Cron[]>('/admin/cron?limit=50', { admin: true }) });
  const qc = useQueryClient();
  const { message } = App.useApp();
  const run = useMutation({ mutationFn: (t: string) => g.post(`/admin/cron/${t}`, undefined, { admin: true }), onSuccess: () => { message.success('실행했습니다'); qc.invalidateQueries({ queryKey: ['admin', 'cron'] }); }, onError: (e: Error) => message.error(e.message) });
  return (
    <Table<Cron> rowKey="name" size="small" loading={cron.isLoading} dataSource={cron.data} pagination={false}
      columns={[
        { title: '작업', dataIndex: 'name' },
        { title: '일정', dataIndex: 'schedule' },
        { title: '다음', render: (_, c) => fmtTime(c.next) },
        { title: '이전', render: (_, c) => fmtTime(c.prev) },
        { title: '실행 횟수', dataIndex: 'exec_times', width: 90 },
        { title: '', width: 90, render: (_, c) => <Button size="small" onClick={() => run.mutate(c.name)}>지금 실행</Button> },
      ]} />
  );
}

function RunnersTab() {
  const runners = useQuery({ queryKey: ['admin', 'runners'], queryFn: () => g.list<Runner>('/admin/actions/runners?limit=100', { admin: true }) });
  const qc = useQueryClient();
  const { message, modal } = App.useApp();
  const remove = useMutation({ mutationFn: (id: number) => g.del(`/admin/actions/runners/${id}`, undefined, { admin: true }), onSuccess: () => qc.invalidateQueries({ queryKey: ['admin', 'runners'] }), onError: (e: Error) => message.error(e.message) });
  const token = useMutation({
    mutationFn: () => g.post<{ token: string }>('/admin/actions/runners/registration-token', undefined, { admin: true }),
    onSuccess: (r) => modal.info({ title: '실행기 등록 토큰', width: 560, content: <><p>새 실행기를 등록할 때 한 번 씁니다. 다른 곳에 남기지 마세요.</p><Typography.Text code copyable>{r.token}</Typography.Text></> }),
    onError: (e: Error) => message.error(e.message),
  });
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Popconfirm title="등록 토큰을 만들까요? (화면에 한 번 보입니다)" onConfirm={() => token.mutate()}><Button>등록 토큰 만들기</Button></Popconfirm>
      {runners.isError && <Alert type="error" message={(runners.error as Error).message} />}
      <Table<Runner> rowKey="id" size="small" loading={runners.isLoading} dataSource={runners.data?.items} pagination={false} locale={{ emptyText: '실행기가 없습니다' }}
        columns={[
          { title: '이름', dataIndex: 'name' },
          { title: '상태', width: 110, render: (_, r) => <Tag color={r.status === 'online' || r.status === 'idle' || r.status === 'active' ? 'green' : 'default'}>{r.status}{r.busy ? ' · 작업 중' : ''}</Tag> },
          { title: '라벨', render: (_, r) => r.labels.map((l) => <Tag key={l.name}>{l.name}</Tag>) },
          { title: '버전', dataIndex: 'version', width: 100 },
          { title: '', width: 80, render: (_, r) => <Popconfirm title="실행기를 지울까요?" onConfirm={() => remove.mutate(r.id)}><Button size="small" danger>지우기</Button></Popconfirm> },
        ]} />
    </Space>
  );
}

function RunsTab() {
  const [page, setPage] = useState(1);
  const runs = useQuery({ queryKey: ['admin', 'runs', page], queryFn: () => g.list<Run>(`/admin/actions/runs?page=${page}&limit=30`, { admin: true }) });
  return (
    <Table<Run> rowKey="id" size="small" loading={runs.isLoading} dataSource={runs.data?.items}
      pagination={{ current: page, pageSize: 30, total: runs.data?.total, onChange: setPage }}
      columns={[
        { title: '저장소', width: 200, render: (_, r) => r.repository?.full_name },
        { title: '제목', render: (_, r) => r.display_title },
        { title: '브랜치', dataIndex: 'head_branch', width: 160 },
        { title: '계기', dataIndex: 'event', width: 110 },
        { title: '결과', width: 90, render: (_, r) => stateTag(r.status, r.conclusion) },
        { title: '시작', width: 120, render: (_, r) => ago(r.started_at ?? r.created_at) },
      ]} />
  );
}

function EmailsTab() {
  const [q, setQ] = useState('');
  const emails = useQuery({ queryKey: ['admin', 'emails', q], queryFn: () => g.list<Email>(q ? `/admin/emails/search?q=${encodeURIComponent(q)}&limit=100` : '/admin/emails?limit=100', { admin: true }) });
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Typography.Text type="secondary">Gitea 계정의 이메일 전체. 고치려면 관리 → 사용자에서 바꿉니다(asset-cms 와 같이 바뀜).</Typography.Text>
      <Input.Search allowClear placeholder="이메일·아이디" onSearch={setQ} style={{ width: 300 }} />
      <Table<Email> rowKey={(e) => `${e.user_id}-${e.email}`} size="small" loading={emails.isLoading} dataSource={emails.data?.items} pagination={{ pageSize: 50 }}
        columns={[
          { title: '이메일', dataIndex: 'email' },
          { title: 'Gitea 아이디', dataIndex: 'username' },
          { title: '대표', width: 70, render: (_, e) => e.primary && <Tag color="blue">대표</Tag> },
          { title: '확인', width: 70, render: (_, e) => (e.verified ? <Tag color="green">확인</Tag> : <Tag>미확인</Tag>) },
        ]} />
    </Space>
  );
}

function UnadoptedTab() {
  const list = useQuery({ queryKey: ['admin', 'unadopted'], queryFn: () => g.get<string[]>('/admin/unadopted?limit=100', { admin: true }) });
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [confirm, setConfirm] = useState<string | null>(null);
  const act = useMutation({
    mutationFn: ({ name, adopt }: { name: string; adopt: boolean }) => (adopt ? g.post(`/admin/unadopted/${name}`, undefined, { admin: true }) : g.del(`/admin/unadopted/${name}`, undefined, { admin: true })),
    onSuccess: () => { setConfirm(null); qc.invalidateQueries({ queryKey: ['admin', 'unadopted'] }); },
    onError: (e: Error) => message.error(e.message),
  });
  return (
    <>
      <Typography.Paragraph type="secondary">디스크에는 있는데 Gitea 목록에 없는 저장소입니다(복구·이관 뒤 남은 것). 받아들이면 다시 저장소가 되고, 지우면 디스크에서 없앱니다.</Typography.Paragraph>
      <Table<Unadopted> rowKey="name" size="small" loading={list.isLoading} dataSource={(list.data ?? []).map((name) => ({ name }))} pagination={false} locale={{ emptyText: '없습니다' }}
        columns={[
          { title: '저장소(조직/이름)', dataIndex: 'name' },
          { title: '', width: 200, render: (_, u) => <Space><Button size="small" onClick={() => act.mutate({ name: u.name, adopt: true })}>받아들이기</Button><Button size="small" danger onClick={() => setConfirm(u.name)}>지우기</Button></Space> },
        ]} />
      <Modal open={!!confirm} title="디스크에서 지우기" okButtonProps={{ danger: true }} onCancel={() => setConfirm(null)} onOk={() => act.mutate({ name: confirm!, adopt: false })}>
        <span style={{ color: gh.danger }}>{confirm} 을(를) 디스크에서 지웁니다. 되돌릴 수 없습니다.</span>
      </Modal>
    </>
  );
}

