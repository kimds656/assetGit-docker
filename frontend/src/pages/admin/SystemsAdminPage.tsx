import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Form, Input, Modal, Select, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, post, put } from '../../api/client';
import { GreenButton } from '../../theme';

interface SystemRow { systemId: string; name: string; giteaOrg: string; status: string; templateRepo?: string; dbKind?: string }
interface Created { system: SystemRow; orgCreated: boolean; teamsCreated: string[] }

const DB_KINDS = [
  { value: 'tibero', label: 'Tibero' },
  { value: 'oracle', label: 'Oracle' },
  { value: 'postgresql', label: 'PostgreSQL [준비 중]' },
];

/** 관리 → 대상 시스템: asset-cms 가 관리할 시스템(프로젝트) 등록. 시스템 1개 = Gitea 조직 1개. */
export default function SystemsAdminPage() {
  const list = useQuery({ queryKey: ['admin', 'systems'], queryFn: () => api<SystemRow[]>('/admin/systems') });
  const [edit, setEdit] = useState<SystemRow | 'new' | null>(null);
  const [form] = Form.useForm();
  const qc = useQueryClient();
  const nav = useNavigate();
  const { message } = App.useApp();
  const done = () => { setEdit(null); qc.invalidateQueries({ queryKey: ['admin', 'systems'] }); qc.invalidateQueries({ queryKey: ['systems'] }); };
  const create = useMutation({
    mutationFn: (v: SystemRow) => post<Created>('/admin/systems', v),
    onSuccess: (r) => {
      done();
      message.success(`${r.system.systemId} 등록${r.orgCreated ? ' · 조직 생성' : ''}${r.teamsCreated.length ? ' · 팀 ' + r.teamsCreated.join(', ') : ''}. 다음: 사용자·저장소·DB 접속 정보`);
    },
    onError: (e: Error) => message.error(e.message),
  });
  const update = useMutation({
    mutationFn: (v: SystemRow) => put<SystemRow>(`/admin/systems/${(edit as SystemRow).systemId}`, v),
    onSuccess: () => { done(); message.success('저장했습니다.'); },
    onError: (e: Error) => message.error(e.message),
  });
  const isNew = edit === 'new';
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Space style={{ width: '100%', justifyContent: 'space-between' }}>
        <Typography.Title level={4} style={{ margin: 0 }}>대상 시스템</Typography.Title>
        <GreenButton onClick={() => { form.resetFields(); setEdit('new'); }}>새 시스템</GreenButton>
      </Space>
      <Typography.Text type="secondary">
        asset-cms 가 관리하는 시스템(프로젝트)입니다. 시스템마다 Gitea 조직 하나, 기본 팀 5개(developers·db-approvers·admins·dba·release),
        새 저장소용 견본 저장소, 대상 DB 종류를 둡니다. 등록 뒤 순서: 사용자 → 저장소 → DB 접속 정보 → DB 환경(공용·CI·개인 스키마).
      </Typography.Text>
      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Table<SystemRow> rowKey="systemId" size="small" loading={list.isLoading} dataSource={list.data} pagination={false}
        columns={[
          { title: '시스템', render: (_, s) => <b>{s.systemId}</b> },
          { title: '이름', dataIndex: 'name' },
          { title: 'Gitea 조직', render: (_, s) => <a onClick={() => nav(`/orgs/${s.giteaOrg}`)}>{s.giteaOrg}</a> },
          { title: '견본 저장소', dataIndex: 'templateRepo' },
          { title: 'DB 종류', render: (_, s) => s.dbKind ? <Tag>{s.dbKind}</Tag> : <Typography.Text type="secondary">DB 형상 안 씀</Typography.Text> },
          { title: '상태', width: 90, render: (_, s) => <Tag color={s.status === 'ACTIVE' ? 'green' : undefined}>{s.status === 'ACTIVE' ? '사용' : '중지'}</Tag> },
          { title: '', width: 90, render: (_, s) => <Button size="small" onClick={() => { form.setFieldsValue(s); setEdit(s); }}>고치기</Button> },
        ]} />
      <Modal open={edit !== null} title={isNew ? '새 대상 시스템' : '대상 시스템 고치기'} onCancel={() => setEdit(null)} onOk={() => form.submit()}
        confirmLoading={create.isPending || update.isPending}>
        <Form form={form} layout="vertical" onFinish={(v) => (isNew ? create : update).mutate(v)} initialValues={{ status: 'ACTIVE' }}>
          <Form.Item name="systemId" label="시스템 아이디(바꿀 수 없음)" rules={[{ required: true, pattern: /^[a-z][a-z0-9_-]{1,29}$/, message: '영문 소문자로 시작, 2~30자' }]}>
            <Input disabled={!isNew} placeholder="예: icam" />
          </Form.Item>
          <Form.Item name="name" label="이름" rules={[{ required: true }]}><Input placeholder="예: ICAM 사무수탁" /></Form.Item>
          <Form.Item name="giteaOrg" label="Gitea 조직(없으면 만듦, 비우면 시스템 아이디)" extra="이미 있는 조직이면 그대로 연결하고, 빠진 기본 팀만 만듭니다.">
            <Input disabled={!isNew} placeholder="예: icam" />
          </Form.Item>
          <Form.Item name="templateRepo" label="견본 저장소(비우면 <조직>-template)"><Input placeholder="예: icam-template" /></Form.Item>
          <Form.Item name="dbKind" label="대상 DB 종류" extra="비우면 DB 형상(스키마·DB 파이프라인)을 쓰지 않습니다.">
            <Select allowClear options={DB_KINDS} placeholder="선택" />
          </Form.Item>
          {!isNew && <Form.Item name="status" label="상태"><Select options={[{ value: 'ACTIVE', label: '사용' }, { value: 'INACTIVE', label: '중지' }]} /></Form.Item>}
        </Form>
      </Modal>
    </Space>
  );
}
