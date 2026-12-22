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

const PERM_LABEL: Record<string, string> = { none: '없음', read: '읽기', write: '쓰기', admin: '관리자', owner: '소유자' };
const UNITS: [string, string][] = [['repo.code', '코드'], ['repo.issues', '이슈'], ['repo.pulls', 'PR'], ['repo.releases', '릴리스'], ['repo.wiki', '위키'], ['repo.projects', '프로젝트'], ['repo.packages', '패키지'], ['repo.actions', 'Actions'], ['repo.ext_issues', '외부 이슈'], ['repo.ext_wiki', '외부 위키']];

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
          <Typography.Title level={3} style={{ margin: 0 }}>{o.data?.full_name || org} <Tag>{o.data?.visibility === 'private' ? '비공개' : o.data?.visibility === 'limited' ? '사내' : '공개'}</Tag></Typography.Title>
          <Typography.Text type="secondary">{o.data?.description} {o.data?.email && `· ${o.data.email}`}</Typography.Text>
        </div>
      </Space>
      <Tabs activeKey={tab} onChange={(k) => { const n = new URLSearchParams(); n.set('tab', k); setSp(n); }}
        items={[
          { key: 'repos', label: '저장소', children: <OrgRepos org={org} /> },
          { key: 'members', label: '구성원', children: <Members org={org} canAdmin={canAdmin} admin={admin} /> },
          { key: 'teams', label: '팀', children: <Teams org={org} canAdmin={canAdmin} admin={admin} /> },
          { key: 'projects', label: '프로젝트', children: <ProjectsTab base={`/orgs/${enc(org)}`} canWrite={canAdmin} /> },
          { key: 'packages', label: '패키지', children: <Packages owner={org} canAdmin={canAdmin} /> },
          { key: 'activity', label: '활동', children: <ActivityTab path={`/orgs/${enc(org)}`} /> },
          ...(canAdmin ? [{ key: 'settings', label: '설정', children: <OrgSettings org={org} data={o.data} admin={admin} /> }] : []),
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
        { title: '저장소', render: (_, r) => <><b>{r.name}</b> {r.private && <Tag>비공개</Tag>} {r.archived && <Tag color="orange">보관</Tag>}<div style={{ color: gh.muted }}>{r.description}</div></> },
        { title: '이슈', dataIndex: 'open_issues_count', width: 70 },
        { title: '★', dataIndex: 'stars_count', width: 60 },
        { title: '바뀜', width: 120, render: (_, r) => ago(r.updated_at) },
      ]} />
  );
}

function Members({ org, canAdmin, admin }: { org: string; canAdmin: boolean; admin: boolean }) {
  const members = useG<GUser[]>(`/orgs/${enc(org)}/members?limit=100`, { admin });
  const qc = useQueryClient();
  const { message } = App.useApp();
  const remove = useMutation({ mutationFn: (u: string) => g.del(`/orgs/${enc(org)}/members/${enc(u)}`, undefined, { admin }), onSuccess: () => qc.invalidateQueries(), onError: (e: Error) => message.error(e.message) });
  return (
    <Box title={`구성원 ${members.data?.length ?? ''}`}>
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>구성원은 팀에 넣으면 생깁니다(팀 탭 → 사람 추가). 여기서 빼면 그 조직의 모든 팀에서 빠집니다.</Typography.Paragraph>
      <Table<GUser> rowKey="id" size="small" loading={members.isLoading} dataSource={members.data} pagination={false}
        columns={[
          { title: '사람', render: (_, u) => <Space><Avatar size="small" src={u.avatar_url}>{u.login[0]}</Avatar>{u.login}<span style={{ color: gh.muted }}>{u.full_name}</span></Space> },
          { title: '이메일', dataIndex: 'email' },
          ...(canAdmin ? [{ title: '', width: 100, render: (_: unknown, u: GUser) => <Popconfirm title={`${u.login} 을(를) 조직에서 뺄까요?`} onConfirm={() => remove.mutate(u.login)}><Button size="small" danger>빼기</Button></Popconfirm> }] : []),
        ]} />
    </Box>
  );
}

function Teams({ org, canAdmin, admin }: { org: string; canAdmin: boolean; admin: boolean }) {
  const [sp, setSp] = useSearchParams();
  const teams = useG<GTeam[]>(`/orgs/${enc(org)}/teams?limit=100`, { admin });
  const sel = teams.data?.find((t) => String(t.id) === sp.get('team'));
  const [edit, setEdit] = useState<Partial<GTeam> | null>(null);
  const pick = (id?: number) => { const n = new URLSearchParams(sp); if (id) n.set('team', String(id)); else n.delete('team'); setSp(n); };
  return (
    <div style={{ display: 'flex', gap: 24, alignItems: 'flex-start' }}>
      <div style={{ width: 240, flex: 'none' }}>
        {canAdmin && <GreenButton block onClick={() => setEdit({})} style={{ marginBottom: 8 }}>새 팀</GreenButton>}
        <Menu mode="inline" selectedKeys={sel ? [String(sel.id)] : []} onClick={(e) => pick(Number(e.key))} style={{ borderInlineEnd: 'none' }}
          items={(teams.data ?? []).map((t) => ({ key: String(t.id), label: <span>{t.name} <Tag style={{ marginLeft: 4 }}>{PERM_LABEL[t.permission] ?? t.permission}</Tag></span> }))} />
      </div>
      <div style={{ flex: 1, minWidth: 0 }}>
        {sel ? <TeamDetail org={org} team={sel} canAdmin={canAdmin} admin={admin} onEdit={() => setEdit(sel)} onDeleted={() => pick()} />
          : <Typography.Text type="secondary">왼쪽에서 팀을 고르세요. 팀 = 사람 묶음 + 저장소 묶음 + 권한(읽기·쓰기·관리자, 기능별).</Typography.Text>}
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
      const body = { ...v, units_map, units: Object.keys(units_map).filter((k) => units_map[k] !== 'none') };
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
    <Modal width={720} open title={team.id ? `팀 고치기: ${team.name}` : '새 팀'} onCancel={onClose} onOk={() => form.submit()} confirmLoading={save.isPending}>
      <Form form={form} layout="vertical" initialValues={init} onFinish={(v) => save.mutate({ ...v, permission: v.permission === 'admin' ? 'admin' : 'write' })}>
        <Form.Item name="name" label="팀 이름" rules={[{ required: true, pattern: /^[A-Za-z0-9._-]+$/, message: '영문·숫자·. _ -' }]}><Input disabled={isOwners} /></Form.Item>
        <Form.Item name="description" label="설명"><Input /></Form.Item>
        {!isOwners && (
          <>
            <Form.Item name="permission" label="권한">
              <Radio.Group options={[{ value: 'unit', label: '기능별로 정하기' }, { value: 'admin', label: '관리자(팀 저장소 전부 관리)' }]} />
            </Form.Item>
            <Form.Item noStyle shouldUpdate={(a, b) => a.permission !== b.permission}>
              {({ getFieldValue }) => getFieldValue('permission') === 'unit' && (
                <Table size="small" pagination={false} rowKey={(r) => r[0]} dataSource={UNITS}
                  columns={[
                    { title: '기능', render: (_, r) => r[1] },
                    { title: '권한', width: 260, render: (_: unknown, r: [string, string]) => (
                      <Form.Item name={['units_map', r[0]]} noStyle>
                        <Radio.Group optionType="button" size="small" options={['none', 'read', 'write'].map((p) => ({ value: p, label: PERM_LABEL[p] }))} />
                      </Form.Item>) },
                  ]} />
              )}
            </Form.Item>
            <Space direction="vertical" style={{ marginTop: 12 }}>
              <Form.Item name="includes_all_repositories" valuePropName="checked" noStyle><Checkbox>조직의 모든 저장소(새로 만드는 것 포함)</Checkbox></Form.Item>
              <Form.Item name="can_create_org_repo" valuePropName="checked" noStyle><Checkbox>이 팀이 조직 저장소를 만들 수 있음</Checkbox></Form.Item>
            </Space>
          </>
        )}
      </Form>
    </Modal>
  );
}

function TeamDetail({ org, team, canAdmin, admin, onEdit, onDeleted }: { org: string; team: GTeam; canAdmin: boolean; admin: boolean; onEdit: () => void; onDeleted: () => void }) {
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
      <Box title={<>{team.name} <Tag>{PERM_LABEL[team.permission] ?? team.permission}</Tag></>}
        extra={canAdmin && <Space><Button size="small" onClick={onEdit}>고치기</Button>{team.name !== 'Owners' && <Popconfirm title="팀을 지울까요?" onConfirm={() => remove.mutate()}><Button size="small" danger>지우기</Button></Popconfirm>}</Space>}>
        <div style={{ color: gh.muted }}>{team.description}</div>
        <Space wrap style={{ marginTop: 8 }}>
          {UNITS.filter(([k]) => units[k] && units[k] !== 'none').map(([k, l]) => <Tag key={k}>{l}: {PERM_LABEL[units[k]] ?? units[k]}</Tag>)}
          {team.includes_all_repositories && <Tag color="blue">모든 저장소</Tag>}
          {team.can_create_org_repo && <Tag color="blue">저장소 만들기</Tag>}
        </Space>
      </Box>
      <Box title={`사람 ${members.data?.length ?? ''}`} extra={canAdmin && <UserPicker onPick={(u) => addMember.mutate(u)} placeholder="사람 추가" />}>
        <Table<GUser> rowKey="id" size="small" dataSource={members.data} pagination={false} loading={members.isLoading}
          columns={[
            { title: '사람', render: (_, u) => <>{u.login} <span style={{ color: gh.muted }}>{u.full_name}</span></> },
            { title: '이메일', dataIndex: 'email' },
            ...(canAdmin ? [{ title: '', width: 80, render: (_: unknown, u: GUser) => <Popconfirm title="팀에서 뺄까요?" onConfirm={() => delMember.mutate(u.login)}><Button size="small" danger>빼기</Button></Popconfirm> }] : []),
          ]} />
      </Box>
      {!team.includes_all_repositories && (
        <Box title={`저장소 ${repos.data?.length ?? ''}`} extra={canAdmin && (
          <Select size="small" style={{ width: 240 }} placeholder="저장소 추가" value={null} showSearch onChange={(r) => r && addRepo.mutate(r)}
            options={(orgRepos.data?.items ?? []).filter((r) => !(repos.data ?? []).some((x) => x.id === r.id)).map((r) => ({ value: r.name, label: r.name }))} />)}>
          <Table<Repo> rowKey="id" size="small" dataSource={repos.data} pagination={false}
            columns={[
              { title: '저장소', dataIndex: 'full_name' },
              ...(canAdmin ? [{ title: '', width: 80, render: (_: unknown, r: Repo) => <Popconfirm title="팀에서 뺄까요?" onConfirm={() => delRepo.mutate(r.name)}><Button size="small" danger>빼기</Button></Popconfirm> }] : []),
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
        <Select allowClear placeholder="종류" style={{ width: 160 }} value={type} onChange={(v) => { setType(v); setPage(1); }}
          options={['maven', 'npm', 'container', 'generic', 'nuget', 'pypi', 'helm', 'debian', 'rpm', 'composer', 'go'].map((t) => ({ value: t, label: t }))} />
        <Input.Search placeholder="이름" allowClear onSearch={(v) => { setQ(v); setPage(1); }} style={{ width: 240 }} />
      </Space>
      {pkgs.isError && <Alert type="error" message={(pkgs.error as Error).message} />}
      <Table<Pkg> rowKey="id" size="small" loading={pkgs.isLoading} dataSource={pkgs.data?.items} locale={{ emptyText: '패키지가 없습니다' }}
        pagination={{ current: page, pageSize: 30, total: pkgs.data?.total, onChange: setPage }}
        columns={[
          { title: '이름', render: (_, k) => <a onClick={() => setFiles(k)}>{k.name}</a> },
          { title: '종류', dataIndex: 'type', width: 100, render: (v) => <Tag>{v}</Tag> },
          { title: '버전', dataIndex: 'version', width: 140 },
          { title: '저장소', width: 200, render: (_, k) => k.repository?.full_name },
          { title: '올린 사람', width: 120, render: (_, k) => k.creator.login },
          { title: '올린 날', width: 160, render: (_, k) => fmtTime(k.created_at) },
          ...(canAdmin ? [{ title: '', width: 80, render: (_: unknown, k: Pkg) => <Popconfirm title={`${k.name} ${k.version} 을 지울까요?`} onConfirm={() => remove.mutate(k)}><Button size="small" danger>지우기</Button></Popconfirm> }] : []),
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
        columns={[{ title: '파일', dataIndex: 'name' }, { title: '크기', width: 100, render: (_, f) => fmtBytes(f.Size) }, { title: 'sha256', render: (_, f) => <Typography.Text code style={{ fontSize: 11 }}>{f.sha256.slice(0, 16)}…</Typography.Text> }]} />
    </Modal>
  );
}

function OrgSettings({ org, data, admin }: { org: string; data?: Org; admin: boolean }) {
  const [sec, setSec] = useState('general');
  const qc = useQueryClient();
  const { message } = App.useApp();
  const save = useMutation({ mutationFn: (v: Partial<Org>) => g.patch(`/orgs/${enc(org)}`, v, { admin }), onSuccess: () => { qc.invalidateQueries(); message.success('저장했습니다'); }, onError: (e: Error) => message.error(e.message) });
  return (
    <div style={{ display: 'flex', gap: 24, alignItems: 'flex-start' }}>
      <Menu mode="inline" selectedKeys={[sec]} onClick={(e) => setSec(e.key)} style={{ width: 200, flex: 'none', borderInlineEnd: 'none' }}
        items={[{ key: 'general', label: '조직 정보' }, { key: 'labels', label: '공통 라벨' }, { key: 'hooks', label: '웹훅' }, { key: 'actions', label: 'Actions 비밀값·변수' }]} />
      <div style={{ flex: 1, minWidth: 0 }}>
        {sec === 'general' && data && (
          <Form layout="vertical" initialValues={data} onFinish={save.mutate} style={{ maxWidth: 640 }}>
            <Box title="조직 정보">
              <Form.Item name="full_name" label="표시 이름"><Input /></Form.Item>
              <Form.Item name="email" label="대표 이메일(조직 연락처)"><Input type="email" /></Form.Item>
              <Form.Item name="description" label="설명"><Input.TextArea rows={2} /></Form.Item>
              <Form.Item name="website" label="웹사이트"><Input /></Form.Item>
              <Form.Item name="location" label="위치"><Input /></Form.Item>
              <Form.Item name="visibility" label="공개 범위"><Radio.Group options={[{ value: 'private', label: '비공개(구성원만)' }, { value: 'limited', label: '사내(로그인한 사람)' }, { value: 'public', label: '공개' }]} /></Form.Item>
              <Form.Item name="repo_admin_change_team_access" valuePropName="checked"><Checkbox>저장소 관리자가 팀 접근을 바꿀 수 있음</Checkbox></Form.Item>
              <GreenButton htmlType="submit" loading={save.isPending}>저장</GreenButton>
            </Box>
          </Form>
        )}
        {sec === 'labels' && <Box title="조직 공통 라벨(모든 저장소의 이슈·PR 에서 씀)"><Labels base={`/orgs/${enc(org)}/labels`} canWrite /></Box>}
        {sec === 'hooks' && <Webhooks base={`/orgs/${enc(org)}`} title="조직 웹훅(모든 저장소)" />}
        {sec === 'actions' && <ActionsSecrets base={`/orgs/${enc(org)}`} />}
      </div>
    </div>
  );
}
