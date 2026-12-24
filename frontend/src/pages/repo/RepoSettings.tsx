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
    onSuccess: () => { qc.invalidateQueries(); message.success('저장했습니다'); },
    onError: err(message),
  });
  if (!info.data) return null;
  const units: [keyof RepoFull, string][] = [['has_issues', '이슈'], ['has_pull_requests', 'PR'], ['has_wiki', '위키'], ['has_projects', '프로젝트 보드'], ['has_releases', '릴리스'], ['has_packages', '패키지'], ['has_actions', 'Actions(파이프라인)']];
  const merges: [keyof RepoFull, string][] = [['allow_merge_commits', '병합 커밋'], ['allow_squash_merge', '스쿼시'], ['allow_rebase', '리베이스'], ['allow_rebase_explicit', '리베이스+병합 커밋'], ['allow_fast_forward_only_merge', '빨리 감기만']];
  return (
    <Form form={form} layout="vertical" initialValues={{ ...info.data, topics: topics.data?.topics ?? [] }} key={`${info.dataUpdatedAt}-${topics.dataUpdatedAt}`} onFinish={save.mutate} style={{ maxWidth: 720 }}>
      <Box title="일반">
        <Form.Item name="description" label="설명"><Input /></Form.Item>
        <Form.Item name="website" label="웹사이트"><Input /></Form.Item>
        <Form.Item name="topics" label="토픽(검색용 꼬리표)"><Select mode="tags" tokenSeparators={[',', ' ']} /></Form.Item>
        <Form.Item name="default_branch" label="기본 브랜치"><Select options={branches.map((b) => ({ value: b, label: b }))} /></Form.Item>
        <Form.Item name="private" label="공개 범위" valuePropName="checked"><Switch checkedChildren="비공개(구성원만)" unCheckedChildren="사내 공개(로그인한 사람)" /></Form.Item>
        <Form.Item name="template" valuePropName="checked"><Checkbox>템플릿 저장소(새 저장소의 틀로 씀)</Checkbox></Form.Item>
      </Box>
      <Box title="기능" style={{ marginTop: 16 }}>
        <Space wrap>{units.map(([k, l]) => <Form.Item key={k} name={k} valuePropName="checked" noStyle><Checkbox>{l}</Checkbox></Form.Item>)}</Space>
      </Box>
      <Box title="PR 병합" style={{ marginTop: 16 }}>
        <Space wrap>{merges.map(([k, l]) => <Form.Item key={k} name={k} valuePropName="checked" noStyle><Checkbox>{l}</Checkbox></Form.Item>)}</Space>
        <Form.Item name="default_merge_style" label="기본 병합 방식" style={{ marginTop: 12 }}>
          <Select options={[{ value: 'merge', label: '병합 커밋' }, { value: 'squash', label: '스쿼시' }, { value: 'rebase', label: '리베이스' }, { value: 'rebase-merge', label: '리베이스+병합 커밋' }, { value: 'fast-forward-only', label: '빨리 감기만' }]} />
        </Form.Item>
        <Form.Item name="default_delete_branch_after_merge" valuePropName="checked" noStyle><Checkbox>병합하면 작업 브랜치 지우기(기본값)</Checkbox></Form.Item>
      </Box>
      <GreenButton htmlType="submit" loading={save.isPending} style={{ marginTop: 16 }}>저장</GreenButton>
    </Form>
  );
}

// ------------------------------------------------------------------ 협업자·팀(관리자 지정)

interface Perm { permission: string; role_name?: string }
const PERM_LABEL: Record<string, string> = { read: '읽기', write: '쓰기', admin: '관리자', owner: '소유자', none: '없음' };
const PERM_COLOR: Record<string, string> = { read: 'default', write: 'blue', admin: 'red', owner: 'purple' };

/** 사람 찾기(Gitea 사용자 검색). */
export function UserPicker({ onPick, placeholder = '아이디·이름으로 찾기' }: { onPick: (login: string) => void; placeholder?: string }) {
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
      <Box title="협업자(사람별 권한)" extra={<Space><Select size="small" value={perm} onChange={setPerm} style={{ width: 100 }} options={['read', 'write', 'admin'].map((p) => ({ value: p, label: PERM_LABEL[p] }))} /><UserPicker onPick={(u) => setCollab.mutate({ u, p: perm })} placeholder="사람 추가" /></Space>}>
        <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
          <b>관리자</b>는 이 저장소의 설정·보호 규칙·웹훅·협업자를 바꿀 수 있습니다(프로젝트 관리자). <b>쓰기</b>는 브랜치·PR, <b>읽기</b>는 보기·복제만.
        </Typography.Paragraph>
        <Table<GUser> rowKey="id" size="small" loading={collabs.isLoading} dataSource={collabs.data} pagination={false} locale={{ emptyText: '협업자가 없습니다(팀 권한만 씀)' }}
          columns={[
            { title: '사람', render: (_, u) => <>{u.login} <span style={{ color: gh.muted }}>{u.full_name}</span></> },
            { title: '이메일', dataIndex: 'email' },
            { title: '권한', width: 160, render: (_, u) => (
              <Select size="small" style={{ width: 120 }} value={perms.data?.[u.login]?.permission} onChange={(p) => setCollab.mutate({ u: u.login, p })}
                options={['read', 'write', 'admin'].map((p) => ({ value: p, label: PERM_LABEL[p] }))} />) },
            { title: '', width: 80, render: (_, u) => <Popconfirm title="협업자에서 뺄까요?" onConfirm={() => delCollab.mutate(u.login)}><Button size="small" danger>빼기</Button></Popconfirm> },
          ]} />
      </Box>
      <Box title="팀" extra={<Select size="small" style={{ width: 220 }} placeholder="팀 추가" value={null} onChange={(t) => t && addTeam.mutate(t)}
        options={(orgTeams.data ?? []).filter((t) => !(teams.data ?? []).some((x) => x.id === t.id)).map((t) => ({ value: t.name, label: `${t.name} (${PERM_LABEL[t.permission] ?? t.permission})` }))} />}>
        <Table<GTeam> rowKey="id" size="small" loading={teams.isLoading} dataSource={teams.data} pagination={false} locale={{ emptyText: '팀이 없습니다' }}
          columns={[
            { title: '팀', render: (_, t) => <a onClick={() => nav(`/orgs/${owner}?tab=teams&team=${t.id}`)}>{t.name}</a> },
            { title: '권한', width: 120, render: (_, t) => <Tag color={PERM_COLOR[t.permission]}>{PERM_LABEL[t.permission] ?? t.permission}</Tag> },
            { title: '설명', dataIndex: 'description' },
            { title: '', width: 80, render: (_, t) => t.name !== 'Owners' && <Popconfirm title="이 저장소에서 팀을 뺄까요?" onConfirm={() => delTeam.mutate(t.name)}><Button size="small" danger>빼기</Button></Popconfirm> },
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
    <Box title="태그 보호" extra={<Button size="small" onClick={() => { form.resetFields(); setEdit({}); }}>규칙 추가</Button>} style={{ maxWidth: 960 }}>
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>정한 사람·팀만 이 패턴의 태그(예: v*)를 만들고 지울 수 있습니다. 릴리스 태그를 아무나 못 바꾸게 합니다.</Typography.Paragraph>
      <Table<TagProt> rowKey="id" size="small" dataSource={list.data} pagination={false} locale={{ emptyText: '규칙 없음' }}
        columns={[
          { title: '패턴', dataIndex: 'name_pattern', render: (v) => <Typography.Text code>{v}</Typography.Text> },
          { title: '허용 사람', render: (_, t) => (t.whitelist_usernames ?? []).join(', ') },
          { title: '허용 팀', render: (_, t) => (t.whitelist_teams ?? []).join(', ') },
          { title: '', width: 140, render: (_, t) => <Space><Button size="small" onClick={() => { form.setFieldsValue(t); setEdit(t); }}>고치기</Button><Popconfirm title="지울까요?" onConfirm={() => remove.mutate(t.id)}><Button size="small" danger>지우기</Button></Popconfirm></Space> },
        ]} />
      <Modal open={!!edit} title="태그 보호 규칙" onCancel={() => setEdit(null)} onOk={() => form.submit()} confirmLoading={save.isPending}>
        <Form form={form} layout="vertical" onFinish={save.mutate}>
          <Form.Item name="name_pattern" label="태그 패턴" rules={[{ required: true }]}><Input placeholder="v*" /></Form.Item>
          <Form.Item name="whitelist_usernames" label="허용 사람"><Select mode="tags" /></Form.Item>
          <Form.Item name="whitelist_teams" label="허용 팀"><Select mode="multiple" options={(orgTeams.data ?? []).map((t) => ({ value: t.name, label: t.name }))} /></Form.Item>
        </Form>
      </Modal>
    </Box>
  );
}

// ------------------------------------------------------------------ 웹훅(저장소·조직 공용)

interface Hook { id: number; type: string; active: boolean; events: string[]; branch_filter?: string; config: { url: string; content_type?: string }; updated_at: string }
const HOOK_EVENTS = ['push', 'create', 'delete', 'fork', 'issues', 'issue_comment', 'issue_label', 'issue_assign', 'issue_milestone', 'pull_request', 'pull_request_review_approved', 'pull_request_review_rejected', 'pull_request_review_comment', 'pull_request_sync', 'pull_request_label', 'pull_request_assign', 'pull_request_milestone', 'pull_request_comment', 'release', 'wiki', 'repository', 'package', 'status', 'workflow_run', 'workflow_job'];

export function Webhooks({ base, title = '웹훅' }: { base: string; title?: string }) {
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
    onSuccess: () => { setEdit(null); refresh(); message.success('저장했습니다'); },
    onError: err(message),
  });
  const remove = useMutation({ mutationFn: (id: number) => g.del(`${base}/hooks/${id}`), onSuccess: refresh, onError: err(message) });
  const test = useMutation({ mutationFn: (id: number) => g.post(`${base}/hooks/${id}/tests`), onSuccess: () => message.success('시험 전달을 보냈습니다'), onError: err(message) });
  const isRepo = base.startsWith('/repos/');
  return (
    <Box title={title} extra={<Button size="small" onClick={() => { form.resetFields(); form.setFieldsValue({ type: 'gitea', content_type: 'json', active: true, events: ['push', 'pull_request'], branch_filter: '*' }); setEdit({}); }}>웹훅 추가</Button>} style={{ maxWidth: 960 }}>
      {hooks.isError && <Alert type="error" message={(hooks.error as Error).message} />}
      <Table<Hook> rowKey="id" size="small" dataSource={hooks.data} pagination={false} locale={{ emptyText: '웹훅 없음' }}
        columns={[
          { title: '주소', render: (_, h) => <><Typography.Text code>{h.config.url}</Typography.Text> <Tag>{h.type}</Tag></> },
          { title: '이벤트', render: (_, h) => h.events.join(', ') },
          { title: '상태', width: 70, render: (_, h) => (h.active ? <Tag color="green">켜짐</Tag> : <Tag>꺼짐</Tag>) },
          { title: '', width: 210, render: (_, h) => (
            <Space>
              {isRepo && <Button size="small" onClick={() => test.mutate(h.id)}>시험</Button>}
              <Button size="small" onClick={() => { form.setFieldsValue({ ...h, url: h.config.url, content_type: h.config.content_type ?? 'json', secret: '' }); setEdit(h); }}>고치기</Button>
              <Popconfirm title="지울까요?" onConfirm={() => remove.mutate(h.id)}><Button size="small" danger>지우기</Button></Popconfirm>
            </Space>) },
        ]} />
      <Modal width={720} open={!!edit} title={edit?.id ? '웹훅 고치기' : '웹훅 추가'} onCancel={() => setEdit(null)} onOk={() => form.submit()} confirmLoading={save.isPending}>
        <Form form={form} layout="vertical" onFinish={save.mutate}>
          <Form.Item name="type" label="종류"><Radio.Group options={['gitea', 'slack', 'msteams', 'dingtalk', 'discord', 'telegram', 'matrix', 'feishu', 'wechatwork', 'packagist'].map((v) => ({ value: v, label: v }))} /></Form.Item>
          <Form.Item name="url" label="받는 주소" rules={[{ required: true, type: 'url' }]}><Input /></Form.Item>
          <Form.Item name="content_type" label="본문 형식"><Radio.Group options={[{ value: 'json', label: 'JSON' }, { value: 'form', label: 'form' }]} /></Form.Item>
          <Form.Item name="secret" label={edit?.id ? '서명 비밀값(바꿀 때만)' : '서명 비밀값'}><Input.Password autoComplete="new-password" /></Form.Item>
          <Form.Item name="events" label="이벤트"><Select mode="multiple" options={HOOK_EVENTS.map((e) => ({ value: e, label: e }))} /></Form.Item>
          <Form.Item name="branch_filter" label="브랜치 거르개(glob)"><Input /></Form.Item>
          <Form.Item name="active" valuePropName="checked"><Checkbox>켜기</Checkbox></Form.Item>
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
    <Box title="배포 키" extra={<Button size="small" onClick={() => { form.resetFields(); form.setFieldsValue({ read_only: true }); setOpen(true); }}>키 추가</Button>} style={{ maxWidth: 960 }}>
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>배포 서버가 이 저장소 하나만 SSH 로 받게 하는 키입니다(사람 계정 대신).</Typography.Paragraph>
      <Table<DeployKey> rowKey="id" size="small" dataSource={keys.data} pagination={false} locale={{ emptyText: '배포 키 없음' }}
        columns={[
          { title: '이름', dataIndex: 'title' },
          { title: '지문', dataIndex: 'fingerprint', render: (v) => <Typography.Text code>{v}</Typography.Text> },
          { title: '권한', width: 90, render: (_, k) => (k.read_only ? <Tag>읽기</Tag> : <Tag color="red">쓰기</Tag>) },
          { title: '추가', width: 120, render: (_, k) => ago(k.created_at) },
          { title: '', width: 80, render: (_, k) => <Popconfirm title="지울까요?" onConfirm={() => remove.mutate(k.id)}><Button size="small" danger>지우기</Button></Popconfirm> },
        ]} />
      <Modal open={open} title="배포 키 추가" onCancel={() => setOpen(false)} onOk={() => form.submit()} confirmLoading={add.isPending}>
        <Form form={form} layout="vertical" onFinish={add.mutate}>
          <Form.Item name="title" label="이름" rules={[{ required: true }]}><Input placeholder="deploy-dev 서버" /></Form.Item>
          <Form.Item name="key" label="공개 키" rules={[{ required: true }]}><Input.TextArea rows={4} placeholder="ssh-ed25519 AAAA..." /></Form.Item>
          <Form.Item name="read_only" valuePropName="checked"><Checkbox>읽기만(권장)</Checkbox></Form.Item>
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
  const saveSecret = useMutation({ mutationFn: (v: { name: string; data: string }) => g.put(`${base}/actions/secrets/${enc(v.name)}`, { data: v.data }), onSuccess: () => { setSOpen(null); refresh(); message.success('저장했습니다(값은 다시 볼 수 없습니다)'); }, onError: err(message) });
  const delSecret = useMutation({ mutationFn: (n: string) => g.del(`${base}/actions/secrets/${enc(n)}`), onSuccess: refresh, onError: err(message) });
  const saveVar = useMutation({
    mutationFn: (v: { name: string; value: string }) => (vEdit?.name ? g.put(`${base}/actions/variables/${enc(vEdit.name)}`, { name: v.name, value: v.value }) : g.post(`${base}/actions/variables/${enc(v.name)}`, { value: v.value })),
    onSuccess: () => { setVEdit(null); refresh(); }, onError: err(message),
  });
  const delVar = useMutation({ mutationFn: (n: string) => g.del(`${base}/actions/variables/${enc(n)}`), onSuccess: refresh, onError: err(message) });
  const managed = (n: string) => /^DB_(WORK|CI|DEV|PROD|ADMIN|READONLY)_/.test(n) || /^(WORK|CI)_SCHEMA_PW$/.test(n);
  const NAME = { pattern: /^[A-Za-z_][A-Za-z0-9_]*$/, message: '영문·숫자·_ (GITEA_·GITHUB_ 로 시작하면 안 됨)' };
  return (
    <Space direction="vertical" size="large" style={{ width: '100%', maxWidth: 960 }}>
      <Box title="Actions 비밀값" extra={<Button size="small" onClick={() => { sForm.resetFields(); setSOpen(''); }}>비밀값 추가</Button>}>
        <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
          값은 저장한 뒤 다시 볼 수 없습니다. <Tag color="orange">asset-cms 관리</Tag> 표시는 관리 → DB 접속 정보·DB 환경이 넣는 값이라 거기서 바꾸세요.
        </Typography.Paragraph>
        <Table<Secret> rowKey="name" size="small" dataSource={secrets.data} pagination={false} locale={{ emptyText: '비밀값 없음' }}
          columns={[
            { title: '이름', render: (_, s) => <><Typography.Text code>{s.name}</Typography.Text> {managed(s.name) && <Tag color="orange">asset-cms 관리</Tag>}</> },
            { title: '만든 날', width: 160, render: (_, s) => fmtTime(s.created_at ?? s.created) },
            { title: '', width: 150, render: (_, s) => <Space><Button size="small" onClick={() => { sForm.setFieldsValue({ name: s.name, data: '' }); setSOpen(s.name); }}>값 바꾸기</Button><Popconfirm title="지울까요?" onConfirm={() => delSecret.mutate(s.name)}><Button size="small" danger>지우기</Button></Popconfirm></Space> },
          ]} />
      </Box>
      <Box title="Actions 변수" extra={<Button size="small" onClick={() => { vForm.resetFields(); setVEdit({}); }}>변수 추가</Button>}>
        <Table<Variable> rowKey="name" size="small" dataSource={vars.data} pagination={false} locale={{ emptyText: '변수 없음' }}
          columns={[
            { title: '이름', render: (_, v) => <Typography.Text code>{v.name}</Typography.Text> },
            { title: '값', dataIndex: 'data' },
            { title: '', width: 140, render: (_, v) => <Space><Button size="small" onClick={() => { vForm.setFieldsValue({ name: v.name, value: v.data }); setVEdit(v); }}>고치기</Button><Popconfirm title="지울까요?" onConfirm={() => delVar.mutate(v.name)}><Button size="small" danger>지우기</Button></Popconfirm></Space> },
          ]} />
      </Box>
      <Modal open={sOpen !== null} title="비밀값" onCancel={() => setSOpen(null)} onOk={() => sForm.submit()} confirmLoading={saveSecret.isPending}>
        <Form form={sForm} layout="vertical" onFinish={saveSecret.mutate}>
          <Form.Item name="name" label="이름" rules={[{ required: true }, NAME]}><Input disabled={!!sOpen} /></Form.Item>
          <Form.Item name="data" label="값" rules={[{ required: true }]}><Input.Password autoComplete="new-password" /></Form.Item>
        </Form>
      </Modal>
      <Modal open={!!vEdit} title="변수" onCancel={() => setVEdit(null)} onOk={() => vForm.submit()} confirmLoading={saveVar.isPending}>
        <Form form={vForm} layout="vertical" onFinish={saveVar.mutate}>
          <Form.Item name="name" label="이름" rules={[{ required: true }, NAME]}><Input /></Form.Item>
          <Form.Item name="value" label="값" rules={[{ required: true }]}><Input.TextArea rows={3} /></Form.Item>
        </Form>
      </Modal>
    </Space>
  );
}

// ------------------------------------------------------------------ 알림 메일(asset-cms)

interface Notify { emails: string; events: string[]; enabled: boolean; lastSentAt?: string; lastResult?: string; updatedBy?: string; mailConfigured: boolean; allEvents: string[] }
const EVENT_LABEL: Record<string, string> = { pull_request: 'PR 열림·병합·닫힘·리뷰 요청', pull_request_review: 'PR 리뷰(승인·변경 요청)', release: '릴리스 게시', workflow_run: '파이프라인 실패', push: 'dev·main 에 커밋', issues: '이슈 열림·닫힘' };

export function NotifySettings({ owner, repo }: { owner: string; repo: string }) {
  const path = `/repos/${owner}/${repo}/notify`;
  const n = useQuery({ queryKey: ['notify', owner, repo], queryFn: () => api<Notify>(path) });
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [form] = Form.useForm();
  const save = useMutation({ mutationFn: (v: unknown) => put<Notify>(path, v), onSuccess: () => { qc.invalidateQueries({ queryKey: ['notify', owner, repo] }); message.success('저장했습니다'); }, onError: err(message) });
  const test = useMutation({ mutationFn: () => post<{ result: string }>(`${path}/test`), onSuccess: (r) => { message.info(r.result); qc.invalidateQueries({ queryKey: ['notify', owner, repo] }); }, onError: err(message) });
  if (n.isError) return <Alert type="error" message={(n.error as Error).message} />;
  if (!n.data) return null;
  return (
    <Box title="프로젝트 알림 메일" style={{ maxWidth: 800 }} extra={n.data.enabled ? <Label color={gh.success}>켜짐</Label> : <Label>꺼짐</Label>}>
      {!n.data.mailConfigured && <Alert type="warning" showIcon style={{ marginBottom: 12 }} message="메일 서버가 설정되지 않았습니다" description="저장은 되지만 보내지지 않습니다. 운영자가 asset-cms 서버에 SPRING_MAIL_HOST(·PORT·USERNAME·PASSWORD)를 넣어야 합니다." />}
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
        이 프로젝트의 대표 메일(팀 그룹 메일 등)로 보냅니다. 사람마다 받는 Gitea 알림(리뷰 요청·멘션)은 각자의 계정 이메일로 갑니다(관리 → 사용자).
      </Typography.Paragraph>
      <Form form={form} layout="vertical" initialValues={{ emails: n.data.emails.split(',').filter(Boolean).join('\n'), events: n.data.events, enabled: n.data.enabled }} key={n.dataUpdatedAt} onFinish={(v) => save.mutate({ ...v, emails: v.emails })}>
        <Form.Item name="emails" label="받는 주소(한 줄에 하나, 최대 30개)"><Input.TextArea rows={4} placeholder={'dev-team@company.co.kr\nlead@company.co.kr'} /></Form.Item>
        <Form.Item name="events" label="보낼 일"><Checkbox.Group options={n.data.allEvents.map((e) => ({ value: e, label: EVENT_LABEL[e] ?? e }))} style={{ display: 'grid', gap: 6 }} /></Form.Item>
        <Form.Item name="enabled" valuePropName="checked"><Checkbox>알림 켜기</Checkbox></Form.Item>
        <Space>
          <GreenButton htmlType="submit" loading={save.isPending}>저장</GreenButton>
          <Button onClick={() => test.mutate()} loading={test.isPending}>시험 메일 보내기</Button>
        </Space>
      </Form>
      <div style={{ marginTop: 12, color: gh.muted, fontSize: 12 }}>
        마지막 보냄: {n.data.lastSentAt ? `${fmtTime(n.data.lastSentAt)} · ${n.data.lastResult}` : '없음'} {n.data.updatedBy && `· 마지막 수정 ${n.data.updatedBy}`}
        <br />조직 웹훅이 asset-cms 에 연결돼 있어야 이벤트를 받습니다(관리 → 조직 → 웹훅 연결).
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
  const transfer = useMutation({ mutationFn: () => g.post(`${base}/transfer`, { new_owner: newOwner }), onSuccess: () => { message.success('옮겼습니다'); nav(`/repos/${newOwner}/${repo}`); }, onError: err(message) });
  const remove = useMutation({ mutationFn: () => g.del(base), onSuccess: () => { message.success('지웠습니다'); nav('/repos'); }, onError: err(message) });
  const row = (title: string, desc: string, action: React.ReactNode) => (
    <div style={{ display: 'flex', alignItems: 'center', gap: 16, padding: '12px 0', borderBottom: `1px solid ${gh.border}` }}>
      <div style={{ flex: 1 }}><b>{title}</b><div style={{ color: gh.muted }}>{desc}</div></div>{action}
    </div>
  );
  return (
    <Box title="위험 영역" danger style={{ maxWidth: 960 }}>
      {row(archived ? '보관 풀기' : '보관하기', '보관하면 읽기 전용이 됩니다(푸시·PR·이슈 막힘).',
        <Popconfirm title={archived ? '보관을 풀까요?' : '보관할까요?'} onConfirm={() => archive.mutate()}><Button danger>{archived ? '보관 풀기' : '보관'}</Button></Popconfirm>)}
      {isPortalAdmin && row('다른 조직으로 옮기기', '저장소 주소가 바뀝니다. 포털 관리자만.',
        <Space><Input placeholder="새 조직" value={newOwner} onChange={(e) => setNewOwner(e.target.value)} style={{ width: 160 }} /><Popconfirm title={`${newOwner} 로 옮길까요?`} onConfirm={() => transfer.mutate()} disabled={!newOwner}><Button danger disabled={!newOwner}>옮기기</Button></Popconfirm></Space>)}
      {isPortalAdmin && row('저장소 지우기', '되돌릴 수 없습니다. 위키·이슈·릴리스까지 지워집니다. 포털 관리자만.',
        <Space><Input placeholder={`${owner}/${repo} 입력`} value={confirm} onChange={(e) => setConfirm(e.target.value)} style={{ width: 200 }} /><Button danger type="primary" disabled={confirm !== `${owner}/${repo}`} loading={remove.isPending} onClick={() => remove.mutate()}>지우기</Button></Space>)}
    </Box>
  );
}
