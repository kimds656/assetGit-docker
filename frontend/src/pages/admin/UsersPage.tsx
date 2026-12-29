import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Checkbox, Form, Input, Modal, Radio, Select, Space, Table, Tag, Typography } from 'antd';
import { useEffect, useState } from 'react';
import { ApiError, api, del, post } from '../../api/client';
import { Link } from 'react-router-dom';
import { GTeam, enc, g } from '../../api/gitea';
import { useSession } from '../../store/session';
import { Box, GreenButton, gh } from '../../theme';
import { ago, fmtTime } from '../../util/format';

interface Row { userId: number; loginName: string; source: 'AD' | 'LOCAL'; email: string | null; giteaUsername: string | null; displayName: string | null; status: string; approvedBy: string | null; approvedAt: string | null; createdAt: string; hasPassword: boolean }
interface GiteaInfo { login: string; email: string; fullName: string; siteAdmin: boolean; prohibitLogin: boolean; active: boolean; lastLogin?: string }
interface View { user: Row; roles: string[]; gitea: GiteaInfo | null }
interface ListRes { users: View[]; giteaOnly: GiteaInfo[]; giteaError: string | null }

const STATUS: Record<string, [string, string]> = { PENDING: ['Pending', 'gold'], ACTIVE: ['Active', 'green'], INACTIVE: ['Suspended', 'default'] };
const ROLE_LABEL: Record<string, string> = { PORTAL_ADMIN: 'Portal admin', AUDITOR: 'Auditor' };

/** SCM-900 관리 → 사용자: 승인·추가·이메일·역할·사용 중지 + 조직 팀 배정. */
export default function UsersPage() {
  const list = useQuery({ queryKey: ['admin', 'users'], queryFn: () => api<ListRes>('/admin/users') });
  const [filter, setFilter] = useState('all');
  const [q, setQ] = useState('');
  const [edit, setEdit] = useState<View | 'new' | null>(null);
  const [teamsFor, setTeamsFor] = useState<View | null>(null);
  const [removing, setRemoving] = useState<View | null>(null);
  const me = useSession().user?.loginName;
  const rows = (list.data?.users ?? []).filter((v) => (filter === 'all' || v.user.status === filter) &&
    (!q || [v.user.loginName, v.user.displayName, v.user.email, v.user.giteaUsername].some((s) => s?.toLowerCase().includes(q.toLowerCase()))));
  const pending = (list.data?.users ?? []).filter((v) => v.user.status === 'PENDING').length;
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Typography.Title level={4} style={{ margin: 0 }}>Users</Typography.Title>
      {list.data?.giteaError && <Alert type="warning" message={`Could not read Gitea accounts: ${list.data.giteaError}`} />}
      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Space wrap>
        <Radio.Group value={filter} onChange={(e) => setFilter(e.target.value)} optionType="button"
          options={[{ value: 'all', label: 'All' }, { value: 'PENDING', label: `Pending ${pending || ''}` }, { value: 'ACTIVE', label: 'Active' }, { value: 'INACTIVE', label: 'Suspended' }]} />
        <Input.Search allowClear placeholder="Username, name or email" onSearch={setQ} style={{ width: 260 }} />
        <GreenButton onClick={() => setEdit('new')}>Add user</GreenButton>
      </Space>
      <Table<View> rowKey={(v) => v.user.userId} size="small" loading={list.isLoading} dataSource={rows} pagination={{ pageSize: 30 }}
        columns={[
          { title: 'Login', render: (_, v) => <><b>{v.user.loginName}</b> <Tag>{v.user.source}</Tag></> },
          { title: 'Name', render: (_, v) => v.user.displayName },
          { title: 'Email', render: (_, v) => <>{v.user.email}{v.gitea && v.user.email && v.gitea.email !== v.user.email && <Tag color="orange" style={{ marginLeft: 4 }}>Gitea: {v.gitea.email}</Tag>}</> },
          { title: 'Gitea username', render: (_, v) => v.user.giteaUsername ? <>{v.user.giteaUsername}{!v.gitea && <Tag color="red" style={{ marginLeft: 4 }}>No Gitea account</Tag>}{v.gitea?.prohibitLogin && <Tag style={{ marginLeft: 4 }}>Login prohibited</Tag>}</> : <span style={{ color: gh.muted }}>Set on approval</span> },
          { title: 'Roles', render: (_, v) => v.roles.map((r) => <Tag key={r} color="red">{ROLE_LABEL[r] ?? r}</Tag>) },
          { title: 'Status', width: 90, render: (_, v) => <Tag color={STATUS[v.user.status]?.[1]}>{STATUS[v.user.status]?.[0] ?? v.user.status}</Tag> },
          { title: 'Last Gitea login', width: 130, render: (_, v) => ago(v.gitea?.lastLogin && !v.gitea.lastLogin.startsWith('0001') ? v.gitea.lastLogin : null) },
          { title: '', width: 240, render: (_, v) => (
            <Space>
              <Button size="small" type={v.user.status === 'PENDING' ? 'primary' : 'default'} onClick={() => setEdit(v)}>{v.user.status === 'PENDING' ? 'Approve' : 'Edit'}</Button>
              {v.user.giteaUsername && <Button size="small" onClick={() => setTeamsFor(v)}>Teams</Button>}
              {v.user.loginName !== me && <Button size="small" danger onClick={() => setRemoving(v)}>Delete</Button>}
            </Space>) },
        ]} />
      {(list.data?.giteaOnly.length ?? 0) > 0 && (
        <Box title={`Gitea-only accounts ${list.data!.giteaOnly.length}`}>
          <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>Accounts not linked to an assetGit login (service or old accounts). To link one, use "Add user" with the same Gitea username.</Typography.Paragraph>
          <Table<GiteaInfo> rowKey="login" size="small" pagination={false} dataSource={list.data!.giteaOnly}
            columns={[{ title: 'Gitea username', dataIndex: 'login' }, { title: 'Name', dataIndex: 'fullName' }, { title: 'Email', dataIndex: 'email' }, { title: 'Site admin', render: (_, u) => u.siteAdmin && <Tag color="red">Yes</Tag> }]} />
        </Box>
      )}
      {edit && <UserModal view={edit === 'new' ? null : edit} onClose={() => setEdit(null)} />}
      {teamsFor && <TeamsModal view={teamsFor} onClose={() => setTeamsFor(null)} />}
      {removing && <DeleteUserModal view={removing} onClose={() => setRemoving(null)} />}
    </Space>
  );
}

function UserModal({ view, onClose }: { view: View | null; onClose: () => void }) {
  const qc = useQueryClient();
  const { message } = App.useApp();
  const me = useSession((s) => s.user);
  const [form] = Form.useForm();
  const u = view?.user;
  // 사내 AD 가 없는 서버(mode=accounts)는 자체 계정만 만든다
  const authMode = useQuery({ queryKey: ['auth-mode'], queryFn: () => api<{ mode?: string }>('/auth/defaults') }).data?.mode;
  const noAd = authMode === 'accounts';
  useEffect(() => { if (noAd && !u) form.setFieldsValue({ source: 'LOCAL' }); }, [noAd, u, form]);
  const mode = !u ? 'new' : u.status === 'PENDING' ? 'approve' : 'edit';
  const save = useMutation({
    mutationFn: (v: Record<string, unknown>) => {
      if (mode === 'new') return post('/admin/users', v);
      if (mode === 'approve') return post(`/admin/users/${u!.userId}/approve`, v);
      const body = { ...v };
      if (!body.password) delete body.password;
      return api(`/admin/users/${u!.userId}`, { method: 'PATCH', body: JSON.stringify(body) });
    },
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['admin', 'users'] }); message.success('Saved'); onClose(); },
    onError: (e: Error) => message.error(e.message),
  });
  const init = u
    ? { displayName: u.displayName, email: u.email, giteaUsername: u.giteaUsername ?? u.loginName.split('@')[0], roles: view!.roles, status: u.status }
    : { source: noAd ? 'LOCAL' : 'AD', roles: [] };
  const title = mode === 'new' ? 'Add user' : mode === 'approve' ? `Approve sign-up: ${u!.loginName}` : `User: ${u!.loginName}`;
  return (
    <Modal open title={title} onCancel={onClose} onOk={() => form.submit()} confirmLoading={save.isPending} okText={mode === 'approve' ? 'Approve' : 'Save'}>
      <Form form={form} layout="vertical" initialValues={init} onFinish={save.mutate}>
        {mode === 'new' && (
          <>
            <Form.Item name="source" label="Account type" hidden={noAd}>
              <Radio.Group options={[{ value: 'AD', label: 'Corporate AD (sign in with AD password)' }, { value: 'LOCAL', label: 'Local account (contractors, etc.)' }]} />
            </Form.Item>
            <Form.Item name="loginName" label={noAd ? 'Login ID' : 'Login (for AD, use the AD username as is)'} rules={[{ required: true, pattern: /^[a-z0-9][a-z0-9._@-]{1,99}$/, message: 'Lowercase letters, digits, . _ - @' }]}><Input /></Form.Item>
          </>
        )}
        <Form.Item name="displayName" label="Name"><Input /></Form.Item>
        <Form.Item name="email" label="Email (Gitea notifications go to this address)" rules={[{ required: true, type: 'email' }]}><Input /></Form.Item>
        <Form.Item name="giteaUsername" label="Gitea username (cannot be changed later)" rules={[{ required: true, pattern: /^[A-Za-z0-9][A-Za-z0-9._-]{0,38}[A-Za-z0-9]$/, message: '2–40 letters, digits, . _ -' }]}>
          <Input disabled={mode === 'edit'} />
        </Form.Item>
        <Form.Item name="roles" label="Roles"><Checkbox.Group options={[{ value: 'PORTAL_ADMIN', label: 'Portal admin' }, { value: 'AUDITOR', label: 'Auditor (view records)' }]} /></Form.Item>
        {mode === 'edit' && (
          <Form.Item name="status" label="Status"><Radio.Group disabled={u!.loginName === me?.loginName} options={[{ value: 'ACTIVE', label: 'Active' }, { value: 'INACTIVE', label: 'Suspended (blocks assetGit and Gitea login)' }]} /></Form.Item>
        )}
        <Form.Item noStyle shouldUpdate>
          {({ getFieldValue }) => ((mode === 'new' && getFieldValue('source') === 'LOCAL') || (mode === 'edit' && u!.source === 'LOCAL')) && (
            <Form.Item name="password" label={mode === 'edit' ? 'New password (only to change)' : 'Initial password'}
              extra={mode === 'new' ? 'Give it to the user; they change it in Settings → Password.' : 'For a forgotten password: set a new one and give it to the user.'} rules={[{ required: mode === 'new', min: 10, message: 'At least 10 characters, mixing letters and digits' }]}>
              <Input.Password autoComplete="new-password" />
            </Form.Item>
          )}
        </Form.Item>
        {u && <Typography.Text type="secondary" style={{ fontSize: 12 }}>Signed up {fmtTime(u.createdAt)}{u.approvedBy && ` · approved by ${u.approvedBy} ${fmtTime(u.approvedAt)}`}</Typography.Text>}
      </Form>
    </Modal>
  );
}

/** 사람을 조직 팀에 넣고 빼기(= 프로젝트 접근 권한). */
function TeamsModal({ view, onClose }: { view: View; onClose: () => void }) {
  const login = view.user.giteaUsername!;
  const orgs = useQuery({ queryKey: ['admin', 'orgs'], queryFn: () => g.get<{ username: string }[]>('/admin/orgs?limit=100', { admin: true }) });
  const [org, setOrg] = useState<string>();
  const teams = useQuery({ queryKey: ['admin', 'teams', org], queryFn: () => g.get<GTeam[]>(`/orgs/${enc(org!)}/teams?limit=100`, { admin: true }), enabled: !!org });
  const member = useQuery({
    queryKey: ['admin', 'teammember', org, login, teams.data?.length],
    queryFn: async () => Object.fromEntries(await Promise.all((teams.data ?? []).map(async (t) => [t.id, await g.get(`/teams/${t.id}/members/${enc(login)}`, { admin: true }).then(() => true, () => false)]))) as Record<number, boolean>,
    enabled: !!teams.data,
  });
  const qc = useQueryClient();
  const { message } = App.useApp();
  const toggle = useMutation({
    mutationFn: ({ t, on }: { t: GTeam; on: boolean }) => (on ? g.put(`/teams/${t.id}/members/${enc(login)}`, undefined, { admin: true }) : g.del(`/teams/${t.id}/members/${enc(login)}`, undefined, { admin: true })),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin', 'teammember'] }),
    onError: (e: Error) => message.error(e.message),
  });
  return (
    <Modal open title={`Team membership: ${login}`} onCancel={onClose} footer={<Button onClick={onClose}>Close</Button>}>
      <Select style={{ width: '100%', marginBottom: 12 }} placeholder="Organization" value={org} onChange={setOrg} options={(orgs.data ?? []).map((o) => ({ value: o.username, label: o.username }))} />
      <Table<GTeam> rowKey="id" size="small" pagination={false} loading={teams.isLoading || member.isLoading} dataSource={teams.data}
        columns={[
          { title: 'Team', dataIndex: 'name' },
          { title: 'Permission', dataIndex: 'permission', width: 90 },
          { title: 'Member', width: 80, render: (_, t) => <Checkbox checked={!!member.data?.[t.id]} onChange={(e) => toggle.mutate({ t, on: e.target.checked })} /> },
        ]} />
    </Modal>
  );
}

/** 사용자 삭제 확인. 아이디를 쳐야 삭제. 로그인만 막으려면 Suspended(기록·계정 유지). */
function DeleteUserModal({ view, onClose }: { view: View; onClose: () => void }) {
  const u = view.user;
  const [typed, setTyped] = useState('');
  const [withGitea, setWithGitea] = useState(true);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const remove = useMutation({
    mutationFn: () => del(`/admin/users/${u.userId}?deleteGitea=${withGitea}`),
    onSuccess: () => { message.success(`Deleted ${u.loginName}.`); qc.invalidateQueries({ queryKey: ['admin', 'users'] }); onClose(); },
  });
  const err = remove.error as Error | null;
  const code = err instanceof ApiError ? err.code : '';
  return (
    <Modal open width={640} title={`Delete user ${u.loginName}`} onCancel={onClose} okText="Delete"
      okButtonProps={{ danger: true, disabled: typed !== u.loginName }} confirmLoading={remove.isPending} onOk={() => remove.mutate()}>
      <Space direction="vertical" style={{ width: '100%' }}>
        <Typography.Paragraph style={{ margin: 0 }}>
          Removes the assetGit login, roles and token records. History (audit log, commits, reviews) is kept.
          To only block sign-in and keep the account, use <b>Edit → Status: Suspended</b> instead.
        </Typography.Paragraph>
        <ul style={{ margin: 0, paddingLeft: 20 }}>
          <li>Refused while the user holds object locks.</li>
          <li>DB accounts such as the personal schema are not removed — ask the DBA.</li>
        </ul>
        {u.giteaUsername && (
          <Checkbox checked={withGitea} onChange={(e) => setWithGitea(e.target.checked)}>
            Also delete the Gitea account <b>{u.giteaUsername}</b> (refused if it still owns repositories or organizations)
          </Checkbox>
        )}
        <div>Type <Typography.Text code>{u.loginName}</Typography.Text> to confirm:</div>
        <Input value={typed} onChange={(e) => setTyped(e.target.value)} placeholder={u.loginName} autoFocus />
        {err && <Alert type="error" showIcon message={err.message}
          description={code === 'E_USER_LOCKS' ? <Link to="/ext/dbconfig/locks" target="_blank">Open Object locks →</Link> : undefined} />}
      </Space>
    </Modal>
  );
}
