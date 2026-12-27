import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, App, Button, Card, Form, Input, Select, Space } from 'antd';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, post } from '../../api/client';
import { Page } from '../../util/format';

interface Branch { name: string }
interface Repo { default_branch: string }

/** SCM-220 PR 만들기. 기준 브랜치 기본값은 dev(있으면), 없으면 저장소 기본 브랜치. */
export default function PullNewPage() {
  const { owner = '', repo = '' } = useParams();
  const base = `/repos/${owner}/${repo}`;
  const nav = useNavigate();
  const [sp] = useSearchParams(); // ?head=&title= : 브랜치 화면·파일 올리기에서 넘어올 때(GitHub "Compare & pull request")
  const { message } = App.useApp();
  const info = useQuery({ queryKey: ['repo', owner, repo], queryFn: () => api<Repo>(base) });
  const branches = useQuery({ queryKey: ['branches', owner, repo], queryFn: () => api<Page<Branch>>(`${base}/branches`) });
  const names = (branches.data?.items ?? []).map((b) => b.name);
  const defaultBase = names.includes('dev') ? 'dev' : info.data?.default_branch;
  const create = useMutation({
    mutationFn: (v: { base: string; head: string; title: string; body?: string }) => post<{ number: number }>(`${base}/pulls`, v),
    onSuccess: (pr) => { message.success(`Pull request #${pr.number} created.`); nav(`/repos/${owner}/${repo}/pulls/${pr.number}`); },
  });

  if (!branches.data || !info.data) return <Card loading />;
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Link to={`${base}?tab=pulls`}>← {owner}/{repo} pull requests</Link>
      <Card title="Comparing changes" style={{ maxWidth: 800 }}>
        {create.isError && <Alert type="error" message={(create.error as Error).message} style={{ marginBottom: 16 }} />}
        <Form layout="vertical" initialValues={{ base: sp.get('base') ?? defaultBase, head: sp.get('head') ?? undefined, title: sp.get('title') ?? undefined }} onFinish={(v) => create.mutate(v)}>
          <Space>
            <Form.Item name="base" label="base: (merge into)" rules={[{ required: true }]}>
              <Select style={{ width: 240 }} options={names.map((n) => ({ value: n, label: n }))} />
            </Form.Item>
            <Form.Item name="head" label="compare:" rules={[{ required: true, message: 'Choose a branch to compare' }]}>
              <Select style={{ width: 280 }} showSearch options={names.filter((n) => n !== 'main' && n !== 'dev').map((n) => ({ value: n, label: n }))} />
            </Form.Item>
          </Space>
          <Form.Item name="title" label="Title" rules={[{ required: true, message: 'Enter a title' }, { max: 255 }]}>
            <Input placeholder="e.g. [SR-123] Add remarks column to settlement" />
          </Form.Item>
          <Form.Item name="body" label="Description">
            <Input.TextArea rows={8} placeholder="What changed and why, how you tested it, and whether DB changes were applied to the work schema" />
          </Form.Item>
          <Button type="primary" htmlType="submit" loading={create.isPending}>Create pull request</Button>
        </Form>
      </Card>
    </Space>
  );
}
