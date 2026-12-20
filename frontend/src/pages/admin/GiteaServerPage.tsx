import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Card, Descriptions, Form, Input, Space, Tag } from 'antd';
import { useEffect } from 'react';
import { api, post, put } from '../../api/client';

interface GiteaServer {
  baseUrl: string | null;
  gitUrl: string | null;
  sshUrl: string | null;
  serviceUser: string | null;
  tokenSet: boolean;
  webhookSecretSet: boolean;
  source: 'DB' | 'BOOTSTRAP' | 'NONE';
  lastTestResult: string | null;
  lastTestAt: string | null;
  updatedBy: string | null;
  updatedAt: string | null;
  masterKeyReady: boolean;
}
interface Input { baseUrl: string; gitUrl?: string; sshUrl?: string; token?: string; webhookSecret?: string }
interface TestResult { ok: boolean; message: string; version?: string; serviceUser?: string; siteAdmin?: boolean }

const SOURCE: Record<GiteaServer['source'], string> = {
  DB: '관리 화면에서 저장한 값',
  BOOTSTRAP: '설정 파일(첫 기동용) 값',
  NONE: '연동 정보 없음',
};

/** SCM-960 관리 → Gitea 서버. 토큰·웹훅 비밀값은 입력만 받고 다시 보여 주지 않는다. */
export default function GiteaServerPage() {
  const { message } = App.useApp();
  const qc = useQueryClient();
  const [form] = Form.useForm<Input>();
  const server = useQuery({ queryKey: ['admin', 'gitea-server'], queryFn: () => api<GiteaServer>('/admin/gitea-server') });

  useEffect(() => {
    if (server.data) {
      form.setFieldsValue({
        baseUrl: server.data.baseUrl ?? 'http://gitea:3000',
        gitUrl: server.data.gitUrl ?? '',
        sshUrl: server.data.sshUrl ?? '',
      });
    }
  }, [server.data, form]);

  const test = useMutation({
    mutationFn: (v: Input) => post<TestResult>('/admin/gitea-server/test', v),
    onSuccess: (r) =>
      r.ok
        ? message.success(`연결 성공: Gitea ${r.version}, 서비스 계정 ${r.serviceUser}${r.siteAdmin ? '' : ' (사이트 관리자 아님 — Sudo 불가)'}`)
        : message.error(r.message),
    onError: (e: Error) => message.error(e.message),
  });
  const save = useMutation({
    mutationFn: (v: Input) => put<GiteaServer>('/admin/gitea-server', v),
    onSuccess: () => {
      message.success('저장했습니다.');
      form.setFieldsValue({ token: '', webhookSecret: '' });
      qc.invalidateQueries({ queryKey: ['admin', 'gitea-server'] });
    },
    onError: (e: Error) => message.error(e.message),
  });

  const d = server.data;
  return (
    <Space direction="vertical" size="large" style={{ width: '100%', maxWidth: 820 }}>
      {d && !d.masterKeyReady && (
        <Alert type="error" showIcon message="마스터 키가 없어 비밀값을 저장할 수 없습니다. 서버의 secrets/master_key 를 확인하세요." />
      )}
      <Card title="지금 상태" loading={server.isLoading}>
        {d && (
          <Descriptions column={1} size="small">
            <Descriptions.Item label="쓰는 값">{SOURCE[d.source]}</Descriptions.Item>
            <Descriptions.Item label="서비스 계정">{d.serviceUser ?? '-'}</Descriptions.Item>
            <Descriptions.Item label="토큰">{d.tokenSet ? <Tag color="green">설정됨</Tag> : <Tag>없음</Tag>}</Descriptions.Item>
            <Descriptions.Item label="웹훅 비밀값">{d.webhookSecretSet ? <Tag color="green">설정됨</Tag> : <Tag>설정 파일 값 사용</Tag>}</Descriptions.Item>
            <Descriptions.Item label="마지막 시험">{d.lastTestResult ? `${d.lastTestResult} (${d.lastTestAt})` : '-'}</Descriptions.Item>
            <Descriptions.Item label="바꾼 사람">{d.updatedBy ? `${d.updatedBy} (${d.updatedAt})` : '-'}</Descriptions.Item>
          </Descriptions>
        )}
      </Card>
      <Card title="연동 정보">
        <Form form={form} layout="vertical" onFinish={(v) => save.mutate(v)}>
          <Form.Item name="baseUrl" label="API 주소 (asset-cms 서버 → Gitea, 내부 주소)" rules={[{ required: true }]}
            extra="같은 Docker 네트워크면 http://gitea:3000">
            <Input />
          </Form.Item>
          <Form.Item name="gitUrl" label="복제 주소 (개발 PC의 git clone, https)" extra="화면의 '복제 주소 복사'에 보입니다. 예: https://<gitea-host>">
            <Input />
          </Form.Item>
          <Form.Item name="sshUrl" label="SSH 복제 주소 (선택)">
            <Input />
          </Form.Item>
          <Form.Item name="token" label="서비스 계정 토큰" extra="Gitea 사이트 관리자 계정의 토큰. 비워 두면 지금 값을 그대로 씁니다.">
            <Input.Password autoComplete="new-password" placeholder={d?.tokenSet ? '설정됨 — 바꿀 때만 입력' : ''} />
          </Form.Item>
          <Form.Item name="webhookSecret" label="웹훅 서명 비밀값" extra="Gitea 웹훅에 넣은 값과 같아야 합니다. 비워 두면 바꾸지 않습니다.">
            <Input.Password autoComplete="new-password" placeholder={d?.webhookSecretSet ? '설정됨 — 바꿀 때만 입력' : ''} />
          </Form.Item>
          <Space>
            <Button onClick={() => form.validateFields().then((v) => test.mutate(v))} loading={test.isPending}>연결 시험</Button>
            <Button type="primary" htmlType="submit" loading={save.isPending} disabled={d ? !d.masterKeyReady : true}>
              시험 후 저장
            </Button>
          </Space>
        </Form>
      </Card>
    </Space>
  );
}
