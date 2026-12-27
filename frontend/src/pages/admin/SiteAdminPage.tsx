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
      <Typography.Title level={4} style={{ margin: 0 }}>Gitea site admin <Tag>Gitea {ver.data?.version}</Tag></Typography.Title>
      <Tabs items={[
        { key: 'cron', label: 'Cron tasks', children: <CronTab /> },
        { key: 'runners', label: 'Runners', children: <RunnersTab /> },
        { key: 'runs', label: 'All pipelines', children: <RunsTab /> },
        { key: 'hooks', label: 'System webhooks', children: <Webhooks base="/admin" title="System webhooks (all repositories)" /> },
        { key: 'emails', label: 'Emails', children: <EmailsTab /> },
        { key: 'unadopted', label: 'Unadopted repositories', children: <UnadoptedTab /> },
      ]} />
    </Space>
  );
}

function CronTab() {
  const cron = useQuery({ queryKey: ['admin', 'cron'], queryFn: () => g.get<Cron[]>('/admin/cron?limit=50', { admin: true }) });
  const qc = useQueryClient();
  const { message } = App.useApp();
  const run = useMutation({ mutationFn: (t: string) => g.post(`/admin/cron/${t}`, undefined, { admin: true }), onSuccess: () => { message.success('Task started'); qc.invalidateQueries({ queryKey: ['admin', 'cron'] }); }, onError: (e: Error) => message.error(e.message) });
  return (
    <Table<Cron> rowKey="name" size="small" loading={cron.isLoading} dataSource={cron.data} pagination={false}
      columns={[
        { title: 'Task', dataIndex: 'name' },
        { title: 'Schedule', dataIndex: 'schedule' },
        { title: 'Next', render: (_, c) => fmtTime(c.next) },
        { title: 'Previous', render: (_, c) => fmtTime(c.prev) },
        { title: 'Executions', dataIndex: 'exec_times', width: 90 },
        { title: '', width: 90, render: (_, c) => <Button size="small" onClick={() => run.mutate(c.name)}>Run now</Button> },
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
    onSuccess: (r) => modal.info({ title: 'Runner registration token', width: 560, content: <><p>Use it once to register a new runner. Do not store it anywhere else.</p><Typography.Text code copyable>{r.token}</Typography.Text></> }),
    onError: (e: Error) => message.error(e.message),
  });
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Popconfirm title="Create a registration token? (It is shown only once)" onConfirm={() => token.mutate()}><Button>Create registration token</Button></Popconfirm>
      {runners.isError && <Alert type="error" message={(runners.error as Error).message} />}
      <Table<Runner> rowKey="id" size="small" loading={runners.isLoading} dataSource={runners.data?.items} pagination={false} locale={{ emptyText: 'No runners' }}
        columns={[
          { title: 'Name', dataIndex: 'name' },
          { title: 'Status', width: 110, render: (_, r) => <Tag color={r.status === 'online' || r.status === 'idle' || r.status === 'active' ? 'green' : 'default'}>{r.status}{r.busy ? ' · busy' : ''}</Tag> },
          { title: 'Labels', render: (_, r) => r.labels.map((l) => <Tag key={l.name}>{l.name}</Tag>) },
          { title: 'Version', dataIndex: 'version', width: 100 },
          { title: '', width: 80, render: (_, r) => <Popconfirm title="Delete this runner?" onConfirm={() => remove.mutate(r.id)}><Button size="small" danger>Delete</Button></Popconfirm> },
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
        { title: 'Repository', width: 200, render: (_, r) => r.repository?.full_name },
        { title: 'Title', render: (_, r) => r.display_title },
        { title: 'Branch', dataIndex: 'head_branch', width: 160 },
        { title: 'Event', dataIndex: 'event', width: 110 },
        { title: 'Result', width: 90, render: (_, r) => stateTag(r.status, r.conclusion) },
        { title: 'Started', width: 120, render: (_, r) => ago(r.started_at ?? r.created_at) },
      ]} />
  );
}

function EmailsTab() {
  const [q, setQ] = useState('');
  const emails = useQuery({ queryKey: ['admin', 'emails', q], queryFn: () => g.list<Email>(q ? `/admin/emails/search?q=${encodeURIComponent(q)}&limit=100` : '/admin/emails?limit=100', { admin: true }) });
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Typography.Text type="secondary">All Gitea account emails. To change one, edit it in Admin → Users (asset-cms is updated too).</Typography.Text>
      <Input.Search allowClear placeholder="Email or username" onSearch={setQ} style={{ width: 300 }} />
      <Table<Email> rowKey={(e) => `${e.user_id}-${e.email}`} size="small" loading={emails.isLoading} dataSource={emails.data?.items} pagination={{ pageSize: 50 }}
        columns={[
          { title: 'Email', dataIndex: 'email' },
          { title: 'Gitea username', dataIndex: 'username' },
          { title: 'Primary', width: 70, render: (_, e) => e.primary && <Tag color="blue">Primary</Tag> },
          { title: 'Verified', width: 70, render: (_, e) => (e.verified ? <Tag color="green">Verified</Tag> : <Tag>Unverified</Tag>) },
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
      <Typography.Paragraph type="secondary">Repositories that exist on disk but not in Gitea (left over after a restore or migration). Adopt to turn them back into repositories, or delete to remove them from disk.</Typography.Paragraph>
      <Table<Unadopted> rowKey="name" size="small" loading={list.isLoading} dataSource={(list.data ?? []).map((name) => ({ name }))} pagination={false} locale={{ emptyText: 'No unadopted repositories' }}
        columns={[
          { title: 'Repository (organization/name)', dataIndex: 'name' },
          { title: '', width: 200, render: (_, u) => <Space><Button size="small" onClick={() => act.mutate({ name: u.name, adopt: true })}>Adopt</Button><Button size="small" danger onClick={() => setConfirm(u.name)}>Delete</Button></Space> },
        ]} />
      <Modal open={!!confirm} title="Delete from disk" okButtonProps={{ danger: true }} onCancel={() => setConfirm(null)} onOk={() => act.mutate({ name: confirm!, adopt: false })}>
        <span style={{ color: gh.danger }}>Deletes {confirm} from disk. This cannot be undone.</span>
      </Modal>
    </>
  );
}

