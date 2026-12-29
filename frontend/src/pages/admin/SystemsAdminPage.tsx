import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Checkbox, Divider, Form, Input, Modal, Select, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiError, api, del, post, put } from '../../api/client';
import { enc, g } from '../../api/gitea';
import { HookModal, HookTag, OtherOrgs } from './OrgsAdminPage';
import { GreenButton } from '../../theme';

interface SystemRow { systemId: string; name: string; giteaOrg: string; status: string; templateRepo?: string; dbKind?: string }
interface Created { system: SystemRow; orgCreated: boolean; teamsCreated: string[] }

const DB_KINDS = [
  { value: 'tibero', label: 'Tibero' },
  { value: 'oracle', label: 'Oracle' },
  { value: 'postgresql', label: 'PostgreSQL [coming soon]' },
];

/**
 * 관리 → 대상 시스템: assetGit 가 관리할 시스템(프로젝트) 등록. 시스템 1개 = Gitea 조직 1개.
 * 조직 일(팀·웹훅·삭제)도 여기서 한다(예전 '조직 관리' 화면을 합침). 시스템이 아닌 조직은 아래 Other organizations.
 */
export default function SystemsAdminPage() {
  const list = useQuery({ queryKey: ['admin', 'systems'], queryFn: () => api<SystemRow[]>('/admin/systems') });
  const [edit, setEdit] = useState<SystemRow | 'new' | null>(null);
  const [removing, setRemoving] = useState<SystemRow | null>(null);
  const [hookOrg, setHookOrg] = useState<string | null>(null);
  const [form] = Form.useForm();
  const qc = useQueryClient();
  const nav = useNavigate();
  const { message } = App.useApp();
  const done = () => { setEdit(null); qc.invalidateQueries({ queryKey: ['admin', 'systems'] }); qc.invalidateQueries({ queryKey: ['systems'] }); };
  const create = useMutation({
    mutationFn: (v: SystemRow) => post<Created>('/admin/systems', v),
    onSuccess: (r) => {
      done();
      message.success(`Registered ${r.system.systemId}${r.orgCreated ? ' · organization created' : ''}${r.teamsCreated.length ? ' · teams ' + r.teamsCreated.join(', ') : ''}. Next: users, repositories, DB connections`);
    },
    onError: (e: Error) => message.error(e.message),
  });
  const update = useMutation({
    mutationFn: (v: SystemRow) => put<SystemRow>(`/admin/systems/${(edit as SystemRow).systemId}`, v),
    onSuccess: () => { done(); message.success('Saved.'); },
    onError: (e: Error) => message.error(e.message),
  });
  const isNew = edit === 'new';
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Space style={{ width: '100%', justifyContent: 'space-between' }}>
        <Typography.Title level={4} style={{ margin: 0 }}>Target systems</Typography.Title>
        <GreenButton onClick={() => { form.resetFields(); setEdit('new'); }}>New system</GreenButton>
      </Space>
      <Typography.Text type="secondary">
        Systems (projects) managed by assetGit. Each system has one Gitea organization, five default teams (developers, db-approvers, admins, dba, release),
        a template repository for new repositories, and a target DB type. After registering: users → repositories → DB connections → DB environments (shared, CI and personal schemas).
      </Typography.Text>
      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Table<SystemRow> rowKey="systemId" size="small" loading={list.isLoading} dataSource={list.data} pagination={false}
        columns={[
          { title: 'System', render: (_, s) => <b>{s.systemId}</b> },
          { title: 'Name', dataIndex: 'name' },
          { title: 'Gitea organization', render: (_, s) => <a onClick={() => nav(`/orgs/${s.giteaOrg}`)}>{s.giteaOrg}</a> },
          { title: 'Webhook', width: 120, render: (_, s) => <HookTag org={s.giteaOrg} /> },
          { title: 'Template repository', dataIndex: 'templateRepo' },
          { title: 'DB type', render: (_, s) => s.dbKind ? <Tag>{s.dbKind}</Tag> : <Typography.Text type="secondary">No DB versioning</Typography.Text> },
          { title: 'Status', width: 90, render: (_, s) => <Tag color={s.status === 'ACTIVE' ? 'green' : undefined}>{s.status === 'ACTIVE' ? 'Active' : 'Inactive'}</Tag> },
          { title: '', width: 360, render: (_, s) => (
            <Space>
              <Button size="small" onClick={() => { form.setFieldsValue(s); setEdit(s); }}>Edit</Button>
              <Button size="small" onClick={() => nav(`/orgs/${s.giteaOrg}?tab=teams`)}>Teams & members</Button>
              <Button size="small" onClick={() => setHookOrg(s.giteaOrg)}>Webhook</Button>
              <Button size="small" danger onClick={() => setRemoving(s)}>Delete</Button>
            </Space>) },
        ]} />
      <Modal open={edit !== null} title={isNew ? 'New target system' : 'Edit target system'} onCancel={() => setEdit(null)} onOk={() => form.submit()}
        confirmLoading={create.isPending || update.isPending}>
        <Form form={form} layout="vertical" onFinish={(v) => (isNew ? create : update).mutate(v)} initialValues={{ status: 'ACTIVE' }}>
          <Form.Item name="systemId" label="System ID (cannot be changed)" rules={[{ required: true, pattern: /^[a-z][a-z0-9_-]{1,29}$/, message: '2–30 characters, starting with a lowercase letter' }]}>
            <Input disabled={!isNew} placeholder="e.g. myapp" />
          </Form.Item>
          <Form.Item name="name" label="Name" rules={[{ required: true }]}><Input placeholder="e.g. My application" /></Form.Item>
          <Form.Item name="giteaOrg" label="Gitea organization (created if missing; defaults to the system ID)" extra="An existing organization is linked as is; only missing default teams are created.">
            <Input disabled={!isNew} placeholder="e.g. myapp" />
          </Form.Item>
          <Form.Item name="templateRepo" label="Template repository (defaults to <organization>-template)"><Input placeholder="e.g. myapp-template" /></Form.Item>
          <Form.Item name="dbKind" label="Target DB type" extra="Leave empty to skip DB versioning (schemas and DB pipelines).">
            <Select allowClear options={DB_KINDS} placeholder="Select" />
          </Form.Item>
          {!isNew && <Form.Item name="status" label="Status"><Select options={[{ value: 'ACTIVE', label: 'Active' }, { value: 'INACTIVE', label: 'Inactive' }]} /></Form.Item>}
        </Form>
      </Modal>
      {hookOrg && <HookModal org={hookOrg} onClose={() => setHookOrg(null)} />}
      <Divider style={{ margin: '16px 0 8px' }} />
      <OtherOrgs linkedOrgs={(list.data ?? []).map((x) => x.giteaOrg)} />
      {removing && <DeleteSystemModal s={removing} onClose={() => setRemoving(null)} onDone={() => { setRemoving(null); done(); }} />}
    </Space>
  );
}

/** 시스템 삭제 확인. 시스템 ID 를 직접 쳐야 삭제. 조직은 고를 때만, 저장소가 없을 때만 함께 지움(서버가 확인). */
function DeleteSystemModal({ s, onClose, onDone }: { s: SystemRow; onClose: () => void; onDone: () => void }) {
  const [typed, setTyped] = useState('');
  const [withOrg, setWithOrg] = useState(false);
  const { message } = App.useApp();
  const repos = useQuery({ queryKey: ['admin', 'orgrepos', s.giteaOrg], enabled: withOrg,
    queryFn: () => g.get<{ name: string }[]>(`/orgs/${enc(s.giteaOrg)}/repos?limit=50`, { admin: true }) });
  const left = withOrg ? (repos.data ?? []) : [];
  const remove = useMutation({
    mutationFn: () => del(`/admin/systems/${encodeURIComponent(s.systemId)}?deleteOrg=${withOrg}`),
    onSuccess: () => { message.success(`Deleted ${s.systemId}${withOrg ? ` and organization ${s.giteaOrg}` : ''}.`); onDone(); },
  });
  return (
    <Modal open title={`Delete target system ${s.systemId}`} onCancel={onClose} width={720}
      okText="Delete" okButtonProps={{ danger: true, disabled: typed !== s.systemId || left.length > 0 }} confirmLoading={remove.isPending} onOk={() => remove.mutate()}>
      <Space direction="vertical" style={{ width: '100%' }}>
        <Typography.Paragraph style={{ margin: 0 }}>
          assetGit stops managing <b>{s.name}</b>. History (audit log, notifications, release requests) is kept.
        </Typography.Paragraph>
        <ul style={{ margin: 0, paddingLeft: 20 }}>
          <li>Delete its DB connections first (Administration → DB connections) and release its object locks — otherwise this is refused.</li>
          <li>Repositories are never deleted automatically.</li>
        </ul>
        <Checkbox checked={withOrg} onChange={(e) => setWithOrg(e.target.checked)}>
          Also delete the Gitea organization <b>{s.giteaOrg}</b> (only if it has no repositories)
        </Checkbox>
        {left.length > 0 && (
          <Alert type="warning" showIcon message={`${s.giteaOrg} still has ${left.length} repositor${left.length === 1 ? 'y' : 'ies'} — delete or transfer them first`}
            description={<Space wrap size={4}>{left.map((r) => (
              <Link key={r.name} to={`/repos/${enc(s.giteaOrg)}/${enc(r.name)}?tab=settings&sec=danger`} target="_blank">{r.name} → Delete</Link>
            ))}</Space>} />
        )}
        <div>Type <Typography.Text code>{s.systemId}</Typography.Text> to confirm:</div>
        <Input value={typed} onChange={(e) => setTyped(e.target.value)} placeholder={s.systemId} autoFocus />
        {remove.isError && <Alert type="error" showIcon message={(remove.error as Error).message}
          description={<FixLinks e={remove.error as Error} org={s.giteaOrg} />} />}
      </Space>
    </Modal>
  );
}

/** 삭제가 거절됐을 때 고치러 가는 바로가기(새 탭). */
function FixLinks({ e, org }: { e: Error; org: string }) {
  const code = e instanceof ApiError ? e.code : '';
  const go = (to: string, label: string) => <Link to={to} target="_blank">{label} →</Link>;
  if (code === 'E_ORG_HAS_REPOS') return go(`/orgs/${enc(org)}`, `Open ${org} repositories`);
  if (code === 'E_SYSTEM_IN_USE' && /lock/i.test(e.message)) return go('/ext/dbconfig/locks', 'Open Object locks');
  if (code === 'E_SYSTEM_IN_USE') return go('/admin/db-connections', 'Open DB connections');
  return null;
}
