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
          { key: 'profile', label: '프로필' }, { key: 'emails', label: '이메일' }, { key: 'ssh', label: 'SSH 키' }, { key: 'gpg', label: 'GPG 키' },
          { key: 'token', label: 'git 토큰' }, { key: 'teams', label: '내 조직·팀' }, { key: 'stars', label: '별표한 저장소' }, { key: 'watching', label: '지켜보는 저장소' },
        ]} />
      <div style={{ flex: 1, minWidth: 0, maxWidth: 960 }}>
        {sec === 'profile' && <Profile />}
        {sec === 'emails' && <Emails />}
        {sec === 'ssh' && <SshKeys />}
        {sec === 'gpg' && <GpgKeys />}
        {sec === 'token' && <TokenHelp />}
        {sec === 'teams' && <MyTeams />}
        {sec === 'stars' && <RepoList path="/user/starred" title="별표한 저장소" />}
        {sec === 'watching' && <RepoList path="/user/subscriptions" title="지켜보는 저장소(알림 받음)" />}
      </div>
    </div>
  );
}

function Profile() {
  const me = useG<GUser>('/user');
  const s = useG<Settings>('/user/settings');
  const qc = useQueryClient();
  const { message } = App.useApp();
  const save = useMutation({ mutationFn: (v: Partial<Settings>) => g.patch('/user/settings', v), onSuccess: () => { qc.invalidateQueries(); message.success('저장했습니다'); }, onError: (e: Error) => message.error(e.message) });
  if (!s.data) return null;
  return (
    <Box title={`프로필 · ${me.data?.login ?? ''}`}>
      <Form layout="vertical" initialValues={s.data} onFinish={save.mutate}>
        <Form.Item name="full_name" label="이름"><Input /></Form.Item>
        <Form.Item name="description" label="소개"><Input.TextArea rows={2} /></Form.Item>
        <Form.Item name="location" label="위치"><Input /></Form.Item>
        <Form.Item name="website" label="웹사이트"><Input /></Form.Item>
        <Form.Item name="diff_view_style" label="차이 보기"><Select options={[{ value: 'unified', label: '한 줄로' }, { value: 'split', label: '나란히' }]} /></Form.Item>
        <Form.Item name="hide_email" label="이메일 숨기기"><Select options={[{ value: true, label: '숨김' }, { value: false, label: '보임' }]} /></Form.Item>
        <Form.Item name="hide_activity" label="활동 숨기기"><Select options={[{ value: true, label: '숨김' }, { value: false, label: '보임' }]} /></Form.Item>
        <GreenButton htmlType="submit" loading={save.isPending}>저장</GreenButton>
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
    <Box title="이메일">
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
        대표 이메일은 관리자가 정합니다(관리 → 사용자). 커밋 작성자 이메일이 다르면 여기 덧붙여야 커밋이 내 것으로 보입니다.
      </Typography.Paragraph>
      <Table<Email> rowKey="email" size="small" dataSource={emails.data} pagination={false}
        columns={[
          { title: '이메일', dataIndex: 'email' },
          { title: '', width: 160, render: (_, e) => <Space>{e.primary && <Tag color="blue">대표</Tag>}{e.verified ? <Tag color="green">확인</Tag> : <Tag>미확인</Tag>}</Space> },
          { title: '', width: 80, render: (_, e) => !e.primary && <Popconfirm title="뺄까요?" onConfirm={() => del.mutate(e.email)}><Button size="small" danger>빼기</Button></Popconfirm> },
        ]} />
      <Space.Compact style={{ marginTop: 12, width: 420 }}>
        <Input placeholder="덧붙일 이메일(커밋용)" value={add} onChange={(e) => setAdd(e.target.value)} />
        <Button disabled={!/^\S+@\S+\.\S+$/.test(add)} loading={addM.isPending} onClick={() => addM.mutate()}>추가</Button>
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
    <Box title="SSH 키" extra={<GreenButton size="small" onClick={() => { form.resetFields(); setOpen(true); }}>새 SSH 키</GreenButton>}>
      <CommandBlock lines={['ssh-keygen -t ed25519 -C "내이메일@회사"', 'cat ~/.ssh/id_ed25519.pub   # 이 내용을 붙여 넣기']} />
      <Table<Key> rowKey="id" size="small" dataSource={keys.data} pagination={false} style={{ marginTop: 12 }} locale={{ emptyText: 'SSH 키가 없습니다' }}
        columns={[
          { title: '이름', dataIndex: 'title' },
          { title: '지문', dataIndex: 'fingerprint', render: (v) => <Typography.Text code>{v}</Typography.Text> },
          { title: '추가', width: 110, render: (_, k) => ago(k.created_at) },
          { title: '마지막 사용', width: 110, render: (_, k) => ago(k.last_used_at && !k.last_used_at.startsWith('0001') ? k.last_used_at : null) },
          { title: '', width: 80, render: (_, k) => <Popconfirm title="지울까요?" onConfirm={() => del.mutate(k.id)}><Button size="small" danger>지우기</Button></Popconfirm> },
        ]} />
      <Modal open={open} title="새 SSH 키" onCancel={() => setOpen(false)} onOk={() => form.submit()} confirmLoading={add.isPending}>
        <Form form={form} layout="vertical" onFinish={add.mutate}>
          <Form.Item name="title" label="이름" rules={[{ required: true }]}><Input placeholder="회사 노트북" /></Form.Item>
          <Form.Item name="key" label="공개 키" rules={[{ required: true }]}><Input.TextArea rows={4} placeholder="ssh-ed25519 AAAA..." /></Form.Item>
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
    <Box title="GPG 키(커밋 서명)" extra={<GreenButton size="small" onClick={() => setOpen(true)}>새 GPG 키</GreenButton>}>
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>보호 규칙에서 "서명된 커밋만"을 켠 브랜치에 올리려면 필요합니다.</Typography.Paragraph>
      <Table<Gpg> rowKey="id" size="small" dataSource={keys.data} pagination={false} locale={{ emptyText: 'GPG 키가 없습니다' }}
        columns={[
          { title: '키 ID', dataIndex: 'key_id', render: (v) => <Typography.Text code>{v}</Typography.Text> },
          { title: '이메일', render: (_, k) => k.emails.map((e) => <Tag key={e.email} color={e.verified ? 'green' : 'default'}>{e.email}</Tag>) },
          { title: '추가', width: 160, render: (_, k) => fmtTime(k.created_at) },
          { title: '', width: 80, render: (_, k) => <Popconfirm title="지울까요?" onConfirm={() => del.mutate(k.id)}><Button size="small" danger>지우기</Button></Popconfirm> },
        ]} />
      <Modal open={open} title="새 GPG 키" onCancel={() => setOpen(false)} onOk={() => add.mutate()} confirmLoading={add.isPending}>
        <CommandBlock lines={['gpg --armor --export 내이메일@회사']} />
        <Input.TextArea rows={8} style={{ marginTop: 12 }} value={armored} onChange={(e) => setArmored(e.target.value)} placeholder="-----BEGIN PGP PUBLIC KEY BLOCK-----" />
      </Modal>
    </Box>
  );
}

function TokenHelp() {
  const user = useSession((s) => s.user);
  const server = useG<{ version: string }>('/version');
  return (
    <Box title="git 토큰(개인 액세스 토큰)">
      <Typography.Paragraph>
        git clone·push 를 https 로 할 때 비밀번호 대신 씁니다. 토큰은 본인만 볼 수 있어 asset-cms 가 대신 만들지 않습니다.
        Gitea 화면(설정 → 애플리케이션)에서 만들고, 권한은 <Typography.Text code>write:repository</Typography.Text> 하나면 됩니다.
      </Typography.Paragraph>
      <Alert type="info" showIcon message="Gitea 화면 로그인이 필요하면 관리자에게 Gitea 비밀번호 재설정을 요청하세요(asset-cms 로그인과 별개)." />
      <div style={{ marginTop: 12 }}>
        <CommandBlock lines={[
          `git config --global user.name "${user?.displayName ?? user?.giteaUsername ?? ''}"`,
          'git config --global user.email "대표이메일"',
          'git config --global credential.helper manager   # Windows: 처음 한 번 토큰을 넣으면 기억',
          `# 아이디: ${user?.giteaUsername ?? ''}   비밀번호 칸: 토큰`,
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
      <Box title="내 조직">
        <Table<Org> rowKey="id" size="small" dataSource={orgs.data} pagination={false} onRow={(o) => ({ onClick: () => nav(`/orgs/${o.username}`), style: { cursor: 'pointer' } })}
          columns={[{ title: '조직', dataIndex: 'username' }, { title: '이름', dataIndex: 'full_name' }, { title: '설명', dataIndex: 'description' }]} />
      </Box>
      <Box title="내 팀">
        <Table rowKey="id" size="small" dataSource={teams.data} pagination={false}
          columns={[{ title: '조직', render: (_, t) => t.organization?.username }, { title: '팀', dataIndex: 'name' }, { title: '권한', dataIndex: 'permission' }]} />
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
      <Table<Repo> rowKey="id" size="small" loading={list.isLoading} dataSource={list.data?.items} locale={{ emptyText: '없습니다' }}
        pagination={{ current: page, pageSize: 20, total: list.data?.total, onChange: setPage }}
        onRow={(r) => ({ onClick: () => nav(`/repos/${r.full_name}`), style: { cursor: 'pointer' } })}
        columns={[{ title: '저장소', dataIndex: 'full_name' }, { title: '설명', dataIndex: 'description' }, { title: '바뀜', width: 120, render: (_, r) => ago(r.updated_at) }]} />
    </Box>
  );
}

