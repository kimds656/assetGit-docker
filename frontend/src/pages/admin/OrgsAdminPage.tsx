import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Form, Input, Modal, Radio, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, post } from '../../api/client';
import { enc, g } from '../../api/gitea';
import { GreenButton, gh } from '../../theme';

interface Org { id: number; username: string; full_name: string; description: string; email?: string; visibility: string }
interface HookStatus { connected: boolean; url?: string; active?: boolean; defaultUrl: string }

/** 관리 → 조직: 조직 목록·만들기·asset-cms 웹훅 연결. 조직 하나 = 시스템(업무 단위) 하나. */
export default function OrgsAdminPage() {
  const orgs = useQuery({ queryKey: ['admin', 'orgs'], queryFn: () => g.get<Org[]>('/admin/orgs?limit=100', { admin: true }) });
  const [open, setOpen] = useState(false);
  const [hookOrg, setHookOrg] = useState<string | null>(null);
  const nav = useNavigate();
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [form] = Form.useForm();
  const create = useMutation({
    mutationFn: (v: Partial<Org>) => g.post('/orgs', v, { admin: true }),
    onSuccess: () => { setOpen(false); qc.invalidateQueries({ queryKey: ['admin', 'orgs'] }); message.success('Created. Next, set up teams (developers, etc.) and the webhook.'); },
    onError: (e: Error) => message.error(e.message),
  });
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Space style={{ width: '100%', justifyContent: 'space-between' }}>
        <Typography.Title level={4} style={{ margin: 0 }}>Organizations</Typography.Title>
        <GreenButton onClick={() => { form.resetFields(); form.setFieldsValue({ visibility: 'private' }); setOpen(true); }}>New organization</GreenButton>
      </Space>
      {orgs.isError && <Alert type="error" message={(orgs.error as Error).message} />}
      <Table<Org> rowKey="id" size="small" loading={orgs.isLoading} dataSource={orgs.data} pagination={false}
        columns={[
          { title: 'Organization', render: (_, o) => <a onClick={() => nav(`/orgs/${o.username}`)}><b>{o.username}</b></a> },
          { title: 'Name', dataIndex: 'full_name' },
          { title: 'Email', dataIndex: 'email' },
          { title: 'Visibility', width: 90, render: (_, o) => <Tag>{o.visibility === 'private' ? 'Private' : o.visibility === 'limited' ? 'Internal' : 'Public'}</Tag> },
          { title: '', width: 260, render: (_, o) => (
            <Space>
              <Button size="small" onClick={() => nav(`/orgs/${o.username}?tab=teams`)}>Teams & members</Button>
              <Button size="small" onClick={() => setHookOrg(o.username)}>asset-cms webhook</Button>
            </Space>) },
        ]} />
      <Modal open={open} title="New organization" onCancel={() => setOpen(false)} onOk={() => form.submit()} confirmLoading={create.isPending}>
        <Form form={form} layout="vertical" onFinish={create.mutate}>
          <Form.Item name="username" label="Organization name (used in URLs)" rules={[{ required: true, pattern: /^[A-Za-z0-9][A-Za-z0-9._-]{0,38}$/ }]}><Input placeholder="e.g. myapp" /></Form.Item>
          <Form.Item name="full_name" label="Display name"><Input /></Form.Item>
          <Form.Item name="email" label="Email"><Input type="email" /></Form.Item>
          <Form.Item name="description" label="Description"><Input /></Form.Item>
          <Form.Item name="visibility" label="Visibility"><Radio.Group options={[{ value: 'private', label: 'Private' }, { value: 'limited', label: 'Internal' }, { value: 'public', label: 'Public' }]} /></Form.Item>
        </Form>
      </Modal>
      {hookOrg && <HookModal org={hookOrg} onClose={() => setHookOrg(null)} />}
    </Space>
  );
}

function HookModal({ org, onClose }: { org: string; onClose: () => void }) {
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
    <Modal open title={`asset-cms webhook: ${org}`} onCancel={onClose} footer={<Space><Button onClick={onClose}>Close</Button><GreenButton loading={connect.isPending} onClick={() => connect.mutate()}>{st.data?.connected ? 'Resync' : 'Connect'}</GreenButton></Space>}>
      <Typography.Paragraph>
        Sends all repository events in the organization (PRs, reviews, releases, pipelines, pushes, issues) to asset-cms. This releases object locks when PRs merge and sends project notification emails. The server sets the signing secret.
      </Typography.Paragraph>
      {st.data && (st.data.connected ? <Alert type="success" showIcon message={`Connected: ${st.data.url}${st.data.active ? '' : ' (inactive)'}`} /> : <Alert type="warning" showIcon message="Not connected" />)}
      <Input style={{ marginTop: 12 }} placeholder={st.data?.url ?? st.data?.defaultUrl} value={url} onChange={(e) => setUrl(e.target.value)} />
      <div style={{ color: gh.muted, fontSize: 12, marginTop: 4 }}>On the same Docker network, keep the default ({st.data?.defaultUrl}).</div>
    </Modal>
  );
}
