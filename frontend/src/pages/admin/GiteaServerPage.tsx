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
  DB: 'Saved in admin settings',
  BOOTSTRAP: 'Config file (first start) values',
  NONE: 'Not configured',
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
        ? message.success(`Connected: Gitea ${r.version}, service account ${r.serviceUser}${r.siteAdmin ? '' : ' (not a site admin — Sudo unavailable)'}`)
        : message.error(r.message),
    onError: (e: Error) => message.error(e.message),
  });
  const save = useMutation({
    mutationFn: (v: Input) => put<GiteaServer>('/admin/gitea-server', v),
    onSuccess: () => {
      message.success('Saved.');
      form.setFieldsValue({ token: '', webhookSecret: '' });
      qc.invalidateQueries({ queryKey: ['admin', 'gitea-server'] });
    },
    onError: (e: Error) => message.error(e.message),
  });

  const d = server.data;
  return (
    <Space direction="vertical" size="large" style={{ width: '100%', maxWidth: 820 }}>
      {d && !d.masterKeyReady && (
        <Alert type="error" showIcon message="Secrets cannot be saved because there is no master key. Check secrets/master_key on the server." />
      )}
      <Card title="Current status" loading={server.isLoading}>
        {d && (
          <Descriptions column={1} size="small">
            <Descriptions.Item label="Source">{SOURCE[d.source]}</Descriptions.Item>
            <Descriptions.Item label="Service account">{d.serviceUser ?? '-'}</Descriptions.Item>
            <Descriptions.Item label="Token">{d.tokenSet ? <Tag color="green">Set</Tag> : <Tag>Not set</Tag>}</Descriptions.Item>
            <Descriptions.Item label="Webhook secret">{d.webhookSecretSet ? <Tag color="green">Set</Tag> : <Tag>Using config file value</Tag>}</Descriptions.Item>
            <Descriptions.Item label="Last test">{d.lastTestResult ? `${d.lastTestResult} (${d.lastTestAt})` : '-'}</Descriptions.Item>
            <Descriptions.Item label="Updated by">{d.updatedBy ? `${d.updatedBy} (${d.updatedAt})` : '-'}</Descriptions.Item>
          </Descriptions>
        )}
      </Card>
      <Card title="Connection settings">
        <Form form={form} layout="vertical" onFinish={(v) => save.mutate(v)}>
          <Form.Item name="baseUrl" label="API URL (asset-cms server → Gitea, internal address)" rules={[{ required: true }]}
            extra="On the same Docker network: http://gitea:3000">
            <Input />
          </Form.Item>
          <Form.Item name="gitUrl" label="Clone URL (git clone from developer PCs, https)" extra="Shown by 'Copy clone URL'. e.g. https://<gitea-host>">
            <Input />
          </Form.Item>
          <Form.Item name="sshUrl" label="SSH clone URL (optional)">
            <Input />
          </Form.Item>
          <Form.Item name="token" label="Service account token" extra="Token of a Gitea site admin account. Leave empty to keep the current value.">
            <Input.Password autoComplete="new-password" placeholder={d?.tokenSet ? 'Set — enter only to change' : ''} />
          </Form.Item>
          <Form.Item name="webhookSecret" label="Webhook signing secret" extra="Must match the value set on the Gitea webhook. Leave empty to keep it unchanged.">
            <Input.Password autoComplete="new-password" placeholder={d?.webhookSecretSet ? 'Set — enter only to change' : ''} />
          </Form.Item>
          <Space>
            <Button onClick={() => form.validateFields().then((v) => test.mutate(v))} loading={test.isPending}>Test connection</Button>
            <Button type="primary" htmlType="submit" loading={save.isPending} disabled={d ? !d.masterKeyReady : true}>
              Test and save
            </Button>
          </Space>
        </Form>
      </Card>
    </Space>
  );
}
