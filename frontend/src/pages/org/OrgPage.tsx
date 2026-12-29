import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Avatar, Button, Checkbox, Form, Input, Menu, Modal, Popconfirm, Radio, Select, Space, Table, Tabs, Tag, Typography } from 'antd';
import { useState } from 'react';
import { useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { GTeam, GUser, enc, g, useG, useGList } from '../../api/gitea';
import { isPortalAdmin, useSession } from '../../store/session';
import { Box, GreenButton, gh } from '../../theme';
import { ago, fmtBytes, fmtTime } from '../../util/format';
import ActivityTab from '../repo/ActivityTab';
import { Labels } from '../repo/IssuesTab';
import ProjectsTab from '../repo/ProjectsTab';
import { ActionsSecrets, UserPicker, Webhooks } from '../repo/RepoSettings';

interface Org { id: number; username: string; full_name: string; description: string; website: string; location: string; email?: string; visibility: string; repo_admin_change_team_access: boolean; avatar_url?: string }
interface Repo { id: number; name: string; full_name: string; description: string; private: boolean; archived: boolean; updated_at: string; stars_count: number; open_issues_count: number }
interface Perm { is_owner: boolean; is_admin: boolean; can_write: boolean; can_read: boolean; can_create_repository: boolean }

const PERM_LABEL: Record<string, string> = { none: 'None', read: 'Read', write: 'Write', admin: 'Admin', owner: 'Owner' };
/** 팀 권한 표시: owner·admin 은 그대로, 기능별(units_map) 팀은 Gitea 가 permission=none 을 주므로 기능 중 가장 높은 권한. */
const RANK = ['none', 'read', 'write', 'admin', 'owner'];
function teamPerm(t: Pick<GTeam, 'permission' | 'units_map'>): string {
  if (t.permission === 'owner' || t.permission === 'admin') return t.permission;
  const top = Object.values(t.units_map ?? {}).reduce((a, b) => (RANK.indexOf(b) > RANK.indexOf(a) ? b : a), t.permission ?? 'none');
  return top;
}
const UNITS: [string, string][] = [['repo.code', 'Code'], ['repo.issues', 'Issues'], ['repo.pulls', 'Pull requests'], ['repo.releases', 'Releases'], ['repo.wiki', 'Wiki'], ['repo.projects', 'Projects'], ['repo.packages', 'Packages'], ['repo.actions', 'Actions'], ['repo.ext_issues', 'External issues'], ['repo.ext_wiki', 'External wiki']];

/** 조직(GitHub Organization): 저장소·구성원·팀·프로젝트·패키지·활동·설정. */
export default function OrgPage() {
  const { org = '' } = useParams();
  const [sp, setSp] = useSearchParams();
  const tab = sp.get('tab') ?? 'repos';
  const o = useG<Org>(`/orgs/${enc(org)}`);
  const user = useSession((s) => s.user);
  const perm = useG<Perm>(user ? `/users/${enc(user.giteaUsername)}/orgs/${enc(org)}/permissions` : null);
  const canAdmin = !!perm.data?.is_owner || !!perm.data?.is_admin || isPortalAdmin(user);
  const admin = isPortalAdmin(user) && !perm.data?.is_owner; // 조직 소유자가 아닌 포털 관리자는 서비스 계정으로
  if (o.isError) return <Alert type="error" message={(o.error as Error).message} />;
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Space align="center">
        <Avatar shape="square" size={48} src={o.data?.avatar_url}>{org[0]}</Avatar>
        <div>
          <Typography.Title level={3} style={{ margin: 0 }}>{o.data?.full_name || org} <Tag>{o.data?.visibility === 'private' ? 'Private' : o.data?.visibility === 'limited' ? 'Internal' : 'Public'}</Tag></Typography.Title>
          <Typography.Text type="secondary">{o.data?.description} {o.data?.email && `· ${o.data.email}`}</Typography.Text>
        </div>
      </Space>
      <Tabs activeKey={tab} onChange={(k) => { const n = new URLSearchParams(); n.set('tab', k); setSp(n); }}
        items={[
          { key: 'repos', label: 'Repositories', children: <OrgRepos org={org} /> },
          { key: 'members', label: 'People', children: <Members org={org} canAdmin={canAdmin} admin={admin} /> },
          { key: 'teams', label: 'Teams', children: <Teams org={org} canAdmin={canAdmin} admin={admin} /> },
          { key: 'projects', label: 'Projects', children: <ProjectsTab base={`/orgs/${enc(org)}`} canWrite={canAdmin} /> },
          { key: 'packages', label: 'Packages', children: <Packages owner={org} canAdmin={canAdmin} /> },
          { key: 'activity', label: 'Activity', children: <ActivityTab path={`/orgs/${enc(org)}`} /> },
          ...(canAdmin ? [{ key: 'settings', label: 'Settings', children: <OrgSettings org={org} data={o.data} admin={admin} /> }] : []),
        ]} />
    </Space>
  );
}

function OrgRepos({ org }: { org: string }) {
  const [page, setPage] = useState(1);
  const repos = useGList<Repo>(`/orgs/${enc(org)}/repos?page=${page}&limit=20`);
  const nav = useNavigate();
  return (
    <Table<Repo> rowKey="id" size="small" loading={repos.isLoading} dataSource={repos.data?.items}
      pagination={{ current: page, pageSize: 20, total: repos.data?.total, onChange: setPage }}
      onRow={(r) => ({ onClick: () => nav(`/repos/${r.full_name}`), style: { cursor: 'pointer' } })}
      columns={[
        { title: 'Repository', render: (_, r) => <><b>{r.name}</b> {r.private && <Tag>Private</Tag>} {r.archived && <Tag color="orange">Archived</Tag>}<div style={{ color: gh.muted }}>{r.description}</div></> },
        { title: 'Issues', dataIndex: 'open_issues_count', width: 70 },
        { title: '★', dataIndex: 'stars_count', width: 60 },
        { title: 'Updated', width: 120, render: (_, r) => ago(r.updated_at) },
      ]} />
  );
}

function Members({ org, canAdmin, admin }: { org: string; canAdmin: boolean; admin: boolean }) {
  const members = useG<GUser[]>(`/orgs/${enc(org)}/members?limit=100`, { admin });
  const qc = useQueryClient();
  const { message } = App.useApp();
  const remove = useMutation({ mutationFn: (u: string) => g.del(`/orgs/${enc(org)}/members/${enc(u)}`, undefined, { admin }), onSuccess: () => qc.invalidateQueries(), onError: (e: Error) => message.error(e.message) });
  return (
    <Box title={`Members ${members.data?.length ?? ''}`}>
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>People become members when added to a team (Teams tab → Add person). Removing someone here removes them from every team in this organization.</Typography.Paragraph>
      <Table<GUser> rowKey="id" size="small" loading={members.isLoading} dataSource={members.data} pagination={false}
        columns={[
          { title: 'Person', render: (_, u) => <Space><Avatar size="small" src={u.avatar_url}>{u.login[0]}</Avatar>{u.login}<span style={{ color: gh.muted }}>{u.full_name}</span></Space> },
          { title: 'Email', dataIndex: 'email' },
          ...(canAdmin ? [{ title: '', width: 100, render: (_: unknown, u: GUser) => <Popconfirm title={`Remove ${u.login} from this organization?`} onConfirm={() => remove.mutate(u.login)}><Button size="small" danger>Remove</Button></Popconfirm> }] : []),
        ]} />
    </Box>
  );
}

function Teams({ org, canAdmin, admin }: { org: string; canAdmin: boolean; admin: boolean }) {
  const [sp, setSp] = useSearchParams();
  const teams = useG<GTeam[]>(`/orgs/${enc(org)}/teams?limit=100`, { admin });
  // Settings 탭처럼 처음엔 첫 팀을 보여 준다
  const sel = teams.data?.find((t) => String(t.id) === sp.get('team')) ?? teams.data?.[0];
  const [edit, setEdit] = useState<Partial<GTeam> | null>(null);
  const pick = (id?: number) => { const n = new URLSearchParams(sp); if (id) n.set('team', String(id)); else n.delete('team'); setSp(n); };
  return (
    // Settings 탭과 같은 배치: 왼쪽 메뉴(팀) · 오른쪽 상자(선택한 팀)
    <div style={{ display: 'flex', gap: 24, alignItems: 'flex-start' }}>
      <Menu mode="inline" selectedKeys={sel ? [String(sel.id)] : []} onClick={(e) => pick(Number(e.key))} style={{ width: 200, flex: 'none', borderInlineEnd: 'none' }}
        items={(teams.data ?? []).map((t) => ({ key: String(t.id), label: t.name }))} />
      <div style={{ flex: 1, minWidth: 0 }}>
        {sel ? <TeamDetail org={org} team={sel} canAdmin={canAdmin} admin={admin} onNew={() => setEdit({})} onEdit={() => setEdit(sel)} onDeleted={() => pick()} />
          : <Typography.Text type="secondary">A team = a set of people + a set of repositories + permissions (read, write, admin; per feature).</Typography.Text>}
      </div>
      {edit && <TeamModal org={org} team={edit} admin={admin} onClose={() => setEdit(null)} />}
    </div>
  );
}

function TeamModal({ org, team, admin, onClose }: { org: string; team: Partial<GTeam>; admin: boolean; onClose: () => void }) {
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [form] = Form.useForm();
  const isOwners = team.name === 'Owners';
  const save = useMutation({
    mutationFn: (v: { name: string; description: string; permission: string; units_map: Record<string, string>; includes_all_repositories: boolean; can_create_org_repo: boolean }) => {
      const units_map = v.permission === 'admin' ? Object.fromEntries(UNITS.map(([k]) => [k, 'admin'])) : v.units_map;
      // Gitea 는 units 와 units_map 을 함께 받지 않는다 → units_map 만
      const body = { ...v, units_map };
      return team.id ? g.patch(`/teams/${team.id}`, body, { admin }) : g.post(`/orgs/${enc(org)}/teams`, body, { admin });
    },
    onSuccess: () => { qc.invalidateQueries(); onClose(); },
    onError: (e: Error) => message.error(e.message),
  });
  const init = {
    name: team.name, description: team.description, permission: team.permission === 'admin' ? 'admin' : 'unit',
    includes_all_repositories: team.includes_all_repositories ?? false, can_create_org_repo: team.can_create_org_repo ?? false,
    units_map: Object.fromEntries(UNITS.map(([k]) => [k, team.units_map?.[k] ?? (team.id ? 'none' : k === 'repo.code' || k === 'repo.issues' || k === 'repo.pulls' ? 'write' : 'read')])),
  };
  return (
    <Modal width={720} open title={team.id ? `Edit team: ${team.name}` : 'New team'} onCancel={onClose} onOk={() => form.submit()} confirmLoading={save.isPending}>
      <Form form={form} layout="vertical" initialValues={init} onFinish={(v) => save.mutate({ ...v, permission: v.permission === 'admin' ? 'admin' : 'write' })}>
        <Form.Item name="name" label="Team name" rules={[{ required: true, pattern: /^[A-Za-z0-9._-]+$/, message: 'Letters, digits, . _ - only' }]}><Input disabled={isOwners} /></Form.Item>
        <Form.Item name="description" label="Description"><Input /></Form.Item>
        {!isOwners && (
          <>
            <Form.Item name="permission" label="Permission">
              <Radio.Group options={[{ value: 'unit', label: 'Per feature' }, { value: 'admin', label: 'Admin (manage all team repositories)' }]} />
            </Form.Item>
            <Form.Item noStyle shouldUpdate={(a, b) => a.permission !== b.permission}>
              {({ getFieldValue }) => getFieldValue('permission') === 'unit' && (
                <Table size="small" pagination={false} rowKey={(r) => r[0]} dataSource={UNITS}
                  columns={[
                    { title: 'Feature', render: (_, r) => r[1] },
                    { title: 'Permission', width: 260, render: (_: unknown, r: [string, string]) => (
                      <Form.Item name={['units_map', r[0]]} noStyle>
                        <Radio.Group optionType="button" size="small" options={['none', 'read', 'write'].map((p) => ({ value: p, label: PERM_LABEL[p] }))} />
                      </Form.Item>) },
                  ]} />
              )}
            </Form.Item>
            <Space direction="vertical" style={{ marginTop: 12 }}>
              <Form.Item name="includes_all_repositories" valuePropName="checked" noStyle><Checkbox>All repositories in the organization (including new ones)</Checkbox></Form.Item>
              <Form.Item name="can_create_org_repo" valuePropName="checked" noStyle><Checkbox>Members of this team can create organization repositories</Checkbox></Form.Item>
            </Space>
          </>
        )}
      </Form>
    </Modal>
  );
}

function TeamDetail({ org, team, canAdmin, admin, onNew, onEdit, onDeleted }: { org: string; team: GTeam; canAdmin: boolean; admin: boolean; onNew: () => void; onEdit: () => void; onDeleted: () => void }) {
  const members = useG<GUser[]>(`/teams/${team.id}/members?limit=100`, { admin });
  const repos = useG<Repo[]>(`/teams/${team.id}/repos?limit=100`, { admin });
  const orgRepos = useGList<Repo>(canAdmin ? `/orgs/${enc(org)}/repos?limit=100` : null);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const refresh = () => qc.invalidateQueries();
  const errf = (e: Error) => message.error(e.message);
  const addMember = useMutation({ mutationFn: (u: string) => g.put(`/teams/${team.id}/members/${enc(u)}`, undefined, { admin }), onSuccess: refresh, onError: errf });
  const delMember = useMutation({ mutationFn: (u: string) => g.del(`/teams/${team.id}/members/${enc(u)}`, undefined, { admin }), onSuccess: refresh, onError: errf });
  const addRepo = useMutation({ mutationFn: (r: string) => g.put(`/teams/${team.id}/repos/${enc(org)}/${enc(r)}`, undefined, { admin }), onSuccess: refresh, onError: errf });
  const delRepo = useMutation({ mutationFn: (r: string) => g.del(`/teams/${team.id}/repos/${enc(org)}/${enc(r)}`, undefined, { admin }), onSuccess: refresh, onError: errf });
  const remove = useMutation({ mutationFn: () => g.del(`/teams/${team.id}`, undefined, { admin }), onSuccess: () => { refresh(); onDeleted(); }, onError: errf });
  const units = team.units_map ?? {};
  return (
    <Space direction="vertical" size="large" style={{ width: '100%' }}>
      <Box title={<>{team.name} <Tag>{PERM_LABEL[teamPerm(team)] ?? teamPerm(team)}</Tag></>}
        extra={canAdmin && <Space><GreenButton size="small" onClick={onNew}>New team</GreenButton><Button size="small" onClick={onEdit}>Edit</Button>{team.name !== 'Owners' && <Popconfirm title="Delete this team?" onConfirm={() => remove.mutate()}><Button size="small" danger>Delete</Button></Popconfirm>}</Space>}>
        <div style={{ color: gh.muted }}>{team.description}</div>
        <Space wrap style={{ marginTop: 8 }}>
          {UNITS.filter(([k]) => units[k] && units[k] !== 'none').map(([k, l]) => <Tag key={k}>{l}: {PERM_LABEL[units[k]] ?? units[k]}</Tag>)}
          {team.includes_all_repositories && <Tag color="blue">All repositories</Tag>}
          {team.can_create_org_repo && <Tag color="blue">Can create repositories</Tag>}
        </Space>
      </Box>
      <Box title={`Members ${members.data?.length ?? ''}`} extra={canAdmin && <UserPicker onPick={(u) => addMember.mutate(u)} placeholder="Add a member" />}>
        <Table<GUser> rowKey="id" size="small" dataSource={members.data} pagination={false} loading={members.isLoading}
          columns={[
            { title: 'Person', render: (_, u) => <>{u.login} <span style={{ color: gh.muted }}>{u.full_name}</span></> },
            { title: 'Email', dataIndex: 'email' },
            ...(canAdmin ? [{ title: '', width: 80, render: (_: unknown, u: GUser) => <Popconfirm title="Remove from this team?" onConfirm={() => delMember.mutate(u.login)}><Button size="small" danger>Remove</Button></Popconfirm> }] : []),
          ]} />
      </Box>
      {!team.includes_all_repositories && (
        <Box title={`Repositories ${repos.data?.length ?? ''}`} extra={canAdmin && (
          <Select size="small" style={{ width: 240 }} placeholder="Add a repository" value={null} showSearch onChange={(r) => r && addRepo.mutate(r)}
            options={(orgRepos.data?.items ?? []).filter((r) => !(repos.data ?? []).some((x) => x.id === r.id)).map((r) => ({ value: r.name, label: r.name }))} />)}>
          <Table<Repo> rowKey="id" size="small" dataSource={repos.data} pagination={false}
            columns={[
              { title: 'Repository', dataIndex: 'full_name' },
              ...(canAdmin ? [{ title: '', width: 80, render: (_: unknown, r: Repo) => <Popconfirm title="Remove from this team?" onConfirm={() => delRepo.mutate(r.name)}><Button size="small" danger>Remove</Button></Popconfirm> }] : []),
            ]} />
        </Box>
      )}
    </Space>
  );
}

interface Pkg { id: number; type: string; name: string; version: string; created_at: string; creator: { login: string }; repository?: { full_name: string } | null }

export function Packages({ owner, canAdmin }: { owner: string; canAdmin: boolean }) {
  const [type, setType] = useState<string>();
  const [q, setQ] = useState('');
  const [page, setPage] = useState(1);
  const p = new URLSearchParams({ page: String(page), limit: '30' });
  if (type) p.set('type', type);
  if (q) p.set('q', q);
  const pkgs = useGList<Pkg>(`/packages/${enc(owner)}?${p}`);
  const [files, setFiles] = useState<Pkg | null>(null);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const remove = useMutation({ mutationFn: (k: Pkg) => g.del(`/packages/${enc(owner)}/${k.type}/${enc(k.name)}/${enc(k.version)}`), onSuccess: () => qc.invalidateQueries({ queryKey: ['gl'] }), onError: (e: Error) => message.error(e.message) });
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Space>
        <Select allowClear placeholder="Type" style={{ width: 160 }} value={type} onChange={(v) => { setType(v); setPage(1); }}
          options={['maven', 'npm', 'container', 'generic', 'nuget', 'pypi', 'helm', 'debian', 'rpm', 'composer', 'go'].map((t) => ({ value: t, label: t }))} />
        <Input.Search placeholder="Name" allowClear onSearch={(v) => { setQ(v); setPage(1); }} style={{ width: 240 }} />
      </Space>
      {pkgs.isError && <Alert type="error" message={(pkgs.error as Error).message} />}
      <Table<Pkg> rowKey="id" size="small" loading={pkgs.isLoading} dataSource={pkgs.data?.items} locale={{ emptyText: 'No packages' }}
        pagination={{ current: page, pageSize: 30, total: pkgs.data?.total, onChange: setPage }}
        columns={[
          { title: 'Name', render: (_, k) => <a onClick={() => setFiles(k)}>{k.name}</a> },
          { title: 'Type', dataIndex: 'type', width: 100, render: (v) => <Tag>{v}</Tag> },
          { title: 'Version', dataIndex: 'version', width: 140 },
          { title: 'Repository', width: 200, render: (_, k) => k.repository?.full_name },
          { title: 'Published by', width: 120, render: (_, k) => k.creator.login },
          { title: 'Published', width: 160, render: (_, k) => fmtTime(k.created_at) },
          ...(canAdmin ? [{ title: '', width: 80, render: (_: unknown, k: Pkg) => <Popconfirm title={`Delete ${k.name} ${k.version}?`} onConfirm={() => remove.mutate(k)}><Button size="small" danger>Delete</Button></Popconfirm> }] : []),
        ]} />
      {files && <PackageFiles owner={owner} pkg={files} onClose={() => setFiles(null)} />}
    </Space>
  );
}

function PackageFiles({ owner, pkg, onClose }: { owner: string; pkg: Pkg; onClose: () => void }) {
  const files = useG<{ id: number; name: string; Size: number; sha256: string }[]>(`/packages/${enc(owner)}/${pkg.type}/${enc(pkg.name)}/${enc(pkg.version)}/files`);
  return (
    <Modal open width={760} title={`${pkg.name} ${pkg.version}`} onCancel={onClose} footer={null}>
      <Table rowKey="id" size="small" dataSource={files.data} pagination={false}
        columns={[{ title: 'File', dataIndex: 'name' }, { title: 'Size', width: 100, render: (_, f) => fmtBytes(f.Size) }, { title: 'sha256', render: (_, f) => <Typography.Text code style={{ fontSize: 11 }}>{f.sha256.slice(0, 16)}…</Typography.Text> }]} />
    </Modal>
  );
}

function OrgSettings({ org, data, admin }: { org: string; data?: Org; admin: boolean }) {
  const [sec, setSec] = useState('general');
  const qc = useQueryClient();
  const { message } = App.useApp();
  const save = useMutation({ mutationFn: (v: Partial<Org>) => g.patch(`/orgs/${enc(org)}`, v, { admin }), onSuccess: () => { qc.invalidateQueries(); message.success('Saved'); }, onError: (e: Error) => message.error(e.message) });
  return (
    <div style={{ display: 'flex', gap: 24, alignItems: 'flex-start' }}>
      <Menu mode="inline" selectedKeys={[sec]} onClick={(e) => setSec(e.key)} style={{ width: 200, flex: 'none', borderInlineEnd: 'none' }}
        items={[{ key: 'general', label: 'General' }, { key: 'labels', label: 'Labels' }, { key: 'hooks', label: 'Webhooks' }, { key: 'actions', label: 'Actions secrets and variables' }]} />
      <div style={{ flex: 1, minWidth: 0 }}>
        {sec === 'general' && data && (
          <Form layout="vertical" initialValues={data} onFinish={save.mutate} style={{ maxWidth: 640 }}>
            <Box title="General">
              <Form.Item name="full_name" label="Display name"><Input /></Form.Item>
              <Form.Item name="email" label="Email (organization contact)"><Input type="email" /></Form.Item>
              <Form.Item name="description" label="Description"><Input.TextArea rows={2} /></Form.Item>
              <Form.Item name="website" label="Website"><Input /></Form.Item>
              <Form.Item name="location" label="Location"><Input /></Form.Item>
              <Form.Item name="visibility" label="Visibility"><Radio.Group options={[{ value: 'private', label: 'Private (members only)' }, { value: 'limited', label: 'Internal (signed-in users)' }, { value: 'public', label: 'Public' }]} /></Form.Item>
              <Form.Item name="repo_admin_change_team_access" valuePropName="checked"><Checkbox>Repository admins can change team access</Checkbox></Form.Item>
              <GreenButton htmlType="submit" loading={save.isPending}>Save</GreenButton>
            </Box>
          </Form>
        )}
        {sec === 'labels' && <Box title="Organization labels (used in issues and pull requests of every repository)"><Labels base={`/orgs/${enc(org)}/labels`} canWrite /></Box>}
        {sec === 'hooks' && <Webhooks base={`/orgs/${enc(org)}`} title="Organization webhooks (all repositories)" />}
        {sec === 'actions' && <ActionsSecrets base={`/orgs/${enc(org)}`} />}
      </div>
    </div>
  );
}
