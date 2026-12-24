import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Form, Input, Modal, Radio, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, post } from '../../api/client';
import { enc, g } from '../../api/gitea';
import { GreenButton, gh } from '../../theme';

interface Org { id: number; username: string; full_name: string; description: string; email?: string; visibility: string }
interface HookStatus { connected: boolean; url?: string; active?: boolean; defaultUrl: string }

/** 관리 → 조직: 조직 목록·만들기·asset-cms 웹훅 연결. 조직 하나 = 시스템(업무 단위) 하나. */
export default function OrgsAdminPage() {
  const orgs = useQuery({ queryKey: ['admin', 'orgs'], queryFn: () => g.get<Org[]>('/admin/orgs?limit=100', { admin: true }) });
  const [open, setOpen] = useState(false);
  const [hookOrg, setHookOrg] = useState<string | null>(null);
  const nav = useNavigate();
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [form] = Form.useForm();
  const create = useMutation({
    mutationFn: (v: Partial<Org>) => g.post('/orgs', v, { admin: true }),
    onSuccess: () => { setOpen(false); qc.invalidateQueries({ queryKey: ['admin', 'orgs'] }); message.success('만들었습니다. 팀(developers 등)과 웹훅을 이어서 설정하세요.'); },
    onError: (e: Error) => message.error(e.message),
  });
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Space style={{ width: '100%', justifyContent: 'space-between' }}>
        <Typography.Title level={4} style={{ margin: 0 }}>조직</Typography.Title>
        <GreenButton onClick={() => { form.resetFields(); form.setFieldsValue({ visibility: 'private' }); setOpen(true); }}>새 조직</GreenButton>
      </Space>
      {orgs.isError && <Alert type="error" message={(orgs.error as Error).message} />}
      <Table<Org> rowKey="id" size="small" loading={orgs.isLoading} dataSource={orgs.data} pagination={false}
        columns={[
          { title: '조직', render: (_, o) => <a onClick={() => nav(`/orgs/${o.username}`)}><b>{o.username}</b></a> },
          { title: '이름', dataIndex: 'full_name' },
          { title: '대표 이메일', dataIndex: 'email' },
          { title: '공개', width: 90, render: (_, o) => <Tag>{o.visibility === 'private' ? '비공개' : o.visibility === 'limited' ? '사내' : '공개'}</Tag> },
          { title: '', width: 260, render: (_, o) => (
            <Space>
              <Button size="small" onClick={() => nav(`/orgs/${o.username}?tab=teams`)}>팀·구성원</Button>
              <Button size="small" onClick={() => setHookOrg(o.username)}>asset-cms 웹훅</Button>
            </Space>) },
        ]} />
      <Modal open={open} title="새 조직" onCancel={() => setOpen(false)} onOk={() => form.submit()} confirmLoading={create.isPending}>
        <Form form={form} layout="vertical" onFinish={create.mutate}>
          <Form.Item name="username" label="조직 아이디(주소에 쓰임)" rules={[{ required: true, pattern: /^[A-Za-z0-9][A-Za-z0-9._-]{0,38}$/ }]}><Input placeholder="예: icam" /></Form.Item>
          <Form.Item name="full_name" label="표시 이름"><Input /></Form.Item>
          <Form.Item name="email" label="대표 이메일"><Input type="email" /></Form.Item>
          <Form.Item name="description" label="설명"><Input /></Form.Item>
          <Form.Item name="visibility" label="공개 범위"><Radio.Group options={[{ value: 'private', label: '비공개' }, { value: 'limited', label: '사내' }, { value: 'public', label: '공개' }]} /></Form.Item>
        </Form>
      </Modal>
      {hookOrg && <HookModal org={hookOrg} onClose={() => setHookOrg(null)} />}
    </Space>
  );
}

function HookModal({ org, onClose }: { org: string; onClose: () => void }) {
  const st = useQuery({ queryKey: ['admin', 'orghook', org], queryFn: () => api<HookStatus>(`/admin/webhooks/orgs/${enc(org)}`) });
  const [url, setUrl] = useState('');
  const qc = useQueryClient();
  const { message } = App.useApp();
  const connect = useMutation({
    mutationFn: () => post<HookStatus>(`/admin/webhooks/orgs/${enc(org)}`, { url: url || st.data?.url || st.data?.defaultUrl }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['admin', 'orghook', org] }); message.success('연결했습니다'); },
    onError: (e: Error) => message.error(e.message),
  });
  return (
    <Modal open title={`asset-cms 웹훅: ${org}`} onCancel={onClose} footer={<Space><Button onClick={onClose}>닫기</Button><GreenButton loading={connect.isPending} onClick={() => connect.mutate()}>{st.data?.connected ? '다시 맞추기' : '연결'}</GreenButton></Space>}>
      <Typography.Paragraph>
        조직의 모든 저장소 이벤트(PR·리뷰·릴리스·파이프라인·push·이슈)를 asset-cms 로 보냅니다. 이걸로 PR 병합 때 DB 선점이 풀리고, 프로젝트 알림 메일이 나갑니다. 서명 비밀값은 서버가 넣습니다.
      </Typography.Paragraph>
      {st.data && (st.data.connected ? <Alert type="success" showIcon message={`연결됨: ${st.data.url}${st.data.active ? '' : ' (꺼짐)'}`} /> : <Alert type="warning" showIcon message="연결 안 됨" />)}
      <Input style={{ marginTop: 12 }} placeholder={st.data?.url ?? st.data?.defaultUrl} value={url} onChange={(e) => setUrl(e.target.value)} />
      <div style={{ color: gh.muted, fontSize: 12, marginTop: 4 }}>같은 Docker 안이면 기본값({st.data?.defaultUrl}) 그대로 두세요.</div>
    </Modal>
  );
}
