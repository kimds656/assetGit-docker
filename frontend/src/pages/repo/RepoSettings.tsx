import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, AutoComplete, Button, Checkbox, Form, Input, Modal, Popconfirm, Radio, Select, Space, Switch, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, post, put } from '../../api/client';
import { GTeam, GUser, enc, g, useG } from '../../api/gitea';
import { Box, GreenButton, Label, gh } from '../../theme';
import { ago, fmtTime } from '../../util/format';

const err = (message: { error: (s: string) => void }) => (e: Error) => message.error(e.message);

// ------------------------------------------------------------------ 일반

interface RepoFull {
  name: string; full_name: string; description: string; website: string; private: boolean; archived: boolean; default_branch: string; template: boolean;
  has_issues: boolean; has_wiki: boolean; has_projects: boolean; has_releases: boolean; has_packages: boolean; has_actions: boolean; has_pull_requests: boolean;
  allow_merge_commits: boolean; allow_rebase: boolean; allow_rebase_explicit: boolean; allow_squash_merge: boolean; allow_fast_forward_only_merge: boolean;
  default_merge_style: string; default_delete_branch_after_merge: boolean; ignore_whitespace_conflicts: boolean;
}

export function GeneralSettings({ owner, repo, branches }: { owner: string; repo: string; branches: string[] }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}`;
  const info = useG<RepoFull>(base);
  const topics = useG<{ topics: string[] }>(`${base}/topics`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [form] = Form.useForm();
  const save = useMutation({
    mutationFn: async (v: Partial<RepoFull> & { topics?: string[] }) => {
      const { topics: t, ...rest } = v;
      await g.patch(base, rest);
      if (t) await g.put(`${base}/topics`, { topics: t });
    },
    onSuccess: () => { qc.invalidateQueries(); message.success('Saved'); },
    onError: err(message),
  });
  if (!info.data) return null;
  const units: [keyof RepoFull, string][] = [['has_issues', 'Issues'], ['has_pull_requests', 'Pull requests'], ['has_wiki', 'Wikis'], ['has_projects', 'Projects'], ['has_releases', 'Releases'], ['has_packages', 'Packages'], ['has_actions', 'Actions (pipelines)']];
  const merges: [keyof RepoFull, string][] = [['allow_merge_commits', 'Allow merge commits'], ['allow_squash_merge', 'Allow squash merging'], ['allow_rebase', 'Allow rebase merging'], ['allow_rebase_explicit', 'Allow rebase with merge commit'], ['allow_fast_forward_only_merge', 'Allow fast-forward only']];
  return (
    <Form form={form} layout="vertical" initialValues={{ ...info.data, topics: topics.data?.topics ?? [] }} key={`${info.dataUpdatedAt}-${topics.dataUpdatedAt}`} onFinish={save.mutate} style={{ maxWidth: 720 }}>
      <Box title="General">
        <Form.Item name="description" label="Description"><Input /></Form.Item>
        <Form.Item name="website" label="Website"><Input /></Form.Item>
        <Form.Item name="topics" label="Topics"><Select mode="tags" tokenSeparators={[',', ' ']} /></Form.Item>
        <Form.Item name="default_branch" label="Default branch"><Select options={branches.map((b) => ({ value: b, label: b }))} /></Form.Item>
        <Form.Item name="private" label="Visibility" valuePropName="checked"><Switch checkedChildren="Private (members only)" unCheckedChildren="Internal (signed-in users)" /></Form.Item>
        <Form.Item name="template" valuePropName="checked"><Checkbox>Template repository (use as a template for new repositories)</Checkbox></Form.Item>
      </Box>
      <Box title="Features" style={{ marginTop: 16 }}>
        <Space wrap>{units.map(([k, l]) => <Form.Item key={k} name={k} valuePropName="checked" noStyle><Checkbox>{l}</Checkbox></Form.Item>)}</Space>
      </Box>
      <Box title="Pull Requests" style={{ marginTop: 16 }}>
        <Space wrap>{merges.map(([k, l]) => <Form.Item key={k} name={k} valuePropName="checked" noStyle><Checkbox>{l}</Checkbox></Form.Item>)}</Space>
        <Form.Item name="default_merge_style" label="Default merge style" style={{ marginTop: 12 }}>
          <Select options={[{ value: 'merge', label: 'Create a merge commit' }, { value: 'squash', label: 'Squash and merge' }, { value: 'rebase', label: 'Rebase and merge' }, { value: 'rebase-merge', label: 'Rebase with merge commit' }, { value: 'fast-forward-only', label: 'Fast-forward only' }]} />
        </Form.Item>
        <Form.Item name="default_delete_branch_after_merge" valuePropName="checked" noStyle><Checkbox>Automatically delete head branches (default)</Checkbox></Form.Item>
      </Box>
      <GreenButton htmlType="submit" loading={save.isPending} style={{ marginTop: 16 }}>Save changes</GreenButton>
    </Form>
  );
}

// ------------------------------------------------------------------ 협업자·팀(관리자 지정)

interface Perm { permission: string; role_name?: string }
const PERM_LABEL: Record<string, string> = { read: 'Read', write: 'Write', admin: 'Admin', owner: 'Owner', none: 'None' };
const PERM_COLOR: Record<string, string> = { read: 'default', write: 'blue', admin: 'red', owner: 'purple' };

/** 사람 찾기(Gitea 사용자 검색). */
export function UserPicker({ onPick, placeholder = 'Search by username or name' }: { onPick: (login: string) => void; placeholder?: string }) {
  const [q, setQ] = useState('');
  const found = useQuery({ queryKey: ['usersearch', q], queryFn: () => g.get<{ data: GUser[] }>(`/users/search?q=${enc(q)}&limit=10`), enabled: q.length >= 1 });
  return (
    <AutoComplete style={{ width: 280 }} value={q} onChange={setQ} placeholder={placeholder}
      onSelect={(v: string) => { onPick(v); setQ(''); }}
      options={(found.data?.data ?? []).map((u) => ({ value: u.login, label: `${u.login}${u.full_name ? ` (${u.full_name})` : ''}` }))} />
  );
}

export function AccessSettings({ owner, repo }: { owner: string; repo: string }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}`;
  const collabs = useG<GUser[]>(`${base}/collaborators?limit=100`);
  const perms = useQuery({
    queryKey: ['collabperms', base, collabs.data?.map((c) => c.login).join()],
    queryFn: async () => Object.fromEntries(await Promise.all((collabs.data ?? []).map(async (c) => [c.login, await g.get<Perm>(`${base}/collaborators/${enc(c.login)}/permission`)]))) as Record<string, Perm>,
    enabled: !!collabs.data,
  });
  const teams = useG<GTeam[]>(`${base}/teams`);
  const orgTeams = useG<GTeam[]>(`/orgs/${enc(owner)}/teams?limit=100`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [perm, setPerm] = useState('write');
  const refresh = () => qc.invalidateQueries();
  const setCollab = useMutation({ mutationFn: ({ u, p }: { u: string; p: string }) => g.put(`${base}/collaborators/${enc(u)}`, { permission: p }), onSuccess: refresh, onError: err(message) });
  const delCollab = useMutation({ mutationFn: (u: string) => g.del(`${base}/collaborators/${enc(u)}`), onSuccess: refresh, onError: err(message) });
  const addTeam = useMutation({ mutationFn: (t: string) => g.put(`${base}/teams/${enc(t)}`), onSuccess: refresh, onError: err(message) });
  const delTeam = useMutation({ mutationFn: (t: string) => g.del(`${base}/teams/${enc(t)}`), onSuccess: refresh, onError: err(message) });
  const nav = useNavigate();
  return (
    <Space direction="vertical" size="large" style={{ width: '100%', maxWidth: 960 }}>
      <Box title="Collaborators" extra={<Space><Select size="small" value={perm} onChange={setPerm} style={{ width: 100 }} options={['read', 'write', 'admin'].map((p) => ({ value: p, label: PERM_LABEL[p] }))} /><UserPicker onPick={(u) => setCollab.mutate({ u, p: perm })} placeholder="Add people" /></Space>}>
        <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
          <b>Admin</b> can change this repository's settings, protection rules, webhooks and collaborators (project admin). <b>Write</b> can push branches and open pull requests; <b>Read</b> can only view and clone.
        </Typography.Paragraph>
        <Table<GUser> rowKey="id" size="small" loading={collabs.isLoading} dataSource={collabs.data} pagination={false} locale={{ emptyText: 'No collaborators (team access only)' }}
          columns={[
            { title: 'User', render: (_, u) => <>{u.login} <span style={{ color: gh.muted }}>{u.full_name}</span></> },
            { title: 'Email', dataIndex: 'email' },
            { title: 'Role', width: 160, render: (_, u) => (
              <Select size="small" style={{ width: 120 }} value={perms.data?.[u.login]?.permission} onChange={(p) => setCollab.mutate({ u: u.login, p })}
                options={['read', 'write', 'admin'].map((p) => ({ value: p, label: PERM_LABEL[p] }))} />) },
            { title: '', width: 80, render: (_, u) => <Popconfirm title="Remove this collaborator?" onConfirm={() => delCollab.mutate(u.login)}><Button size="small" danger>Remove</Button></Popconfirm> },
          ]} />
      </Box>
      <Box title="Teams" extra={<Select size="small" style={{ width: 220 }} placeholder="Add teams" value={null} onChange={(t) => t && addTeam.mutate(t)}
        options={(orgTeams.data ?? []).filter((t) => !(teams.data ?? []).some((x) => x.id === t.id)).map((t) => ({ value: t.name, label: `${t.name} (${PERM_LABEL[t.permission] ?? t.permission})` }))} />}>
        <Table<GTeam> rowKey="id" size="small" loading={teams.isLoading} dataSource={teams.data} pagination={false} locale={{ emptyText: 'No teams' }}
          columns={[
            { title: 'Team', render: (_, t) => <a onClick={() => nav(`/orgs/${owner}?tab=teams&team=${t.id}`)}>{t.name}</a> },
            { title: 'Role', width: 120, render: (_, t) => <Tag color={PERM_COLOR[t.permission]}>{PERM_LABEL[t.permission] ?? t.permission}</Tag> },
            { title: 'Description', dataIndex: 'description' },
            { title: '', width: 80, render: (_, t) => t.name !== 'Owners' && <Popconfirm title="Remove this team from the repository?" onConfirm={() => delTeam.mutate(t.name)}><Button size="small" danger>Remove</Button></Popconfirm> },
          ]} />
      </Box>
    </Space>
  );
}

// ------------------------------------------------------------------ 태그 보호

interface TagProt { id: number; name_pattern: string; whitelist_usernames: string[] | null; whitelist_teams: string[] | null; created_at: string }

export function TagProtections({ owner, repo }: { owner: string; repo: string }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}/tag_protections`;
  const list = useG<TagProt[]>(base);
  const orgTeams = useG<GTeam[]>(`/orgs/${enc(owner)}/teams?limit=100`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [edit, setEdit] = useState<Partial<TagProt> | null>(null);
  const [form] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['g', base] });
  const save = useMutation({ mutationFn: (v: unknown) => (edit?.id ? g.patch(`${base}/${edit.id}`, v) : g.post(base, v)), onSuccess: () => { setEdit(null); refresh(); }, onError: err(message) });
  const remove = useMutation({ mutationFn: (id: number) => g.del(`${base}/${id}`), onSuccess: refresh, onError: err(message) });
  return (
    <Box title="Protected tags" extra={<Button size="small" onClick={() => { form.resetFields(); setEdit({}); }}>Add rule</Button>} style={{ maxWidth: 960 }}>
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>Only the listed users and teams can create or delete tags matching this pattern (e.g. v*). This keeps release tags from being changed by anyone else.</Typography.Paragraph>
      <Table<TagProt> rowKey="id" size="small" dataSource={list.data} pagination={false} locale={{ emptyText: 'No rules' }}
        columns={[
          { title: 'Pattern', dataIndex: 'name_pattern', render: (v) => <Typography.Text code>{v}</Typography.Text> },
          { title: 'Allowed users', render: (_, t) => (t.whitelist_usernames ?? []).join(', ') },
          { title: 'Allowed teams', render: (_, t) => (t.whitelist_teams ?? []).join(', ') },
          { title: '', width: 140, render: (_, t) => <Space><Button size="small" onClick={() => { form.setFieldsValue(t); setEdit(t); }}>Edit</Button><Popconfirm title="Delete this?" onConfirm={() => remove.mutate(t.id)}><Button size="small" danger>Delete</Button></Popconfirm></Space> },
        ]} />
      <Modal open={!!edit} title="Protected tag rule" onCancel={() => setEdit(null)} onOk={() => form.submit()} confirmLoading={save.isPending}>
        <Form form={form} layout="vertical" onFinish={save.mutate}>
          <Form.Item name="name_pattern" label="Tag pattern" rules={[{ required: true }]}><Input placeholder="v*" /></Form.Item>
          <Form.Item name="whitelist_usernames" label="Allowed users"><Select mode="tags" /></Form.Item>
          <Form.Item name="whitelist_teams" label="Allowed teams"><Select mode="multiple" options={(orgTeams.data ?? []).map((t) => ({ value: t.name, label: t.name }))} /></Form.Item>
        </Form>
      </Modal>
    </Box>
  );
}

// ------------------------------------------------------------------ 웹훅(저장소·조직 공용)

interface Hook { id: number; type: string; active: boolean; events: string[]; branch_filter?: string; config: { url: string; content_type?: string }; updated_at: string }
const HOOK_EVENTS = ['push', 'create', 'delete', 'fork', 'issues', 'issue_comment', 'issue_label', 'issue_assign', 'issue_milestone', 'pull_request', 'pull_request_review_approved', 'pull_request_review_rejected', 'pull_request_review_comment', 'pull_request_sync', 'pull_request_label', 'pull_request_assign', 'pull_request_milestone', 'pull_request_comment', 'release', 'wiki', 'repository', 'package', 'status', 'workflow_run', 'workflow_job'];

export function Webhooks({ base, title = 'Webhooks' }: { base: string; title?: string }) {
  const hooks = useG<Hook[]>(`${base}/hooks`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [edit, setEdit] = useState<Partial<Hook> | null>(null);
  const [form] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['g', `${base}/hooks`] });
  const save = useMutation({
    mutationFn: (v: { url: string; secret?: string; type: string; events: string[]; active: boolean; branch_filter?: string; content_type: string }) => {
      const config: Record<string, string> = { url: v.url, content_type: v.content_type };
      if (v.secret) config.secret = v.secret;
      const body = { type: v.type, config, events: v.events, active: v.active, branch_filter: v.branch_filter || '*' };
      return edit?.id ? g.patch(`${base}/hooks/${edit.id}`, body) : g.post(`${base}/hooks`, body);
    },
    onSuccess: () => { setEdit(null); refresh(); message.success('Saved'); },
    onError: err(message),
  });
  const remove = useMutation({ mutationFn: (id: number) => g.del(`${base}/hooks/${id}`), onSuccess: refresh, onError: err(message) });
  const test = useMutation({ mutationFn: (id: number) => g.post(`${base}/hooks/${id}/tests`), onSuccess: () => message.success('Test delivery sent'), onError: err(message) });
  const isRepo = base.startsWith('/repos/');
  return (
    <Box title={title} extra={<Button size="small" onClick={() => { form.resetFields(); form.setFieldsValue({ type: 'gitea', content_type: 'json', active: true, events: ['push', 'pull_request'], branch_filter: '*' }); setEdit({}); }}>Add webhook</Button>} style={{ maxWidth: 960 }}>
      {hooks.isError && <Alert type="error" message={(hooks.error as Error).message} />}
      <Table<Hook> rowKey="id" size="small" dataSource={hooks.data} pagination={false} locale={{ emptyText: 'No webhooks' }}
        columns={[
          { title: 'Payload URL', render: (_, h) => <><Typography.Text code>{h.config.url}</Typography.Text> <Tag>{h.type}</Tag></> },
          { title: 'Events', render: (_, h) => h.events.join(', ') },
          { title: 'Status', width: 70, render: (_, h) => (h.active ? <Tag color="green">Active</Tag> : <Tag>Inactive</Tag>) },
          { title: '', width: 210, render: (_, h) => (
            <Space>
              {isRepo && <Button size="small" onClick={() => test.mutate(h.id)}>Test</Button>}
              <Button size="small" onClick={() => { form.setFieldsValue({ ...h, url: h.config.url, content_type: h.config.content_type ?? 'json', secret: '' }); setEdit(h); }}>Edit</Button>
              <Popconfirm title="Delete this?" onConfirm={() => remove.mutate(h.id)}><Button size="small" danger>Delete</Button></Popconfirm>
            </Space>) },
        ]} />
      <Modal width={720} open={!!edit} title={edit?.id ? 'Edit webhook' : 'Add webhook'} onCancel={() => setEdit(null)} onOk={() => form.submit()} confirmLoading={save.isPending}>
        <Form form={form} layout="vertical" onFinish={save.mutate}>
          <Form.Item name="type" label="Type"><Radio.Group options={['gitea', 'slack', 'msteams', 'dingtalk', 'discord', 'telegram', 'matrix', 'feishu', 'wechatwork', 'packagist'].map((v) => ({ value: v, label: v }))} /></Form.Item>
          <Form.Item name="url" label="Payload URL" rules={[{ required: true, type: 'url' }]}><Input /></Form.Item>
          <Form.Item name="content_type" label="Content type"><Radio.Group options={[{ value: 'json', label: 'JSON' }, { value: 'form', label: 'form' }]} /></Form.Item>
          <Form.Item name="secret" label={edit?.id ? 'Secret (only to change it)' : 'Secret'}><Input.Password autoComplete="new-password" /></Form.Item>
          <Form.Item name="events" label="Events"><Select mode="multiple" options={HOOK_EVENTS.map((e) => ({ value: e, label: e }))} /></Form.Item>
          <Form.Item name="branch_filter" label="Branch filter (glob)"><Input /></Form.Item>
          <Form.Item name="active" valuePropName="checked"><Checkbox>Active</Checkbox></Form.Item>
        </Form>
      </Modal>
    </Box>
  );
}

// ------------------------------------------------------------------ 배포 키

interface DeployKey { id: number; title: string; key: string; fingerprint: string; read_only: boolean; created_at: string }

export function DeployKeys({ owner, repo }: { owner: string; repo: string }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}/keys`;
  const keys = useG<DeployKey[]>(base);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [open, setOpen] = useState(false);
  const [form] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['g', base] });
  const add = useMutation({ mutationFn: (v: unknown) => g.post(base, v), onSuccess: () => { setOpen(false); refresh(); }, onError: err(message) });
  const remove = useMutation({ mutationFn: (id: number) => g.del(`${base}/${id}`), onSuccess: refresh, onError: err(message) });
  return (
    <Box title="Deploy keys" extra={<Button size="small" onClick={() => { form.resetFields(); form.setFieldsValue({ read_only: true }); setOpen(true); }}>Add deploy key</Button>} style={{ maxWidth: 960 }}>
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>A deploy key lets a deployment server fetch only this repository over SSH (instead of a personal account).</Typography.Paragraph>
      <Table<DeployKey> rowKey="id" size="small" dataSource={keys.data} pagination={false} locale={{ emptyText: 'No deploy keys' }}
        columns={[
          { title: 'Title', dataIndex: 'title' },
          { title: 'Fingerprint', dataIndex: 'fingerprint', render: (v) => <Typography.Text code>{v}</Typography.Text> },
          { title: 'Access', width: 90, render: (_, k) => (k.read_only ? <Tag>Read</Tag> : <Tag color="red">Write</Tag>) },
          { title: 'Added', width: 120, render: (_, k) => ago(k.created_at) },
          { title: '', width: 80, render: (_, k) => <Popconfirm title="Delete this?" onConfirm={() => remove.mutate(k.id)}><Button size="small" danger>Delete</Button></Popconfirm> },
        ]} />
      <Modal open={open} title="Add deploy key" onCancel={() => setOpen(false)} onOk={() => form.submit()} confirmLoading={add.isPending}>
        <Form form={form} layout="vertical" onFinish={add.mutate}>
          <Form.Item name="title" label="Title" rules={[{ required: true }]}><Input placeholder="deploy-dev server" /></Form.Item>
          <Form.Item name="key" label="Key" rules={[{ required: true }]}><Input.TextArea rows={4} placeholder="ssh-ed25519 AAAA..." /></Form.Item>
          <Form.Item name="read_only" valuePropName="checked"><Checkbox>Read-only (recommended)</Checkbox></Form.Item>
        </Form>
      </Modal>
    </Box>
  );
}

// ------------------------------------------------------------------ Actions 비밀값·변수(저장소·조직 공용)

interface Secret { name: string; created_at?: string; created?: string; description?: string }
interface Variable { name: string; data: string; description?: string }

export function ActionsSecrets({ base }: { base: string }) {
  const secrets = useG<Secret[]>(`${base}/actions/secrets`);
  const vars = useG<Variable[]>(`${base}/actions/variables`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [sOpen, setSOpen] = useState<string | null>(null);
  const [vEdit, setVEdit] = useState<Partial<Variable> | null>(null);
  const [sForm] = Form.useForm();
  const [vForm] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['g'] });
  const saveSecret = useMutation({ mutationFn: (v: { name: string; data: string }) => g.put(`${base}/actions/secrets/${enc(v.name)}`, { data: v.data }), onSuccess: () => { setSOpen(null); refresh(); message.success('Saved (the value cannot be viewed again)'); }, onError: err(message) });
  const delSecret = useMutation({ mutationFn: (n: string) => g.del(`${base}/actions/secrets/${enc(n)}`), onSuccess: refresh, onError: err(message) });
  const saveVar = useMutation({
    mutationFn: (v: { name: string; value: string }) => (vEdit?.name ? g.put(`${base}/actions/variables/${enc(vEdit.name)}`, { name: v.name, value: v.value }) : g.post(`${base}/actions/variables/${enc(v.name)}`, { value: v.value })),
    onSuccess: () => { setVEdit(null); refresh(); }, onError: err(message),
  });
  const delVar = useMutation({ mutationFn: (n: string) => g.del(`${base}/actions/variables/${enc(n)}`), onSuccess: refresh, onError: err(message) });
  const managed = (n: string) => /^DB_(WORK|CI|DEV|PROD|ADMIN|READONLY)_/.test(n) || /^(WORK|CI)_SCHEMA_PW$/.test(n);
  const NAME = { pattern: /^[A-Za-z_][A-Za-z0-9_]*$/, message: 'Letters, digits and _ only (must not start with GITEA_ or GITHUB_)' };
  return (
    <Space direction="vertical" size="large" style={{ width: '100%', maxWidth: 960 }}>
      <Box title="Actions secrets" extra={<Button size="small" onClick={() => { sForm.resetFields(); setSOpen(''); }}>New repository secret</Button>}>
        <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
          Values cannot be viewed again after they are saved. Entries marked <Tag color="orange">managed by assetGit</Tag> are set by Admin → DB connections / DB environments; change them there.
        </Typography.Paragraph>
        <Table<Secret> rowKey="name" size="small" dataSource={secrets.data} pagination={false} locale={{ emptyText: 'No secrets' }}
          columns={[
            { title: 'Name', render: (_, s) => <><Typography.Text code>{s.name}</Typography.Text> {managed(s.name) && <Tag color="orange">managed by assetGit</Tag>}</> },
            { title: 'Created', width: 160, render: (_, s) => fmtTime(s.created_at ?? s.created) },
            { title: '', width: 150, render: (_, s) => <Space><Button size="small" onClick={() => { sForm.setFieldsValue({ name: s.name, data: '' }); setSOpen(s.name); }}>Update</Button><Popconfirm title="Delete this?" onConfirm={() => delSecret.mutate(s.name)}><Button size="small" danger>Delete</Button></Popconfirm></Space> },
          ]} />
      </Box>
      <Box title="Actions variables" extra={<Button size="small" onClick={() => { vForm.resetFields(); setVEdit({}); }}>New repository variable</Button>}>
        <Table<Variable> rowKey="name" size="small" dataSource={vars.data} pagination={false} locale={{ emptyText: 'No variables' }}
          columns={[
            { title: 'Name', render: (_, v) => <Typography.Text code>{v.name}</Typography.Text> },
            { title: 'Value', dataIndex: 'data' },
            { title: '', width: 140, render: (_, v) => <Space><Button size="small" onClick={() => { vForm.setFieldsValue({ name: v.name, value: v.data }); setVEdit(v); }}>Edit</Button><Popconfirm title="Delete this?" onConfirm={() => delVar.mutate(v.name)}><Button size="small" danger>Delete</Button></Popconfirm></Space> },
          ]} />
      </Box>
      <Modal open={sOpen !== null} title="Secret" onCancel={() => setSOpen(null)} onOk={() => sForm.submit()} confirmLoading={saveSecret.isPending}>
        <Form form={sForm} layout="vertical" onFinish={saveSecret.mutate}>
          <Form.Item name="name" label="Name" rules={[{ required: true }, NAME]}><Input disabled={!!sOpen} /></Form.Item>
          <Form.Item name="data" label="Value" rules={[{ required: true }]}><Input.Password autoComplete="new-password" /></Form.Item>
        </Form>
      </Modal>
      <Modal open={!!vEdit} title="Variable" onCancel={() => setVEdit(null)} onOk={() => vForm.submit()} confirmLoading={saveVar.isPending}>
        <Form form={vForm} layout="vertical" onFinish={saveVar.mutate}>
          <Form.Item name="name" label="Name" rules={[{ required: true }, NAME]}><Input /></Form.Item>
          <Form.Item name="value" label="Value" rules={[{ required: true }]}><Input.TextArea rows={3} /></Form.Item>
        </Form>
      </Modal>
    </Space>
  );
}

// ------------------------------------------------------------------ 알림 메일(assetGit)

interface Notify { emails: string; events: string[]; enabled: boolean; lastSentAt?: string; lastResult?: string; updatedBy?: string; mailConfigured: boolean; allEvents: string[] }
const EVENT_LABEL: Record<string, string> = { pull_request: 'Pull request opened, merged, closed or review requested', pull_request_review: 'Pull request reviews (approved, changes requested)', release: 'Release published', workflow_run: 'Pipeline failed', push: 'Commits to dev or main', issues: 'Issue opened or closed' };

export function NotifySettings({ owner, repo }: { owner: string; repo: string }) {
  const path = `/repos/${owner}/${repo}/notify`;
  const n = useQuery({ queryKey: ['notify', owner, repo], queryFn: () => api<Notify>(path) });
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [form] = Form.useForm();
  const save = useMutation({ mutationFn: (v: unknown) => put<Notify>(path, v), onSuccess: () => { qc.invalidateQueries({ queryKey: ['notify', owner, repo] }); message.success('Saved'); }, onError: err(message) });
  const test = useMutation({ mutationFn: () => post<{ result: string }>(`${path}/test`), onSuccess: (r) => { message.info(r.result); qc.invalidateQueries({ queryKey: ['notify', owner, repo] }); }, onError: err(message) });
  if (n.isError) return <Alert type="error" message={(n.error as Error).message} />;
  if (!n.data) return null;
  return (
    <Box title="Project notification mail" style={{ maxWidth: 800 }} extra={n.data.enabled ? <Label color={gh.success}>On</Label> : <Label>Off</Label>}>
      {!n.data.mailConfigured && <Alert type="warning" showIcon style={{ marginBottom: 12 }} message="Mail server is not configured" description="Settings are saved, but no mail is sent. An operator must set SPRING_MAIL_HOST (and PORT, USERNAME, PASSWORD) on the assetGit server." />}
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
        Sent to this project's shared addresses (e.g. a team mailing list). Personal Gitea notifications (review requests, mentions) go to each user's account email (Admin → Users).
      </Typography.Paragraph>
      <Form form={form} layout="vertical" initialValues={{ emails: n.data.emails.split(',').filter(Boolean).join('\n'), events: n.data.events, enabled: n.data.enabled }} key={n.dataUpdatedAt} onFinish={(v) => save.mutate({ ...v, emails: v.emails })}>
        <Form.Item name="emails" label="Recipients (one per line, up to 30)"><Input.TextArea rows={4} placeholder={'dev-team@company.co.kr\nlead@company.co.kr'} /></Form.Item>
        <Form.Item name="events" label="Events to send"><Checkbox.Group options={n.data.allEvents.map((e) => ({ value: e, label: EVENT_LABEL[e] ?? e }))} style={{ display: 'grid', gap: 6 }} /></Form.Item>
        <Form.Item name="enabled" valuePropName="checked"><Checkbox>Enable notifications</Checkbox></Form.Item>
        <Space>
          <GreenButton htmlType="submit" loading={save.isPending}>Save</GreenButton>
          <Button onClick={() => test.mutate()} loading={test.isPending}>Send test mail</Button>
        </Space>
      </Form>
      <div style={{ marginTop: 12, color: gh.muted, fontSize: 12 }}>
        Last sent: {n.data.lastSentAt ? `${fmtTime(n.data.lastSentAt)} · ${n.data.lastResult}` : 'never'} {n.data.updatedBy && `· last updated by ${n.data.updatedBy}`}
        <br />Events are received only when the organization webhook is connected to assetGit (Admin → Organizations → Connect webhook).
      </div>
    </Box>
  );
}

// ------------------------------------------------------------------ 위험 영역

export function DangerZone({ owner, repo, isPortalAdmin, archived }: { owner: string; repo: string; isPortalAdmin: boolean; archived?: boolean }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}`;
  const qc = useQueryClient();
  const nav = useNavigate();
  const { message } = App.useApp();
  const [confirm, setConfirm] = useState('');
  const [newOwner, setNewOwner] = useState('');
  const archive = useMutation({ mutationFn: () => g.patch(base, { archived: !archived }), onSuccess: () => qc.invalidateQueries(), onError: err(message) });
  const transfer = useMutation({ mutationFn: () => g.post(`${base}/transfer`, { new_owner: newOwner }, { admin: true }), onSuccess: () => { message.success('Repository transferred'); nav(`/repos/${newOwner}/${repo}`); }, onError: err(message) });
  // 지우기·옮기기는 Gitea 에서 조직 소유자(Owners)만 되므로 포털 관리자 요청은 서비스 계정으로(감사 기록은 남음)
  const remove = useMutation({ mutationFn: () => g.del(base, undefined, { admin: true }), onSuccess: () => { message.success('Repository deleted'); nav('/repos'); }, onError: err(message) });
  const row = (title: string, desc: string, action: React.ReactNode) => (
    <div style={{ display: 'flex', alignItems: 'center', gap: 16, padding: '12px 0', borderBottom: `1px solid ${gh.border}` }}>
      <div style={{ flex: 1 }}><b>{title}</b><div style={{ color: gh.muted }}>{desc}</div></div>{action}
    </div>
  );
  return (
    <Box title="Danger zone" danger style={{ maxWidth: 960 }}>
      {row(archived ? 'Unarchive this repository' : 'Archive this repository', 'Mark this repository as archived and read-only (no pushes, pull requests or issues).',
        <Popconfirm title={archived ? 'Unarchive this repository?' : 'Archive this repository?'} onConfirm={() => archive.mutate()}><Button danger>{archived ? 'Unarchive this repository' : 'Archive this repository'}</Button></Popconfirm>)}
      {isPortalAdmin && row('Transfer ownership', 'Transfer this repository to another organization. The repository URL will change. Portal admins only.',
        <Space><Input placeholder="New owner" value={newOwner} onChange={(e) => setNewOwner(e.target.value)} style={{ width: 160 }} /><Popconfirm title={`Transfer to ${newOwner}?`} onConfirm={() => transfer.mutate()} disabled={!newOwner}><Button danger disabled={!newOwner}>Transfer</Button></Popconfirm></Space>)}
      {isPortalAdmin && row('Delete this repository', 'Once you delete a repository, there is no going back. Its wiki, issues and releases are deleted too. Portal admins only.',
        <Space><Input placeholder={`Type ${owner}/${repo} to confirm`} value={confirm} onChange={(e) => setConfirm(e.target.value)} style={{ width: 200 }} /><Button danger type="primary" disabled={confirm !== `${owner}/${repo}`} loading={remove.isPending} onClick={() => remove.mutate()}>Delete this repository</Button></Space>)}
    </Box>
  );
}
