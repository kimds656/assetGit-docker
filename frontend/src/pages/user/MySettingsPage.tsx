import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Form, Input, Menu, Modal, Popconfirm, Select, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { GTeam, GUser, g, useG, useGList } from '../../api/gitea';
import { useSession } from '../../store/session';
import { Box, CommandBlock, GreenButton, gh } from '../../theme';
import { ago, fmtTime } from '../../util/format';

interface Email { email: string; primary: boolean; verified: boolean }
interface Key { id: number; title: string; key: string; fingerprint: string; created_at: string; read_only?: boolean; last_used_at?: string }
interface Gpg { id: number; key_id: string; primary_key_id?: string; emails: { email: string; verified: boolean }[]; created_at: string; can_sign: boolean }
interface Settings { full_name: string; website: string; description: string; location: string; language: string; hide_email: boolean; hide_activity: boolean; diff_view_style: string; theme: string }
interface Repo { id: number; full_name: string; description: string; updated_at: string }
interface Org { id: number; username: string; full_name: string; description: string }

/** 내 설정(GitHub Settings): 프로필·이메일·SSH 키·GPG 키·소속 팀·별표·지켜보는 저장소·git 토큰 안내. */
export default function MySettingsPage() {
  const [sec, setSec] = useState('profile');
  return (
    <div style={{ display: 'flex', gap: 24, alignItems: 'flex-start' }}>
      <Menu mode="inline" selectedKeys={[sec]} onClick={(e) => setSec(e.key)} style={{ width: 200, flex: 'none', borderInlineEnd: 'none' }}
        items={[
          { key: 'profile', label: 'Public profile' }, { key: 'emails', label: 'Emails' }, { key: 'ssh', label: 'SSH keys' }, { key: 'gpg', label: 'GPG keys' },
          { key: 'token', label: 'Access tokens' }, { key: 'teams', label: 'Organizations and teams' }, { key: 'stars', label: 'Starred repositories' }, { key: 'watching', label: 'Watched repositories' },
        ]} />
      <div style={{ flex: 1, minWidth: 0, maxWidth: 960 }}>
        {sec === 'profile' && <Profile />}
        {sec === 'emails' && <Emails />}
        {sec === 'ssh' && <SshKeys />}
        {sec === 'gpg' && <GpgKeys />}
        {sec === 'token' && <TokenHelp />}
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

function TokenHelp() {
  const user = useSession((s) => s.user);
  const server = useG<{ version: string }>('/version');
  return (
    <Box title="Access tokens (personal access tokens)">
      <Typography.Paragraph>
        Use a token instead of a password for git clone and push over HTTPS. Only you can see your token, so assetGit does not create one for you.
        Create one in Gitea (Settings → Applications); the <Typography.Text code>write:repository</Typography.Text> scope is all you need.
      </Typography.Paragraph>
      <Alert type="info" showIcon message="If you need to sign in to Gitea, ask an administrator to reset your Gitea password (separate from your assetGit sign-in)." />
      <div style={{ marginTop: 12 }}>
        <CommandBlock lines={[
          `git config --global user.name "${user?.displayName ?? user?.giteaUsername ?? ''}"`,
          'git config --global user.email "you@example.com"',
          'git config --global credential.helper manager   # Windows: remembers the token after the first use',
          `# Username: ${user?.giteaUsername ?? ''}   Password: your token`,
        ]} />
      </div>
      <div style={{ color: gh.muted, fontSize: 12, marginTop: 8 }}>Gitea {server.data?.version}</div>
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

