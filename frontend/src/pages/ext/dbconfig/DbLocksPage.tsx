import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Card, Form, Input, Popconfirm, Select, Space, Table, Typography } from 'antd';
import { api, del, post } from '../../../api/client';
import { isPortalAdmin, useSession } from '../../../store/session';
import { fmtTime } from '../../../util/format';
import ColumnChangeCard from './ColumnChangeCard';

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
    onSuccess: (l) => { message.success(`${l.objectKey} 를 선점했습니다.`); form.resetFields(['name']); qc.invalidateQueries({ queryKey: ['db-locks'] }); },
    onError: (e: Error) => message.error(e.message),
  });
  const release = useMutation({
    mutationFn: (key: string) => del(`${url}?objectKey=${encodeURIComponent(key)}`),
    onSuccess: () => { message.success('선점을 풀었습니다.'); qc.invalidateQueries({ queryKey: ['db-locks'] }); },
    onError: (e: Error) => message.error(e.message),
  });

  if (!systemId) return <Alert type="info" showIcon message="위쪽에서 시스템을 고르세요." />;
  if (systems.data && !on) return <Alert type="info" showIcon message={`${sys?.name ?? systemId} 에는 DB 형상 기능이 켜져 있지 않습니다.`} />;

  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Card size="small" title="선점하기">
        <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
          고칠 오브젝트(새로 만들 이름 포함)를 먼저 선점합니다. 다른 사람이 선점 중이면 그 사람과 브랜치가 보입니다. PR 이 병합되면 그 브랜치의 선점은 자동으로 풀립니다.
        </Typography.Paragraph>
        <Form form={form} layout="inline" initialValues={{ schema: 'ICAM', type: 'procedure' }} onFinish={(v) => acquire.mutate(v)}>
          <Form.Item name="schema" rules={[{ required: true }]}><Input style={{ width: 110 }} placeholder="스키마" /></Form.Item>
          <Form.Item name="type" rules={[{ required: true }]}><Select style={{ width: 150 }} options={TYPES.map((t) => ({ value: t, label: t }))} /></Form.Item>
          <Form.Item name="name" rules={[{ required: true, message: '이름' }]}><Input style={{ width: 220 }} placeholder="오브젝트 이름(예: SR_XXX)" /></Form.Item>
          <Form.Item name="branch" rules={[{ required: true, message: '브랜치' }]}><Input style={{ width: 240 }} placeholder="작업 브랜치(예: feature/123-x)" /></Form.Item>
          <Button type="primary" htmlType="submit" loading={acquire.isPending}>선점</Button>
        </Form>
      </Card>
      {sys && <ColumnChangeCard org={sys.giteaOrg} />}
      {locks.isError && <Alert type="error" message={(locks.error as Error).message} />}
      <Table<Lock>
        rowKey="objectKey"
        size="small"
        loading={locks.isLoading}
        dataSource={locks.data}
        locale={{ emptyText: '선점된 오브젝트가 없습니다' }}
        columns={[
          { title: '오브젝트', dataIndex: 'objectKey' },
          { title: '선점자', dataIndex: 'holder', width: 140 },
          { title: '브랜치', dataIndex: 'branch', width: 260 },
          { title: '시작', width: 160, render: (_, r) => fmtTime(r.lockedAt) },
          {
            title: '', width: 90,
            render: (_, r) => (r.holder === user?.giteaUsername || isPortalAdmin(user)) && (
              <Popconfirm title={r.holder === user?.giteaUsername ? '선점을 풀까요?' : `${r.holder} 님의 선점을 관리자로서 풀까요?`} onConfirm={() => release.mutate(r.objectKey)}>
                <Button size="small">풀기</Button>
              </Popconfirm>
            ),
          },
        ]}
      />
    </Space>
  );
}
