import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { App, Button, Form, Input, Modal, Popconfirm, Select, Space, Switch, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { api, del, post, put } from '../../api/client';
import { useSession } from '../../store/session';
import ServerPlacement from './ServerPlacement';

interface DbConn {
  connId: number;
  systemId: string;
  envCode: string;
  dbType: string;
  jdbcUrl: string;
  username: string;
  passwordSet: boolean;
  description: string | null;
  secretPrefix: string | null;
  syncTarget: string;
  enabled: boolean;
  lastTestResult: string | null;
  lastTestAt: string | null;
  lastSyncAt: string | null;
  updatedBy: string | null;
  updatedAt: string | null;
}
type Input = Omit<DbConn, 'connId' | 'passwordSet' | 'lastTestResult' | 'lastTestAt' | 'lastSyncAt' | 'updatedBy' | 'updatedAt'> & {
  password?: string;
};
interface ProbeResult { ok: boolean; message: string; product?: string; version?: string; user?: string }
interface DictView { view: string; ok: boolean; missing: string[]; columns: string[]; error: string | null }
interface DictReport {
  ok?: boolean; message?: string;
  product?: string; version?: string; user?: string; oracleFamily?: boolean;
  views?: DictView[]; objects?: Record<string, number>; ddl?: { type: string; ok: boolean; head: string }[]; note?: string | null;
}

/** 용도: DB_형상관리방안_3단계.md 의 계정 분리(4A.4)와 같다. */
const ENV_LABEL: Record<string, string> = {
  WORK: 'Shared work schema',
  CI: 'CI schema',
  DEV: 'Base schema (development deploy)',
  PROD: 'Production deploy',
  ADMIN: 'Admin account (db/admin)',
  READONLY: 'assetGit lookup (read-only)',
};
const DB_TYPES = ['TIBERO', 'ORACLE', 'POSTGRESQL', 'MYSQL', 'MSSQL', 'OTHER'];

/** SCM-970 관리 → DB 접속 정보. 비밀번호는 돌려받지 않는다(설정됨 여부만). */
export default function DbConnectionsPage() {
  const { message } = App.useApp();
  const qc = useQueryClient();
  const systemId = useSession((s) => s.systemId);
  const [editing, setEditing] = useState<DbConn | 'new' | null>(null);
  const [inspecting, setInspecting] = useState<DbConn | null>(null);
  const [owner, setOwner] = useState('');
  const [form] = Form.useForm<Input>();
  const syncTarget = Form.useWatch('syncTarget', form);

  const systems = useQuery({ queryKey: ['systems'], queryFn: () => api<{ systemId: string; name: string }[]>('/systems') });
  const list = useQuery({
    queryKey: ['admin', 'db-connections', systemId],
    queryFn: () => api<DbConn[]>(`/admin/db-connections${systemId ? `?systemId=${systemId}` : ''}`),
  });
  const refresh = () => qc.invalidateQueries({ queryKey: ['admin', 'db-connections'] });
  const onErr = (e: Error) => message.error(e.message);
  const showProbe = (r: ProbeResult) =>
    r.ok ? message.success(`Connected: ${r.product} ${r.version} / ${r.user}`) : message.error(`Connection failed: ${r.message}`);

  const save = useMutation({
    mutationFn: (v: Input) =>
      editing === 'new' || editing === null
        ? post<DbConn>('/admin/db-connections', v)
        : put<DbConn>(`/admin/db-connections/${editing.connId}`, v),
    onSuccess: () => { message.success('Saved.'); setEditing(null); refresh(); },
    onError: onErr,
  });
  const testSaved = useMutation({ mutationFn: (id: number) => post<ProbeResult>(`/admin/db-connections/${id}/test`), onSuccess: (r) => { showProbe(r); refresh(); }, onError: onErr });
  const testForm = useMutation({
    mutationFn: (v: Input) =>
      post<ProbeResult>(`/admin/db-connections/test${editing && editing !== 'new' ? `?id=${editing.connId}` : ''}`, v),
    onSuccess: showProbe,
    onError: onErr,
  });
  const sync = useMutation({
    mutationFn: (id: number) => post<{ target: string; names: string[] }>(`/admin/db-connections/${id}/sync`),
    onSuccess: (r) => { message.success(`Synced Actions secrets (${r.target}): ${r.names.join(', ')}`); refresh(); },
    onError: onErr,
  });
  const inspect = useMutation({
    mutationFn: ({ id, owner }: { id: number; owner: string }) =>
      post<DictReport>(`/admin/db-connections/${id}/inspect${owner ? `?owner=${encodeURIComponent(owner)}` : ''}`),
    onError: onErr,
  });
  const remove = useMutation({ mutationFn: (id: number) => del(`/admin/db-connections/${id}`), onSuccess: refresh, onError: onErr });

  const open = (c: DbConn | 'new') => {
    setEditing(c);
    form.resetFields();
    form.setFieldsValue(
      c === 'new'
        ? { systemId: systemId ?? undefined, dbType: 'TIBERO', syncTarget: 'NONE', enabled: true }
        : { ...c, password: '' },
    );
  };

  return (
    <>
      <Space style={{ marginBottom: 16 }}>
        <Button type="primary" onClick={() => open('new')}>Add connection</Button>
        <Typography.Text type="secondary">
          Passwords are stored encrypted and never shown again. Pipelines only read Gitea secrets pushed with 'Sync Actions secrets'.
        </Typography.Text>
      </Space>
      <ServerPlacement conns={list.data ?? []} />
      <Table<DbConn>
        rowKey="connId"
        scroll={{ x: 'max-content' }}
        loading={list.isLoading}
        dataSource={list.data}
        pagination={false}
        columns={[
          { title: 'System', dataIndex: 'systemId', width: 90 },
          { title: 'Purpose', dataIndex: 'envCode', width: 160, render: (v: string) => ENV_LABEL[v] ?? v },
          { title: 'DB', dataIndex: 'dbType', width: 110 },
          { title: 'JDBC URL', dataIndex: 'jdbcUrl', ellipsis: true },
          { title: 'Account', dataIndex: 'username', width: 120 },
          { title: 'Enabled', dataIndex: 'enabled', width: 70, render: (v: boolean) => (v ? <Tag color="green">On</Tag> : <Tag>Off</Tag>) },
          {
            title: 'Last test', dataIndex: 'lastTestResult', width: 200, ellipsis: true,
            render: (v: string | null) => (v ? <Tag color={v.startsWith('OK') ? 'green' : 'red'}>{v}</Tag> : '-'),
          },
          {
            title: 'Actions sync', key: 'sync', width: 170,
            render: (_, r) => (r.syncTarget === 'NONE' ? 'Not synced' : `${r.syncTarget}${r.lastSyncAt ? ' ✓' : ''}`),
          },
          {
            title: '', key: 'act', width: 360,
            render: (_, r) => (
              <Space size="small">
                <Button size="small" onClick={() => open(r)}>Edit</Button>
                <Button size="small" loading={testSaved.isPending && testSaved.variables === r.connId} onClick={() => testSaved.mutate(r.connId)}>Test</Button>
                <Button size="small" onClick={() => { setInspecting(r); setOwner(''); inspect.reset(); }}>Dictionary check</Button>
                <Popconfirm
                  title={`Overwrites Gitea ${r.syncTarget} secrets ${r.secretPrefix}_JDBC_URL·_USER·_PASSWORD.`}
                  disabled={r.syncTarget === 'NONE'}
                  onConfirm={() => sync.mutate(r.connId)}
                >
                  <Button size="small" disabled={r.syncTarget === 'NONE'}>Sync</Button>
                </Popconfirm>
                <Popconfirm title="Delete this connection? Secrets already synced to Gitea are not removed." onConfirm={() => remove.mutate(r.connId)}>
                  <Button size="small" danger>Delete</Button>
                </Popconfirm>
              </Space>
            ),
          },
        ]}
      />

      <Modal
        title={inspecting ? `Dictionary check — ${inspecting.systemId} / ${ENV_LABEL[inspecting.envCode] ?? inspecting.envCode}` : ''}
        open={inspecting !== null}
        onCancel={() => setInspecting(null)}
        footer={null}
        width={900}
      >
        <Typography.Paragraph type="secondary">
          Runs only fixed queries over a read-only connection: checks that the dictionary views and columns used by the db tool exist in this DB, that DDL extraction (DBMS_METADATA) works,
          and counts the schema's objects. No row data is read.
        </Typography.Paragraph>
        <Space style={{ marginBottom: 12 }}>
          <Input placeholder="Base schema (e.g. MYAPP) — leave empty for views and columns only" value={owner} onChange={(e) => setOwner(e.target.value)} style={{ width: 300 }} />
          <Button type="primary" loading={inspect.isPending}
            onClick={() => inspecting && inspect.mutate({ id: inspecting.connId, owner: owner.trim() })}>Check</Button>
        </Space>
        {inspect.data && (inspect.data.ok === false ? (
          <Typography.Text type="danger">{inspect.data.message}</Typography.Text>
        ) : (
          <>
            <Typography.Paragraph>
              {inspect.data.product} {inspect.data.version} / {inspect.data.user}
              {inspect.data.note && <><br /><Typography.Text type="secondary">{inspect.data.note}</Typography.Text></>}
            </Typography.Paragraph>
            {!!inspect.data.views?.length && (
              <Table<DictView> size="small" rowKey="view" pagination={false} dataSource={inspect.data.views}
                columns={[
                  { title: 'View', dataIndex: 'view', width: 190 },
                  { title: 'Result', dataIndex: 'ok', width: 70, render: (v: boolean) => (v ? <Tag color="green">OK</Tag> : <Tag color="red">Missing</Tag>) },
                  { title: 'Missing columns (A|B means either)', key: 'missing', render: (_, v) => v.error ?? (v.missing.join(', ') || '-') },
                  { title: 'Present columns', key: 'cols', ellipsis: true, render: (_, v) => v.columns.join(', ') },
                ]} />
            )}
            {!!inspect.data.ddl?.length && (
              <Table size="small" rowKey="type" pagination={false} style={{ marginTop: 12 }} dataSource={inspect.data.ddl}
                columns={[
                  { title: 'DDL extraction', dataIndex: 'type', width: 120 },
                  { title: 'Result', dataIndex: 'ok', width: 70, render: (v: boolean) => (v ? <Tag color="green">OK</Tag> : <Tag color="red">Failed</Tag>) },
                  { title: 'First line / error', dataIndex: 'head', ellipsis: true },
                ]} />
            )}
            {inspect.data.objects && Object.keys(inspect.data.objects).length > 0 && (
              <Typography.Paragraph style={{ marginTop: 12 }}>
                Object counts: {Object.entries(inspect.data.objects).map(([k, n]) => `${k} ${n}`).join(' · ')}
              </Typography.Paragraph>
            )}
          </>
        ))}
      </Modal>

      <Modal
        title={editing === 'new' ? 'Add DB connection' : 'Edit DB connection'}
        open={editing !== null}
        onCancel={() => setEditing(null)}
        width={640}
        footer={[
          <Button key="test" onClick={() => form.validateFields().then((v) => testForm.mutate(v))} loading={testForm.isPending}>Test connection</Button>,
          <Button key="cancel" onClick={() => setEditing(null)}>Cancel</Button>,
          <Button key="save" type="primary" onClick={() => form.submit()} loading={save.isPending}>Save</Button>,
        ]}
      >
        <Form form={form} layout="vertical" onFinish={(v) => save.mutate(v)}>
          <Space style={{ display: 'flex' }} align="start">
            <Form.Item name="systemId" label="System" rules={[{ required: true }]} style={{ width: 180 }}>
              <Select disabled={editing !== 'new'} options={(systems.data ?? []).map((s) => ({ value: s.systemId, label: s.name }))} />
            </Form.Item>
            <Form.Item name="envCode" label="Purpose" rules={[{ required: true }]} style={{ width: 230 }}>
              <Select options={Object.entries(ENV_LABEL).map(([value, label]) => ({ value, label }))} />
            </Form.Item>
            <Form.Item name="dbType" label="DB type" rules={[{ required: true }]} style={{ width: 150 }}>
              <Select options={DB_TYPES.map((v) => ({ value: v, label: v }))} />
            </Form.Item>
          </Space>
          <Form.Item name="jdbcUrl" label="JDBC URL" rules={[{ required: true }]} extra="e.g. jdbc:tibero:thin:@<host>:<port>:<db>. Do not put the password in the URL.">
            <Input />
          </Form.Item>
          <Space style={{ display: 'flex' }} align="start">
            <Form.Item name="username" label="Account" rules={[{ required: true }]} style={{ width: 260 }}>
              <Input autoComplete="off" />
            </Form.Item>
            <Form.Item
              name="password"
              label="Password"
              rules={editing === 'new' ? [{ required: true }] : []}
              style={{ width: 300 }}
              extra={editing !== 'new' && editing?.passwordSet ? 'Set — enter only to change' : undefined}
            >
              <Input.Password autoComplete="new-password" />
            </Form.Item>
          </Space>
          <Form.Item name="description" label="Description">
            <Input />
          </Form.Item>
          <Space style={{ display: 'flex' }} align="start">
            <Form.Item name="syncTarget" label="Sync Actions secrets to" style={{ width: 260 }}
              extra="Production and admin accounts can only sync to a dedicated repository (REPO:…)">
              <Select
                options={[
                  { value: 'NONE', label: 'Do not sync (assetGit only)' },
                  { value: 'ORG', label: 'Organization-wide secrets' },
                  ...(syncTarget?.startsWith('REPO:') ? [{ value: syncTarget, label: syncTarget }] : []),
                ]}
                popupRender={(menu) => (
                  <>
                    {menu}
                    <Input.Search
                      size="small"
                      placeholder="Type a dedicated repository name and press Enter"
                      enterButton="REPO"
                      onSearch={(v) => v && form.setFieldValue('syncTarget', `REPO:${v.trim()}`)}
                      style={{ padding: 8 }}
                    />
                  </>
                )}
              />
            </Form.Item>
            <Form.Item name="secretPrefix" label="Secret name prefix" style={{ width: 200 }}
              rules={[{ pattern: /^[A-Z][A-Z0-9_]{1,40}$/, message: 'Uppercase letters, digits and _' }]}
              extra="e.g. DB_WORK → DB_WORK_JDBC_URL">
              <Input />
            </Form.Item>
            <Form.Item name="enabled" label="Enabled" valuePropName="checked">
              <Switch />
            </Form.Item>
          </Space>
        </Form>
      </Modal>
    </>
  );
}
