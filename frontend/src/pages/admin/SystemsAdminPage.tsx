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
  { value: 'postgresql', label: 'PostgreSQL [coming soon]' },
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
      message.success(`Registered ${r.system.systemId}${r.orgCreated ? ' · organization created' : ''}${r.teamsCreated.length ? ' · teams ' + r.teamsCreated.join(', ') : ''}. Next: users, repositories, DB connections`);
    },
    onError: (e: Error) => message.error(e.message),
  });
  const update = useMutation({
    mutationFn: (v: SystemRow) => put<SystemRow>(`/admin/systems/${(edit as SystemRow).systemId}`, v),
    onSuccess: () => { done(); message.success('Saved.'); },
    onError: (e: Error) => message.error(e.message),
  });
  const isNew = edit === 'new';
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Space style={{ width: '100%', justifyContent: 'space-between' }}>
        <Typography.Title level={4} style={{ margin: 0 }}>Target systems</Typography.Title>
        <GreenButton onClick={() => { form.resetFields(); setEdit('new'); }}>New system</GreenButton>
      </Space>
      <Typography.Text type="secondary">
        Systems (projects) managed by asset-cms. Each system has one Gitea organization, five default teams (developers, db-approvers, admins, dba, release),
        a template repository for new repositories, and a target DB type. After registering: users → repositories → DB connections → DB environments (shared, CI and personal schemas).
      </Typography.Text>
      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Table<SystemRow> rowKey="systemId" size="small" loading={list.isLoading} dataSource={list.data} pagination={false}
        columns={[
          { title: 'System', render: (_, s) => <b>{s.systemId}</b> },
          { title: 'Name', dataIndex: 'name' },
          { title: 'Gitea organization', render: (_, s) => <a onClick={() => nav(`/orgs/${s.giteaOrg}`)}>{s.giteaOrg}</a> },
          { title: 'Template repository', dataIndex: 'templateRepo' },
          { title: 'DB type', render: (_, s) => s.dbKind ? <Tag>{s.dbKind}</Tag> : <Typography.Text type="secondary">No DB versioning</Typography.Text> },
          { title: 'Status', width: 90, render: (_, s) => <Tag color={s.status === 'ACTIVE' ? 'green' : undefined}>{s.status === 'ACTIVE' ? 'Active' : 'Inactive'}</Tag> },
          { title: '', width: 90, render: (_, s) => <Button size="small" onClick={() => { form.setFieldsValue(s); setEdit(s); }}>Edit</Button> },
        ]} />
      <Modal open={edit !== null} title={isNew ? 'New target system' : 'Edit target system'} onCancel={() => setEdit(null)} onOk={() => form.submit()}
        confirmLoading={create.isPending || update.isPending}>
        <Form form={form} layout="vertical" onFinish={(v) => (isNew ? create : update).mutate(v)} initialValues={{ status: 'ACTIVE' }}>
          <Form.Item name="systemId" label="System ID (cannot be changed)" rules={[{ required: true, pattern: /^[a-z][a-z0-9_-]{1,29}$/, message: '2–30 characters, starting with a lowercase letter' }]}>
            <Input disabled={!isNew} placeholder="e.g. myapp" />
          </Form.Item>
          <Form.Item name="name" label="Name" rules={[{ required: true }]}><Input placeholder="e.g. My application" /></Form.Item>
          <Form.Item name="giteaOrg" label="Gitea organization (created if missing; defaults to the system ID)" extra="An existing organization is linked as is; only missing default teams are created.">
            <Input disabled={!isNew} placeholder="e.g. myapp" />
          </Form.Item>
          <Form.Item name="templateRepo" label="Template repository (defaults to <organization>-template)"><Input placeholder="e.g. myapp-template" /></Form.Item>
          <Form.Item name="dbKind" label="Target DB type" extra="Leave empty to skip DB versioning (schemas and DB pipelines).">
            <Select allowClear options={DB_KINDS} placeholder="Select" />
          </Form.Item>
          {!isNew && <Form.Item name="status" label="Status"><Select options={[{ value: 'ACTIVE', label: 'Active' }, { value: 'INACTIVE', label: 'Inactive' }]} /></Form.Item>}
        </Form>
      </Modal>
    </Space>
  );
}
