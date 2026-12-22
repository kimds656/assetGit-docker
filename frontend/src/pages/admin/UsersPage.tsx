import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Checkbox, Form, Input, Modal, Radio, Select, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { api, post } from '../../api/client';
import { GTeam, enc, g } from '../../api/gitea';
import { useSession } from '../../store/session';
import { Box, GreenButton, gh } from '../../theme';
import { ago, fmtTime } from '../../util/format';

interface Row { userId: number; loginName: string; source: 'AD' | 'LOCAL'; email: string | null; giteaUsername: string | null; displayName: string | null; status: string; approvedBy: string | null; approvedAt: string | null; createdAt: string; hasPassword: boolean }
interface GiteaInfo { login: string; email: string; fullName: string; siteAdmin: boolean; prohibitLogin: boolean; active: boolean; lastLogin?: string }
interface View { user: Row; roles: string[]; gitea: GiteaInfo | null }
interface ListRes { users: View[]; giteaOnly: GiteaInfo[]; giteaError: string | null }

const STATUS: Record<string, [string, string]> = { PENDING: ['가입 대기', 'gold'], ACTIVE: ['사용', 'green'], INACTIVE: ['중지', 'default'] };
const ROLE_LABEL: Record<string, string> = { PORTAL_ADMIN: '포털 관리자', AUDITOR: '감사' };

/** SCM-900 관리 → 사용자: 승인·추가·이메일·역할·사용 중지 + 조직 팀 배정. */
export default function UsersPage() {
  const list = useQuery({ queryKey: ['admin', 'users'], queryFn: () => api<ListRes>('/admin/users') });
  const [filter, setFilter] = useState('all');
  const [q, setQ] = useState('');
  const [edit, setEdit] = useState<View | 'new' | null>(null);
  const [teamsFor, setTeamsFor] = useState<View | null>(null);
  const rows = (list.data?.users ?? []).filter((v) => (filter === 'all' || v.user.status === filter) &&
    (!q || [v.user.loginName, v.user.displayName, v.user.email, v.user.giteaUsername].some((s) => s?.toLowerCase().includes(q.toLowerCase()))));
  const pending = (list.data?.users ?? []).filter((v) => v.user.status === 'PENDING').length;
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Typography.Title level={4} style={{ margin: 0 }}>사용자</Typography.Title>
      {list.data?.giteaError && <Alert type="warning" message={`Gitea 계정 정보를 읽지 못했습니다: ${list.data.giteaError}`} />}
      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Space wrap>
        <Radio.Group value={filter} onChange={(e) => setFilter(e.target.value)} optionType="button"
          options={[{ value: 'all', label: '전체' }, { value: 'PENDING', label: `가입 대기 ${pending || ''}` }, { value: 'ACTIVE', label: '사용' }, { value: 'INACTIVE', label: '중지' }]} />
        <Input.Search allowClear placeholder="아이디·이름·이메일" onSearch={setQ} style={{ width: 260 }} />
        <GreenButton onClick={() => setEdit('new')}>사용자 추가</GreenButton>
      </Space>
      <Table<View> rowKey={(v) => v.user.userId} size="small" loading={list.isLoading} dataSource={rows} pagination={{ pageSize: 30 }}
        columns={[
          { title: '로그인 아이디', render: (_, v) => <><b>{v.user.loginName}</b> <Tag>{v.user.source}</Tag></> },
          { title: '이름', render: (_, v) => v.user.displayName },
          { title: '이메일', render: (_, v) => <>{v.user.email}{v.gitea && v.user.email && v.gitea.email !== v.user.email && <Tag color="orange" style={{ marginLeft: 4 }}>Gitea: {v.gitea.email}</Tag>}</> },
          { title: 'Gitea 아이디', render: (_, v) => v.user.giteaUsername ? <>{v.user.giteaUsername}{!v.gitea && <Tag color="red" style={{ marginLeft: 4 }}>Gitea 계정 없음</Tag>}{v.gitea?.prohibitLogin && <Tag style={{ marginLeft: 4 }}>로그인 금지</Tag>}</> : <span style={{ color: gh.muted }}>승인 때 정함</span> },
          { title: '역할', render: (_, v) => v.roles.map((r) => <Tag key={r} color="red">{ROLE_LABEL[r] ?? r}</Tag>) },
          { title: '상태', width: 90, render: (_, v) => <Tag color={STATUS[v.user.status]?.[1]}>{STATUS[v.user.status]?.[0] ?? v.user.status}</Tag> },
          { title: '마지막 Gitea 사용', width: 130, render: (_, v) => ago(v.gitea?.lastLogin && !v.gitea.lastLogin.startsWith('0001') ? v.gitea.lastLogin : null) },
          { title: '', width: 170, render: (_, v) => (
            <Space>
              <Button size="small" type={v.user.status === 'PENDING' ? 'primary' : 'default'} onClick={() => setEdit(v)}>{v.user.status === 'PENDING' ? '승인' : '고치기'}</Button>
              {v.user.giteaUsername && <Button size="small" onClick={() => setTeamsFor(v)}>팀</Button>}
            </Space>) },
        ]} />
      {(list.data?.giteaOnly.length ?? 0) > 0 && (
        <Box title={`Gitea 에만 있는 계정 ${list.data!.giteaOnly.length}`}>
          <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>asset-cms 로그인과 연결되지 않은 계정입니다(서비스 계정·옛 계정). 연결하려면 "사용자 추가"에서 같은 Gitea 아이디로 등록하세요.</Typography.Paragraph>
          <Table<GiteaInfo> rowKey="login" size="small" pagination={false} dataSource={list.data!.giteaOnly}
            columns={[{ title: 'Gitea 아이디', dataIndex: 'login' }, { title: '이름', dataIndex: 'fullName' }, { title: '이메일', dataIndex: 'email' }, { title: '사이트 관리자', render: (_, u) => u.siteAdmin && <Tag color="red">예</Tag> }]} />
        </Box>
      )}
      {edit && <UserModal view={edit === 'new' ? null : edit} onClose={() => setEdit(null)} />}
      {teamsFor && <TeamsModal view={teamsFor} onClose={() => setTeamsFor(null)} />}
    </Space>
  );
}

function UserModal({ view, onClose }: { view: View | null; onClose: () => void }) {
  const qc = useQueryClient();
  const { message } = App.useApp();
  const me = useSession((s) => s.user);
  const [form] = Form.useForm();
  const u = view?.user;
  const mode = !u ? 'new' : u.status === 'PENDING' ? 'approve' : 'edit';
  const save = useMutation({
    mutationFn: (v: Record<string, unknown>) => {
      if (mode === 'new') return post('/admin/users', v);
      if (mode === 'approve') return post(`/admin/users/${u!.userId}/approve`, v);
      const body = { ...v };
      if (!body.password) delete body.password;
      return api(`/admin/users/${u!.userId}`, { method: 'PATCH', body: JSON.stringify(body) });
    },
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['admin', 'users'] }); message.success('저장했습니다'); onClose(); },
    onError: (e: Error) => message.error(e.message),
  });
  const init = u
    ? { displayName: u.displayName, email: u.email, giteaUsername: u.giteaUsername ?? u.loginName.split('@')[0], roles: view!.roles, status: u.status }
    : { source: 'AD', roles: [] };
  const title = mode === 'new' ? '사용자 추가' : mode === 'approve' ? `가입 승인: ${u!.loginName}` : `사용자: ${u!.loginName}`;
  return (
    <Modal open title={title} onCancel={onClose} onOk={() => form.submit()} confirmLoading={save.isPending} okText={mode === 'approve' ? '승인' : '저장'}>
      <Form form={form} layout="vertical" initialValues={init} onFinish={save.mutate}>
        {mode === 'new' && (
          <>
            <Form.Item name="source" label="계정 종류">
              <Radio.Group options={[{ value: 'AD', label: '사내 AD(AD 비밀번호로 로그인)' }, { value: 'LOCAL', label: '자체 계정(협력사 등)' }]} />
            </Form.Item>
            <Form.Item name="loginName" label="로그인 아이디(AD 는 AD 아이디 그대로)" rules={[{ required: true, pattern: /^[a-z0-9][a-z0-9._@-]{1,99}$/, message: '영문 소문자·숫자·. _ - @' }]}><Input /></Form.Item>
          </>
        )}
        <Form.Item name="displayName" label="이름"><Input /></Form.Item>
        <Form.Item name="email" label="이메일(Gitea 알림이 이 주소로 갑니다)" rules={[{ required: true, type: 'email' }]}><Input /></Form.Item>
        <Form.Item name="giteaUsername" label="Gitea 아이디(정하면 바꿀 수 없음)" rules={[{ required: true, pattern: /^[A-Za-z0-9][A-Za-z0-9._-]{0,38}[A-Za-z0-9]$/, message: '영문·숫자·. _ - 2~40자' }]}>
          <Input disabled={mode === 'edit'} />
        </Form.Item>
        <Form.Item name="roles" label="역할"><Checkbox.Group options={[{ value: 'PORTAL_ADMIN', label: '포털 관리자' }, { value: 'AUDITOR', label: '감사(기록 보기)' }]} /></Form.Item>
        {mode === 'edit' && (
          <Form.Item name="status" label="상태"><Radio.Group disabled={u!.loginName === me?.loginName} options={[{ value: 'ACTIVE', label: '사용' }, { value: 'INACTIVE', label: '중지(asset-cms·Gitea 로그인 막음)' }]} /></Form.Item>
        )}
        <Form.Item noStyle shouldUpdate>
          {({ getFieldValue }) => ((mode === 'new' && getFieldValue('source') === 'LOCAL') || (mode === 'edit' && u!.source === 'LOCAL')) && (
            <Form.Item name="password" label={mode === 'edit' ? '새 비밀번호(바꿀 때만)' : '비밀번호'} rules={[{ required: mode === 'new', min: 10, message: '영문·숫자 섞어 10자 이상' }]}>
              <Input.Password autoComplete="new-password" />
            </Form.Item>
          )}
        </Form.Item>
        {u && <Typography.Text type="secondary" style={{ fontSize: 12 }}>가입 {fmtTime(u.createdAt)}{u.approvedBy && ` · 승인 ${u.approvedBy} ${fmtTime(u.approvedAt)}`}</Typography.Text>}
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
    <Modal open title={`팀 배정: ${login}`} onCancel={onClose} footer={<Button onClick={onClose}>닫기</Button>}>
      <Select style={{ width: '100%', marginBottom: 12 }} placeholder="조직" value={org} onChange={setOrg} options={(orgs.data ?? []).map((o) => ({ value: o.username, label: o.username }))} />
      <Table<GTeam> rowKey="id" size="small" pagination={false} loading={teams.isLoading || member.isLoading} dataSource={teams.data}
        columns={[
          { title: '팀', dataIndex: 'name' },
          { title: '권한', dataIndex: 'permission', width: 90 },
          { title: '소속', width: 80, render: (_, t) => <Checkbox checked={!!member.data?.[t.id]} onChange={(e) => toggle.mutate({ t, on: e.target.checked })} /> },
        ]} />
    </Modal>
  );
}
