import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Form, Input, Modal, Radio, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, del, post } from '../../api/client';
import { enc, g } from '../../api/gitea';
import { GreenButton, gh } from '../../theme';

interface Org { id: number; username: string; full_name: string; description: string; email?: string; visibility: string }
interface HookStatus { connected: boolean; url?: string; active?: boolean; defaultUrl: string }

/**
 * 관리 → 대상 시스템 화면 아래 "Other organizations": 대상 시스템에 연결되지 않은 Gitea 조직(platform 등).
 * 시스템에 연결된 조직의 팀·웹훅·삭제는 대상 시스템 줄에서 한다(예전 '조직 관리' 화면을 합침).
 */
export function OtherOrgs({ linkedOrgs }: { linkedOrgs: string[] }) {
  const orgs = useQuery({ queryKey: ['admin', 'orgs'], queryFn: () => g.get<Org[]>('/admin/orgs?limit=100', { admin: true }) });
  const [open, setOpen] = useState(false);
  const [hookOrg, setHookOrg] = useState<string | null>(null);
  const [removing, setRemoving] = useState<string | null>(null);
  const nav = useNavigate();
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [form] = Form.useForm();
  const create = useMutation({
    mutationFn: (v: Partial<Org>) => g.post('/orgs', v, { admin: true }),
    onSuccess: () => { setOpen(false); qc.invalidateQueries({ queryKey: ['admin', 'orgs'] }); message.success('Created.'); },
    onError: (e: Error) => message.error(e.message),
  });
  const others = (orgs.data ?? []).filter((o) => !linkedOrgs.includes(o.username));
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="small">
      <Space style={{ width: '100%', justifyContent: 'space-between' }}>
        <div>
          <Typography.Title level={5} style={{ margin: 0 }}>Other organizations</Typography.Title>
          <Typography.Text type="secondary">Gitea organizations that are not a target system — e.g. platform, which holds db-tools. Project organizations are created by "New system" above.</Typography.Text>
        </div>
        <Button onClick={() => { form.resetFields(); form.setFieldsValue({ visibility: 'private' }); setOpen(true); }}>New organization</Button>
      </Space>
      {orgs.isError && <Alert type="error" message={(orgs.error as Error).message} />}
      <Table<Org> rowKey="id" size="small" loading={orgs.isLoading} dataSource={others} pagination={false}
        locale={{ emptyText: 'None' }}
        columns={[
          { title: 'Organization', render: (_, o) => <a onClick={() => nav(`/orgs/${o.username}`)}><b>{o.username}</b></a> },
          { title: 'Name', dataIndex: 'full_name' },
          { title: 'Visibility', width: 90, render: (_, o) => <Tag>{o.visibility === 'private' ? 'Private' : o.visibility === 'limited' ? 'Internal' : 'Public'}</Tag> },
          { title: '', width: 360, render: (_, o) => (
            <Space>
              <Button size="small" onClick={() => nav(`/orgs/${o.username}?tab=teams`)}>Teams & members</Button>
              {o.username === 'platform'
                ? <Tag color="blue" title="Holds db-tools.jar that every DB workflow downloads. Created by the install script; cannot be deleted.">assetGit only (db-tools)</Tag>
                : <>
                    <Button size="small" onClick={() => setHookOrg(o.username)}>Webhook</Button>
                    <Button size="small" danger onClick={() => setRemoving(o.username)}>Delete</Button>
                  </>}
            </Space>) },
        ]} />
      <Modal open={open} title="New organization" onCancel={() => setOpen(false)} onOk={() => form.submit()} confirmLoading={create.isPending}>
        <Form form={form} layout="vertical" onFinish={create.mutate}>
          <Form.Item name="username" label="Organization name (used in URLs)" rules={[{ required: true, pattern: /^[A-Za-z0-9][A-Za-z0-9._-]{0,38}$/ }]}><Input placeholder="e.g. shared" /></Form.Item>
          <Form.Item name="full_name" label="Display name"><Input /></Form.Item>
          <Form.Item name="email" label="Email"><Input type="email" /></Form.Item>
          <Form.Item name="description" label="Description"><Input /></Form.Item>
          <Form.Item name="visibility" label="Visibility"><Radio.Group options={[{ value: 'private', label: 'Private' }, { value: 'limited', label: 'Internal' }, { value: 'public', label: 'Public' }]} /></Form.Item>
        </Form>
      </Modal>
      {hookOrg && <HookModal org={hookOrg} onClose={() => setHookOrg(null)} />}
      {removing && <DeleteOrgModal org={removing} onClose={() => setRemoving(null)}
        onDone={() => { setRemoving(null); qc.invalidateQueries({ queryKey: ['admin', 'orgs'] }); }} />}
    </Space>
  );
}

/** 웹훅 연결 상태 표시(대상 시스템 목록 한 칸). */
export function HookTag({ org }: { org: string }) {
  const st = useQuery({ queryKey: ['admin', 'orghook', org], queryFn: () => api<HookStatus>(`/admin/webhooks/orgs/${enc(org)}`), retry: false });
  if (st.isLoading) return null;
  return st.data?.connected ? <Tag color="green">Connected</Tag> : <Tag color="orange">Not connected</Tag>;
}

export function HookModal({ org, onClose }: { org: string; onClose: () => void }) {
  const st = useQuery({ queryKey: ['admin', 'orghook', org], queryFn: () => api<HookStatus>(`/admin/webhooks/orgs/${enc(org)}`) });
  const [url, setUrl] = useState('');
  const qc = useQueryClient();
  const { message } = App.useApp();
  const connect = useMutation({
    mutationFn: () => post<HookStatus>(`/admin/webhooks/orgs/${enc(org)}`, { url: url || st.data?.url || st.data?.defaultUrl }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['admin', 'orghook', org] }); message.success('Connected'); },
    onError: (e: Error) => message.error(e.message),
  });
  return (
    <Modal open title={`assetGit webhook: ${org}`} onCancel={onClose} footer={<Space><Button onClick={onClose}>Close</Button><GreenButton loading={connect.isPending} onClick={() => connect.mutate()}>{st.data?.connected ? 'Resync' : 'Connect'}</GreenButton></Space>}>
      <Typography.Paragraph>
        Sends all repository events in the organization (PRs, reviews, releases, pipelines, pushes, issues) to assetGit. This releases object locks when PRs merge and sends project notification emails. The server sets the signing secret.
      </Typography.Paragraph>
      {st.data && (st.data.connected ? <Alert type="success" showIcon message={`Connected: ${st.data.url}${st.data.active ? '' : ' (inactive)'}`} /> : <Alert type="warning" showIcon message="Not connected" />)}
      <Input style={{ marginTop: 12 }} placeholder={st.data?.url ?? st.data?.defaultUrl} value={url} onChange={(e) => setUrl(e.target.value)} />
      <div style={{ color: gh.muted, fontSize: 12, marginTop: 4 }}>On the same Docker network, keep the default ({st.data?.defaultUrl}).</div>
    </Modal>
  );
}

/** 조직 삭제 확인. 시스템에 연결된 조직·platform·저장소가 남은 조직은 서버가 거절한다(여기서도 미리 안내). */
export function DeleteOrgModal({ org, system, onClose, onDone }: { org: string; system?: string; onClose: () => void; onDone: () => void }) {
  const [typed, setTyped] = useState('');
  const { message } = App.useApp();
  const nav = useNavigate();
  const repos = useQuery({ queryKey: ['admin', 'orgrepos', org], queryFn: () => g.get<{ name: string }[]>(`/orgs/${enc(org)}/repos?limit=50`, { admin: true }) });
  const remove = useMutation({
    mutationFn: () => del(`/admin/orgs/${enc(org)}`),
    onSuccess: () => { message.success(`Deleted organization ${org}.`); onDone(); },
  });
  const n = repos.data?.length ?? 0;
  const blocked = !!system || org === 'platform' || n > 0;
  return (
    <Modal open title={`Delete organization ${org}`} onCancel={onClose} width={720}
      okText="Delete" okButtonProps={{ danger: true, disabled: blocked || typed !== org }} confirmLoading={remove.isPending} onOk={() => remove.mutate()}>
      <Space direction="vertical" style={{ width: '100%' }}>
        {system ? (
          <Alert type="warning" showIcon message={`Belongs to target system ${system}`}
            description={<>Delete it together with the system: <a onClick={() => { onClose(); nav('/admin/systems'); }}>Target systems</a> → Delete → tick "Also delete the Gitea organization".</>} />
        ) : org === 'platform' ? (
          <Alert type="warning" showIcon message="Used by assetGit itself (db-tools releases). It cannot be deleted." />
        ) : n > 0 ? (
          <Alert type="warning" showIcon message={`Still has ${n}${n >= 50 ? '+' : ''} repositor${n === 1 ? 'y' : 'ies'}`}
            description={<Space wrap size={4}>Delete or transfer them first: {repos.data!.map((r) => (
              <Link key={r.name} to={`/repos/${enc(org)}/${enc(r.name)}?tab=settings&sec=danger`} target="_blank">{r.name} → Delete</Link>
            ))}</Space>} />
        ) : (
          <>
            <Typography.Paragraph style={{ margin: 0 }}>Its teams, members and webhook are deleted with it. This cannot be undone.</Typography.Paragraph>
            <div>Type <Typography.Text code>{org}</Typography.Text> to confirm:</div>
            <Input value={typed} onChange={(e) => setTyped(e.target.value)} placeholder={org} autoFocus />
          </>
        )}
        {remove.isError && <Alert type="error" showIcon message={(remove.error as Error).message} />}
      </Space>
    </Modal>
  );
}
