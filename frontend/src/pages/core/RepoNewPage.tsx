import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, Checkbox, Divider, Form, Input, Radio, Select, Space, Typography } from 'antd';
import { useNavigate } from 'react-router-dom';
import { api, post } from '../../api/client';
import { useSession } from '../../store/session';
import { GreenButton, gh } from '../../theme';

interface Option { systemId: string; name: string; giteaOrg: string; templateRepo: string | null }
interface Created { owner: string; name: string; fromTemplate: boolean; empty: boolean }
interface Values { systemId: string; name: string; description?: string; visibility: 'private' | 'internal'; useTemplate: boolean }

/** SCM-910 새 저장소(GitHub "Create a new repository"). 만든 뒤 저장소 화면의 Quick setup 으로 최초 원본을 올린다. */
export default function RepoNewPage() {
  const nav = useNavigate();
  const { systemId } = useSession();
  const opts = useQuery({ queryKey: ['admin', 'projects', 'options'], queryFn: () => api<Option[]>('/admin/projects/options') });
  const [form] = Form.useForm<Values>();
  const chosen = Form.useWatch('systemId', form) as string | undefined;
  const sel = opts.data?.find((o) => o.systemId === chosen);
  const name = Form.useWatch('name', form) as string | undefined;
  const create = useMutation({
    mutationFn: (v: Values) =>
      post<Created>('/admin/projects', { systemId: v.systemId, name: v.name, description: v.description, isPrivate: v.visibility === 'private', useTemplate: v.useTemplate }),
    onSuccess: (r) => nav(`/repos/${r.owner}/${r.name}${r.empty ? '' : '?tab=settings'}`),
  });

  if (opts.isError) return <Alert type="error" message={(opts.error as Error).message} />;
  return (
    <div style={{ maxWidth: 720, margin: '0 auto' }}>
      <Typography.Title level={3} style={{ marginBottom: 4 }}>Create a new repository</Typography.Title>
      <Typography.Text type="secondary">
        A repository contains all project files, including the revision history. If your source already lives elsewhere, add it after creating the repository with <b>git push</b> or <b>Upload files</b>.
      </Typography.Text>
      <Divider />
      {create.isError && <Alert type="error" message={(create.error as Error).message} style={{ marginBottom: 16 }} />}
      <Form form={form} layout="vertical" requiredMark={false} disabled={opts.isLoading}
        initialValues={{ systemId: systemId ?? undefined, visibility: 'private', useTemplate: false }}
        onFinish={(v) => create.mutate(v)}>
        <Space align="start" size={8}>
          <Form.Item name="systemId" label="Owner (system)" rules={[{ required: true, message: 'Choose a system' }]}>
            <Select style={{ width: 220 }} loading={opts.isLoading}
              options={(opts.data ?? []).map((o) => ({ value: o.systemId, label: `${o.giteaOrg} — ${o.name}` }))} />
          </Form.Item>
          <div style={{ paddingTop: 34, fontSize: 18, color: gh.muted }}>/</div>
          <Form.Item name="name" label="Repository name"
            rules={[{ required: true, message: 'Enter a name' }, { pattern: /^[a-z0-9][a-z0-9._-]{0,99}$/, message: 'Use lowercase letters, digits, . _ - only' }]}>
            <Input style={{ width: 300 }} placeholder="e.g. my-app" />
          </Form.Item>
        </Space>
        {sel && name && <Typography.Paragraph type="secondary" style={{ marginTop: -8 }}>Your new repository will be created as <b>{sel.giteaOrg}/{name}</b></Typography.Paragraph>}
        <Form.Item name="description" label={<span>Description <Typography.Text type="secondary">(optional)</Typography.Text></span>}>
          <Input maxLength={255} />
        </Form.Item>
        <Divider />
        <Form.Item name="visibility" label="Visibility">
          <Radio.Group>
            <Space direction="vertical">
              <Radio value="private"><b>Private</b> — Only the system team and people you grant access can see this repository.</Radio>
              <Radio value="internal"><b>Internal</b> — Everyone signed in to assetGit can see this repository (writing requires permission).</Radio>
            </Space>
          </Radio.Group>
        </Form.Item>
        <Divider />
        <Typography.Text strong>Initialize this repository</Typography.Text>
        <Form.Item name="useTemplate" valuePropName="checked" style={{ marginTop: 8 }}
          extra={sel?.templateRepo
            ? `Copies the workflows, CODEOWNERS, db/ folder and dev/main protection rules from ${sel.giteaOrg}/${sel.templateRepo}. Your source is then added through a pull request.`
            : 'This system has no template repository.'}>
          <Checkbox disabled={!sel?.templateRepo}>Start with a template {sel?.templateRepo && <Typography.Text code>{sel.templateRepo}</Typography.Text>}</Checkbox>
        </Form.Item>
        <Alert type="info" showIcon style={{ marginBottom: 16 }}
          message="If you create an empty repository"
          description="1. Push the initial source to main (git push or Upload files). 2. Click 'Finish initial setup' on the Settings tab to create dev, make dev the default branch, and apply the dev/main protection rules." />
        <Divider />
        <div style={{ textAlign: 'right' }}>
          <GreenButton htmlType="submit" loading={create.isPending}>Create repository</GreenButton>
        </div>
      </Form>
    </div>
  );
}
