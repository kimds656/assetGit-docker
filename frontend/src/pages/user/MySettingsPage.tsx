import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Form, Input, Menu, Modal, Popconfirm, Select, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { api, del as apiDel, post } from '../../api/client';
import { GTeam, GUser, g, useG, useGList } from '../../api/gitea';
import { useSession } from '../../store/session';
import { Box, CommandBlock, GreenButton, gh } from '../../theme';
import { ago, fmtTime } from '../../util/format';
import MyDbConnection from './MyDbConnection';

interface Email { email: string; primary: boolean; verified: boolean }
interface Key { id: number; title: string; key: string; fingerprint: string; created_at: string; read_only?: boolean; last_used_at?: string }
interface Gpg { id: number; key_id: string; primary_key_id?: string; emails: { email: string; verified: boolean }[]; created_at: string; can_sign: boolean }
interface Settings { full_name: string; website: string; description: string; location: string; language: string; hide_email: boolean; hide_activity: boolean; diff_view_style: string; theme: string }
interface Repo { id: number; full_name: string; description: string; updated_at: string }
interface Org { id: number; username: string; full_name: string; description: string }

/** 내 설정(GitHub Settings): 프로필·이메일·SSH 키·GPG 키·git 토큰 발급·소속 팀·별표·지켜보는 저장소. */
export default function MySettingsPage() {
  const [params] = useSearchParams();
  const [sec, setSec] = useState(params.get('sec') ?? 'profile');
  // 자체 계정(LOCAL)만 여기서 비밀번호를 바꾼다. AD 계정은 메뉴를 보이지 않는다.
  const pw = useQuery({ queryKey: ['my-password'], queryFn: () => api<{ changeable: boolean }>('/me/password') });
  return (
    <div style={{ display: 'flex', gap: 24, alignItems: 'flex-start' }}>
      <Menu mode="inline" selectedKeys={[sec]} onClick={(e) => setSec(e.key)} style={{ width: 200, flex: 'none', borderInlineEnd: 'none' }}
        items={[
          { key: 'profile', label: 'Public profile' }, ...(pw.data?.changeable ? [{ key: 'password', label: 'Password' }] : []),
          { key: 'emails', label: 'Emails' }, { key: 'ssh', label: 'SSH keys' }, { key: 'gpg', label: 'GPG keys' },
          { key: 'token', label: 'Access tokens' }, { key: 'db', label: 'DB connection' }, { key: 'teams', label: 'Organizations and teams' }, { key: 'stars', label: 'Starred repositories' }, { key: 'watching', label: 'Watched repositories' },
        ]} />
      <div style={{ flex: 1, minWidth: 0, maxWidth: 960 }}>
        {sec === 'profile' && <Profile />}
        {sec === 'password' && <ChangePassword />}
        {sec === 'emails' && <Emails />}
        {sec === 'ssh' && <SshKeys />}
        {sec === 'gpg' && <GpgKeys />}
        {sec === 'token' && <GitTokens />}
        {sec === 'db' && <MyDbConnection />}
        {sec === 'teams' && <MyTeams />}
        {sec === 'stars' && <RepoList path="/user/starred" title="Starred repositories" />}
        {sec === 'watching' && <RepoList path="/user/subscriptions" title="Watched repositories (notifications on)" />}
      </div>
    </div>
  );
}

function Profile() {
  const me = useG<GUser>('/user');
  const s = useG<Settings>('/user/settings');
  const qc = useQueryClient();
  const { message } = App.useApp();
  const save = useMutation({ mutationFn: (v: Partial<Settings>) => g.patch('/user/settings', v), onSuccess: () => { qc.invalidateQueries(); message.success('Saved'); }, onError: (e: Error) => message.error(e.message) });
  if (!s.data) return null;
  return (
    <Box title={`Public profile · ${me.data?.login ?? ''}`}>
      <Form layout="vertical" initialValues={s.data} onFinish={save.mutate}>
        <Form.Item name="full_name" label="Name"><Input /></Form.Item>
        <Form.Item name="description" label="Bio"><Input.TextArea rows={2} /></Form.Item>
        <Form.Item name="location" label="Location"><Input /></Form.Item>
        <Form.Item name="website" label="Website"><Input /></Form.Item>
        <Form.Item name="diff_view_style" label="Diff view"><Select options={[{ value: 'unified', label: 'Unified' }, { value: 'split', label: 'Split' }]} /></Form.Item>
        <Form.Item name="hide_email" label="Hide email"><Select options={[{ value: true, label: 'Hidden' }, { value: false, label: 'Visible' }]} /></Form.Item>
        <Form.Item name="hide_activity" label="Hide activity"><Select options={[{ value: true, label: 'Hidden' }, { value: false, label: 'Visible' }]} /></Form.Item>
        <GreenButton htmlType="submit" loading={save.isPending}>Save</GreenButton>
      </Form>
    </Box>
  );
}

/** 자체 계정 비밀번호 바꾸기. 현재 비밀번호가 맞아야 한다(틀리면 로그인 실패처럼 잠금 횟수에 들어감). */
function ChangePassword() {
  const { message } = App.useApp();
  const [form] = Form.useForm();
  const save = useMutation({
    mutationFn: (v: { current: string; next: string }) => post('/me/password', { current: v.current, next: v.next }),
    onSuccess: () => { form.resetFields(); message.success('Password changed'); },
    onError: (e: Error) => message.error(e.message),
  });
  return (
    <Box title="Change password">
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
        10–72 characters with both letters and digits. Git commands use an access token, not this password.
      </Typography.Paragraph>
      <Form form={form} layout="vertical" style={{ maxWidth: 360 }} onFinish={save.mutate}>
        <Form.Item name="current" label="Current password" rules={[{ required: true }]}>
          <Input.Password autoComplete="current-password" />
        </Form.Item>
        <Form.Item name="next" label="New password"
          rules={[{ required: true }, { min: 10, max: 72, message: '10–72 characters' }, { pattern: /(?=.*[A-Za-z])(?=.*\d)/, message: 'Use both letters and digits' }]}>
          <Input.Password autoComplete="new-password" />
        </Form.Item>
        <Form.Item name="confirm" label="Confirm new password" dependencies={['next']}
          rules={[{ required: true }, ({ getFieldValue }) => ({ validator: (_, v) => (v === getFieldValue('next') ? Promise.resolve() : Promise.reject(new Error('Passwords do not match'))) })]}>
          <Input.Password autoComplete="new-password" />
        </Form.Item>
        <GreenButton htmlType="submit" loading={save.isPending}>Update password</GreenButton>
      </Form>
    </Box>
  );
}

function Emails() {
  const emails = useG<Email[]>('/user/emails');
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [add, setAdd] = useState('');
  const refresh = () => qc.invalidateQueries({ queryKey: ['g', '/user/emails'] });
  const addM = useMutation({ mutationFn: () => g.post('/user/emails', { emails: [add] }), onSuccess: () => { setAdd(''); refresh(); }, onError: (e: Error) => message.error(e.message) });
  const del = useMutation({ mutationFn: (e: string) => g.del('/user/emails', { emails: [e] }), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });
  return (
    <Box title="Emails">
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
        Your primary email is set by an administrator (Admin → Users). If your commit author email is different, add it here so your commits are attributed to you.
      </Typography.Paragraph>
      <Table<Email> rowKey="email" size="small" dataSource={emails.data} pagination={false}
        columns={[
          { title: 'Email', dataIndex: 'email' },
          { title: '', width: 160, render: (_, e) => <Space>{e.primary && <Tag color="blue">Primary</Tag>}{e.verified ? <Tag color="green">Verified</Tag> : <Tag>Unverified</Tag>}</Space> },
          { title: '', width: 80, render: (_, e) => !e.primary && <Popconfirm title="Remove this email?" onConfirm={() => del.mutate(e.email)}><Button size="small" danger>Remove</Button></Popconfirm> },
        ]} />
      <Space.Compact style={{ marginTop: 12, width: 420 }}>
        <Input placeholder="Email address to add (for commits)" value={add} onChange={(e) => setAdd(e.target.value)} />
        <Button disabled={!/^\S+@\S+\.\S+$/.test(add)} loading={addM.isPending} onClick={() => addM.mutate()}>Add</Button>
      </Space.Compact>
    </Box>
  );
}

function SshKeys() {
  const keys = useG<Key[]>('/user/keys');
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [open, setOpen] = useState(false);
  const [form] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['g', '/user/keys'] });
  const add = useMutation({ mutationFn: (v: unknown) => g.post('/user/keys', v), onSuccess: () => { setOpen(false); refresh(); }, onError: (e: Error) => message.error(e.message) });
  const del = useMutation({ mutationFn: (id: number) => g.del(`/user/keys/${id}`), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });
  return (
    <Box title="SSH keys" extra={<GreenButton size="small" onClick={() => { form.resetFields(); setOpen(true); }}>New SSH key</GreenButton>}>
      <CommandBlock lines={['ssh-keygen -t ed25519 -C "you@example.com"', 'cat ~/.ssh/id_ed25519.pub   # paste this output']} />
      <Table<Key> rowKey="id" size="small" dataSource={keys.data} pagination={false} style={{ marginTop: 12 }} locale={{ emptyText: 'There are no SSH keys' }}
        columns={[
          { title: 'Title', dataIndex: 'title' },
          { title: 'Fingerprint', dataIndex: 'fingerprint', render: (v) => <Typography.Text code>{v}</Typography.Text> },
          { title: 'Added', width: 110, render: (_, k) => ago(k.created_at) },
          { title: 'Last used', width: 110, render: (_, k) => ago(k.last_used_at && !k.last_used_at.startsWith('0001') ? k.last_used_at : null) },
          { title: '', width: 80, render: (_, k) => <Popconfirm title="Delete this key?" onConfirm={() => del.mutate(k.id)}><Button size="small" danger>Delete</Button></Popconfirm> },
        ]} />
      <Modal open={open} title="New SSH key" onCancel={() => setOpen(false)} onOk={() => form.submit()} confirmLoading={add.isPending}>
        <Form form={form} layout="vertical" onFinish={add.mutate}>
          <Form.Item name="title" label="Title" rules={[{ required: true }]}><Input placeholder="e.g. Work laptop" /></Form.Item>
          <Form.Item name="key" label="Key" rules={[{ required: true }]}><Input.TextArea rows={4} placeholder="ssh-ed25519 AAAA..." /></Form.Item>
        </Form>
      </Modal>
    </Box>
  );
}

function GpgKeys() {
  const keys = useG<Gpg[]>('/user/gpg_keys');
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [open, setOpen] = useState(false);
  const [armored, setArmored] = useState('');
  const refresh = () => qc.invalidateQueries({ queryKey: ['g', '/user/gpg_keys'] });
  const add = useMutation({ mutationFn: () => g.post('/user/gpg_keys', { armored_public_key: armored }), onSuccess: () => { setOpen(false); setArmored(''); refresh(); }, onError: (e: Error) => message.error(e.message) });
  const del = useMutation({ mutationFn: (id: number) => g.del(`/user/gpg_keys/${id}`), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });
  return (
    <Box title="GPG keys (commit signing)" extra={<GreenButton size="small" onClick={() => setOpen(true)}>New GPG key</GreenButton>}>
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>Required to push to branches whose protection rule requires signed commits.</Typography.Paragraph>
      <Table<Gpg> rowKey="id" size="small" dataSource={keys.data} pagination={false} locale={{ emptyText: 'There are no GPG keys' }}
        columns={[
          { title: 'Key ID', dataIndex: 'key_id', render: (v) => <Typography.Text code>{v}</Typography.Text> },
          { title: 'Email', render: (_, k) => k.emails.map((e) => <Tag key={e.email} color={e.verified ? 'green' : 'default'}>{e.email}</Tag>) },
          { title: 'Added', width: 160, render: (_, k) => fmtTime(k.created_at) },
          { title: '', width: 80, render: (_, k) => <Popconfirm title="Delete this key?" onConfirm={() => del.mutate(k.id)}><Button size="small" danger>Delete</Button></Popconfirm> },
        ]} />
      <Modal open={open} title="New GPG key" onCancel={() => setOpen(false)} onOk={() => add.mutate()} confirmLoading={add.isPending} okButtonProps={{ disabled: !armored.trim() }} okText="Add GPG key">
        <CommandBlock lines={['gpg --armor --export you@example.com']} />
        <Input.TextArea rows={8} style={{ marginTop: 12 }} value={armored} onChange={(e) => setArmored(e.target.value)} placeholder="-----BEGIN PGP PUBLIC KEY BLOCK-----" />
      </Modal>
    </Box>
  );
}

interface GitToken { id: number; name: string; scopes: string[]; lastEight: string; issuedAt: string | null }
interface GitTokenList { tokens: GitToken[]; max: number; scopes: { value: string; label: string }[]; username: string }

/** 개인 git 토큰: assetGit 서버가 Gitea 에 발급한다. 값은 발급 직후 한 번만 보여 주고 어디에도 남기지 않는다. */
function GitTokens() {
  const user = useSession((s) => s.user);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const list = useQuery({ queryKey: ['git-tokens'], queryFn: () => api<GitTokenList>('/me/git-tokens') });
  const [open, setOpen] = useState(false);
  const [created, setCreated] = useState<{ name: string; token: string } | null>(null);
  const [form] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['git-tokens'] });
  const create = useMutation({
    mutationFn: (v: { name: string; scope: string }) => post<GitToken & { token: string }>('/me/git-tokens', v),
    onSuccess: (t) => { setOpen(false); setCreated({ name: t.name, token: t.token }); refresh(); },
    onError: (e: Error) => message.error(e.message),
  });
  const remove = useMutation({ mutationFn: (id: number) => apiDel(`/me/git-tokens/${id}`), onSuccess: () => { message.success('Token deleted'); refresh(); }, onError: (e: Error) => message.error(e.message) });
  const tokens = list.data?.tokens ?? [];
  const full = list.data ? tokens.length >= list.data.max : false;
  const username = list.data?.username ?? user?.giteaUsername ?? '';
  const scopeLabel = (s: string) => list.data?.scopes.find((x) => x.value === s)?.label ?? s;
  return (
    <Box title="Access tokens (personal access tokens)"
      extra={<GreenButton size="small" disabled={full || !list.data} onClick={() => { form.resetFields(); setOpen(true); }}>Generate new token</GreenButton>}>
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
        Use a token instead of a password for git clone and push over HTTPS. A token is shown only once, right after you generate it — copy it then.
        assetGit doesn't keep it. If you lose it, delete it and generate a new one.
      </Typography.Paragraph>
      {list.error && <Alert type="error" showIcon message={(list.error as Error).message} style={{ marginBottom: 12 }} />}
      {full && <Alert type="warning" showIcon message={`You can have up to ${list.data?.max} tokens. Delete one you no longer use.`} style={{ marginBottom: 12 }} />}
      <Table<GitToken> rowKey="id" size="small" loading={list.isLoading} dataSource={tokens} pagination={false} locale={{ emptyText: 'There are no tokens' }}
        columns={[
          { title: 'Name', dataIndex: 'name' },
          { title: 'Scope', render: (_, t) => t.scopes.map((s) => <Tag key={s}>{scopeLabel(s)}</Tag>) },
          { title: 'Token', width: 150, render: (_, t) => <Typography.Text code>…{t.lastEight}</Typography.Text> },
          { title: 'Created', width: 160, render: (_, t) => (t.issuedAt ? fmtTime(t.issuedAt) : '—') },
          { title: '', width: 80, render: (_, t) => (
            <Popconfirm title="Delete this token?" description="git commands that use it will stop working." onConfirm={() => remove.mutate(t.id)}>
              <Button size="small" danger>Delete</Button>
            </Popconfirm>
          ) },
        ]} />
      <div style={{ marginTop: 16 }}>
        <CommandBlock lines={[
          `git config --global user.name "${user?.displayName ?? username}"`,
          'git config --global user.email "you@example.com"',
          'git config --global credential.helper manager   # Windows: remembers the token after the first use',
          `# Username: ${username}   Password: your token`,
        ]} />
      </div>
      <Modal open={open} title="Generate new token" onCancel={() => setOpen(false)} onOk={() => form.submit()} confirmLoading={create.isPending} okText="Generate token">
        <Form form={form} layout="vertical" initialValues={{ scope: 'write:repository' }} onFinish={create.mutate}>
          <Form.Item name="name" label="Name" extra="What it's for, e.g. the PC that uses it." rules={[{ required: true, message: 'Enter a name' }, { pattern: /^[A-Za-z0-9][A-Za-z0-9 ._-]{0,49}$/, message: "Up to 50 letters, digits, space, '.', '_', '-'" }]}>
            <Input placeholder="e.g. Work laptop" maxLength={50} />
          </Form.Item>
          <Form.Item name="scope" label="Scope">
            <Select options={list.data?.scopes ?? []} />
          </Form.Item>
        </Form>
      </Modal>
      <Modal open={!!created} title={`Token "${created?.name ?? ''}" generated`} onCancel={() => setCreated(null)} maskClosable={false}
        footer={<Button type="primary" onClick={() => setCreated(null)}>I copied it</Button>}>
        <Alert type="warning" showIcon message="Copy this token now. You won't be able to see it again." style={{ marginBottom: 12 }} />
        <Typography.Paragraph copyable={{ text: created?.token ?? '' }} style={{ fontFamily: 'monospace', wordBreak: 'break-all', background: gh.subtle, padding: 8, borderRadius: 6 }}>
          {created?.token}
        </Typography.Paragraph>
        <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
          The first time git asks, enter <Typography.Text code>{username}</Typography.Text> as the username and this token as the password.
        </Typography.Paragraph>
      </Modal>
    </Box>
  );
}

function MyTeams() {
  const orgs = useG<Org[]>('/user/orgs?limit=100');
  const teams = useG<(GTeam & { organization?: { username: string } })[]>('/user/teams?limit=100');
  const nav = useNavigate();
  return (
    <Space direction="vertical" size="large" style={{ width: '100%' }}>
      <Box title="Organizations">
        <Table<Org> rowKey="id" size="small" dataSource={orgs.data} pagination={false} onRow={(o) => ({ onClick: () => nav(`/orgs/${o.username}`), style: { cursor: 'pointer' } })}
          columns={[{ title: 'Organization', dataIndex: 'username' }, { title: 'Name', dataIndex: 'full_name' }, { title: 'Description', dataIndex: 'description' }]} />
      </Box>
      <Box title="Teams">
        <Table rowKey="id" size="small" dataSource={teams.data} pagination={false}
          columns={[{ title: 'Organization', render: (_, t) => t.organization?.username }, { title: 'Team', dataIndex: 'name' }, { title: 'Permission', dataIndex: 'permission' }]} />
      </Box>
    </Space>
  );
}

function RepoList({ path, title }: { path: string; title: string }) {
  const [page, setPage] = useState(1);
  const list = useGList<Repo>(`${path}?page=${page}&limit=20`);
  const nav = useNavigate();
  return (
    <Box title={title}>
      <Table<Repo> rowKey="id" size="small" loading={list.isLoading} dataSource={list.data?.items} locale={{ emptyText: 'No repositories' }}
        pagination={{ current: page, pageSize: 20, total: list.data?.total, onChange: setPage }}
        onRow={(r) => ({ onClick: () => nav(`/repos/${r.full_name}`), style: { cursor: 'pointer' } })}
        columns={[{ title: 'Repository', dataIndex: 'full_name' }, { title: 'Description', dataIndex: 'description' }, { title: 'Updated', width: 120, render: (_, r) => ago(r.updated_at) }]} />
    </Box>
  );
}

