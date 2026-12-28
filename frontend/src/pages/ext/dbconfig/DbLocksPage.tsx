import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Card, Form, Input, Popconfirm, Select, Space, Table, Typography } from 'antd';
import { api, del, post } from '../../../api/client';
import { isPortalAdmin, useSession } from '../../../store/session';
import { fmtTime } from '../../../util/format';
import ColumnChangeCard from './ColumnChangeCard';
import DataLoadCard from './DataLoadCard';

interface Lock { systemId: string; objectKey: string; holder: string; branch: string; lockedAt: string }
interface SystemView { systemId: string; name: string; giteaOrg: string; extensions: string[] }

const TYPES = ['procedure', 'function', 'package', 'package_body', 'trigger', 'view', 'table', 'index', 'sequence', 'synonym', 'type'];

/** 확장 DB 형상: 작업 선점(DB 3단계 4.1). 새로 만들 오브젝트도 이름을 선점해 둔다. */
export default function DbLocksPage() {
  const { systemId, user } = useSession();
  const { message } = App.useApp();
  const qc = useQueryClient();
  const systems = useQuery({ queryKey: ['systems'], queryFn: () => api<SystemView[]>('/systems') });
  const sys = systems.data?.find((s) => s.systemId === systemId);
  const on = !!sys?.extensions.includes('dbconfig');
  const url = `/ext/dbconfig/${systemId}/locks`;
  const locks = useQuery({ queryKey: ['db-locks', systemId], queryFn: () => api<Lock[]>(url), enabled: on });
  const [form] = Form.useForm();

  const acquire = useMutation({
    mutationFn: (v: { schema: string; type: string; name: string; branch: string }) =>
      post<Lock>(url, { objectKey: `${v.schema}/${v.type}/${v.name}`, branch: v.branch }),
    onSuccess: (l) => { message.success(`Locked ${l.objectKey}.`); form.resetFields(['name']); qc.invalidateQueries({ queryKey: ['db-locks'] }); },
    onError: (e: Error) => message.error(e.message),
  });
  const release = useMutation({
    mutationFn: (key: string) => del(`${url}?objectKey=${encodeURIComponent(key)}`),
    onSuccess: () => { message.success('Lock released.'); qc.invalidateQueries({ queryKey: ['db-locks'] }); },
    onError: (e: Error) => message.error(e.message),
  });

  if (!systemId) return <Alert type="info" showIcon message="Choose a system at the top." />;
  if (systems.data && !on) return <Alert type="info" showIcon message={`DB configuration management is not enabled for ${sys?.name ?? systemId}.`} />;

  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Card size="small" title="Lock an object">
        <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
          Lock the objects you are going to change (including names you are about to create) first. If someone else holds the lock, you will see who and on which branch. Locks held by a branch are released automatically when its pull request is merged.
        </Typography.Paragraph>
        <Form form={form} layout="inline" initialValues={{ type: 'procedure' }} onFinish={(v) => acquire.mutate(v)}>
          <Form.Item name="schema" rules={[{ required: true }]}><Input style={{ width: 110 }} placeholder="Schema" /></Form.Item>
          <Form.Item name="type" rules={[{ required: true }]}><Select style={{ width: 150 }} options={TYPES.map((t) => ({ value: t, label: t }))} /></Form.Item>
          <Form.Item name="name" rules={[{ required: true, message: 'Enter a name' }]}><Input style={{ width: 220 }} placeholder="Object name (e.g. SR_XXX)" /></Form.Item>
          <Form.Item name="branch" rules={[{ required: true, message: 'Enter a branch' }]}><Input style={{ width: 240 }} placeholder="Working branch (e.g. feature/123-x)" /></Form.Item>
          <Button type="primary" htmlType="submit" loading={acquire.isPending}>Lock</Button>
        </Form>
      </Card>
      {sys && <ColumnChangeCard org={sys.giteaOrg} />}
      {sys && <DataLoadCard org={sys.giteaOrg} />}
      {locks.isError && <Alert type="error" message={(locks.error as Error).message} />}
      <Table<Lock>
        rowKey="objectKey"
        size="small"
        loading={locks.isLoading}
        dataSource={locks.data}
        locale={{ emptyText: 'No locked objects' }}
        columns={[
          { title: 'Object', dataIndex: 'objectKey' },
          { title: 'Locked by', dataIndex: 'holder', width: 140 },
          { title: 'Branch', dataIndex: 'branch', width: 260 },
          { title: 'Since', width: 160, render: (_, r) => fmtTime(r.lockedAt) },
          {
            title: '', width: 90,
            render: (_, r) => (r.holder === user?.giteaUsername || isPortalAdmin(user)) && (
              <Popconfirm title={r.holder === user?.giteaUsername ? 'Release this lock?' : `Release ${r.holder}'s lock as an administrator?`} onConfirm={() => release.mutate(r.objectKey)}>
                <Button size="small">Release</Button>
              </Popconfirm>
            ),
          },
        ]}
      />
    </Space>
  );
}
