import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { App, Button, Form, Input, Modal, Popconfirm, Select, Space, Switch, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { api, del, post, put } from '../../api/client';
import { useSession } from '../../store/session';

interface DbConn {
  connId: number;
  systemId: string;
  envCode: string;
  dbType: string;
  jdbcUrl: string;
  username: string;
  passwordSet: boolean;
  description: string | null;
  secretPrefix: string | null;
  syncTarget: string;
  enabled: boolean;
  lastTestResult: string | null;
  lastTestAt: string | null;
  lastSyncAt: string | null;
  updatedBy: string | null;
  updatedAt: string | null;
}
type Input = Omit<DbConn, 'connId' | 'passwordSet' | 'lastTestResult' | 'lastTestAt' | 'lastSyncAt' | 'updatedBy' | 'updatedAt'> & {
  password?: string;
};
interface ProbeResult { ok: boolean; message: string; product?: string; version?: string; user?: string }

/** 용도: DB_형상관리방안_3단계.md 의 계정 분리(4A.4)와 같다. */
const ENV_LABEL: Record<string, string> = {
  WORK: '공용 작업 스키마',
  CI: 'CI 스키마',
  DEV: '기준 스키마(개발 배포)',
  PROD: '운영 배포',
  ADMIN: '관리 계정(db/admin)',
  READONLY: 'asset-cms 조회용(읽기 전용)',
};
const DB_TYPES = ['TIBERO', 'ORACLE', 'POSTGRESQL', 'MYSQL', 'MSSQL', 'OTHER'];

/** SCM-970 관리 → DB 접속 정보. 비밀번호는 돌려받지 않는다(설정됨 여부만). */
export default function DbConnectionsPage() {
  const { message } = App.useApp();
  const qc = useQueryClient();
  const systemId = useSession((s) => s.systemId);
  const [editing, setEditing] = useState<DbConn | 'new' | null>(null);
  const [form] = Form.useForm<Input>();
  const syncTarget = Form.useWatch('syncTarget', form);

  const systems = useQuery({ queryKey: ['systems'], queryFn: () => api<{ systemId: string; name: string }[]>('/systems') });
  const list = useQuery({
    queryKey: ['admin', 'db-connections', systemId],
    queryFn: () => api<DbConn[]>(`/admin/db-connections${systemId ? `?systemId=${systemId}` : ''}`),
  });
  const refresh = () => qc.invalidateQueries({ queryKey: ['admin', 'db-connections'] });
  const onErr = (e: Error) => message.error(e.message);
  const showProbe = (r: ProbeResult) =>
    r.ok ? message.success(`연결 성공: ${r.product} ${r.version} / ${r.user}`) : message.error(`연결 실패: ${r.message}`);

  const save = useMutation({
    mutationFn: (v: Input) =>
      editing === 'new' || editing === null
        ? post<DbConn>('/admin/db-connections', v)
        : put<DbConn>(`/admin/db-connections/${editing.connId}`, v),
    onSuccess: () => { message.success('저장했습니다.'); setEditing(null); refresh(); },
    onError: onErr,
  });
  const testSaved = useMutation({ mutationFn: (id: number) => post<ProbeResult>(`/admin/db-connections/${id}/test`), onSuccess: (r) => { showProbe(r); refresh(); }, onError: onErr });
  const testForm = useMutation({
    mutationFn: (v: Input) =>
      post<ProbeResult>(`/admin/db-connections/test${editing && editing !== 'new' ? `?id=${editing.connId}` : ''}`, v),
    onSuccess: showProbe,
    onError: onErr,
  });
  const sync = useMutation({
    mutationFn: (id: number) => post<{ target: string; names: string[] }>(`/admin/db-connections/${id}/sync`),
    onSuccess: (r) => { message.success(`Actions 비밀값 반영(${r.target}): ${r.names.join(', ')}`); refresh(); },
    onError: onErr,
  });
  const remove = useMutation({ mutationFn: (id: number) => del(`/admin/db-connections/${id}`), onSuccess: refresh, onError: onErr });

  const open = (c: DbConn | 'new') => {
    setEditing(c);
    form.resetFields();
    form.setFieldsValue(
      c === 'new'
        ? { systemId: systemId ?? undefined, dbType: 'TIBERO', syncTarget: 'NONE', enabled: true }
        : { ...c, password: '' },
    );
  };

  return (
    <>
      <Space style={{ marginBottom: 16 }}>
        <Button type="primary" onClick={() => open('new')}>추가</Button>
        <Typography.Text type="secondary">
          비밀번호는 암호화해 저장하며 다시 보여 주지 않습니다. 파이프라인은 'Actions 비밀값 반영'으로 넣은 Gitea 비밀값만 읽습니다.
        </Typography.Text>
      </Space>
      <Table<DbConn>
        rowKey="connId"
        loading={list.isLoading}
        dataSource={list.data}
        pagination={false}
        columns={[
          { title: '시스템', dataIndex: 'systemId', width: 90 },
          { title: '용도', dataIndex: 'envCode', render: (v: string) => ENV_LABEL[v] ?? v },
          { title: 'DB', dataIndex: 'dbType', width: 110 },
          { title: 'JDBC 주소', dataIndex: 'jdbcUrl', ellipsis: true },
          { title: '계정', dataIndex: 'username', width: 120 },
          { title: '사용', dataIndex: 'enabled', width: 70, render: (v: boolean) => (v ? <Tag color="green">사용</Tag> : <Tag>중지</Tag>) },
          {
            title: '마지막 시험', dataIndex: 'lastTestResult', width: 200, ellipsis: true,
            render: (v: string | null) => (v ? <Tag color={v.startsWith('OK') ? 'green' : 'red'}>{v}</Tag> : '-'),
          },
          {
            title: 'Actions 반영', key: 'sync', width: 170,
            render: (_, r) => (r.syncTarget === 'NONE' ? '반영 안 함' : `${r.syncTarget}${r.lastSyncAt ? ' ✓' : ''}`),
          },
          {
            title: '', key: 'act', width: 260,
            render: (_, r) => (
              <Space size="small">
                <Button size="small" onClick={() => open(r)}>수정</Button>
                <Button size="small" loading={testSaved.isPending && testSaved.variables === r.connId} onClick={() => testSaved.mutate(r.connId)}>시험</Button>
                <Popconfirm
                  title={`Gitea ${r.syncTarget} 비밀값 ${r.secretPrefix}_JDBC_URL·_USER·_PASSWORD 를 덮어씁니다.`}
                  disabled={r.syncTarget === 'NONE'}
                  onConfirm={() => sync.mutate(r.connId)}
                >
                  <Button size="small" disabled={r.syncTarget === 'NONE'}>반영</Button>
                </Popconfirm>
                <Popconfirm title="삭제할까요? Gitea 에 반영한 비밀값은 지우지 않습니다." onConfirm={() => remove.mutate(r.connId)}>
                  <Button size="small" danger>삭제</Button>
                </Popconfirm>
              </Space>
            ),
          },
        ]}
      />

      <Modal
        title={editing === 'new' ? 'DB 접속 정보 추가' : 'DB 접속 정보 수정'}
        open={editing !== null}
        onCancel={() => setEditing(null)}
        width={640}
        footer={[
          <Button key="test" onClick={() => form.validateFields().then((v) => testForm.mutate(v))} loading={testForm.isPending}>연결 시험</Button>,
          <Button key="cancel" onClick={() => setEditing(null)}>취소</Button>,
          <Button key="save" type="primary" onClick={() => form.submit()} loading={save.isPending}>저장</Button>,
        ]}
      >
        <Form form={form} layout="vertical" onFinish={(v) => save.mutate(v)}>
          <Space style={{ display: 'flex' }} align="start">
            <Form.Item name="systemId" label="시스템" rules={[{ required: true }]} style={{ width: 180 }}>
              <Select disabled={editing !== 'new'} options={(systems.data ?? []).map((s) => ({ value: s.systemId, label: s.name }))} />
            </Form.Item>
            <Form.Item name="envCode" label="용도" rules={[{ required: true }]} style={{ width: 230 }}>
              <Select options={Object.entries(ENV_LABEL).map(([value, label]) => ({ value, label }))} />
            </Form.Item>
            <Form.Item name="dbType" label="DB 종류" rules={[{ required: true }]} style={{ width: 150 }}>
              <Select options={DB_TYPES.map((v) => ({ value: v, label: v }))} />
            </Form.Item>
          </Space>
          <Form.Item name="jdbcUrl" label="JDBC 주소" rules={[{ required: true }]} extra="예: jdbc:tibero:thin:@<host>:<port>:<db>. 비밀번호는 주소에 넣지 않습니다.">
            <Input />
          </Form.Item>
          <Space style={{ display: 'flex' }} align="start">
            <Form.Item name="username" label="계정" rules={[{ required: true }]} style={{ width: 260 }}>
              <Input autoComplete="off" />
            </Form.Item>
            <Form.Item
              name="password"
              label="비밀번호"
              rules={editing === 'new' ? [{ required: true }] : []}
              style={{ width: 300 }}
              extra={editing !== 'new' && editing?.passwordSet ? '설정됨 — 바꿀 때만 입력' : undefined}
            >
              <Input.Password autoComplete="new-password" />
            </Form.Item>
          </Space>
          <Form.Item name="description" label="설명">
            <Input />
          </Form.Item>
          <Space style={{ display: 'flex' }} align="start">
            <Form.Item name="syncTarget" label="Actions 비밀값 반영 대상" style={{ width: 260 }}
              extra="운영·관리 계정은 전용 저장소(REPO:…)만 가능">
              <Select
                options={[
                  { value: 'NONE', label: '반영 안 함 (asset-cms만 사용)' },
                  { value: 'ORG', label: '조직 전체 비밀값' },
                  ...(syncTarget?.startsWith('REPO:') ? [{ value: syncTarget, label: syncTarget }] : []),
                ]}
                dropdownRender={(menu) => (
                  <>
                    {menu}
                    <Input.Search
                      size="small"
                      placeholder="전용 저장소 이름 입력 후 Enter"
                      enterButton="REPO"
                      onSearch={(v) => v && form.setFieldValue('syncTarget', `REPO:${v.trim()}`)}
                      style={{ padding: 8 }}
                    />
                  </>
                )}
              />
            </Form.Item>
            <Form.Item name="secretPrefix" label="비밀값 이름 접두어" style={{ width: 200 }}
              rules={[{ pattern: /^[A-Z][A-Z0-9_]{1,40}$/, message: '영문 대문자·숫자·_' }]}
              extra="예: DB_WORK → DB_WORK_JDBC_URL">
              <Input />
            </Form.Item>
            <Form.Item name="enabled" label="사용" valuePropName="checked">
              <Switch />
            </Form.Item>
          </Space>
        </Form>
      </Modal>
    </>
  );
}
