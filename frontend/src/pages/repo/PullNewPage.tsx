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
    onSuccess: (pr) => { message.success(`PR #${pr.number}을 만들었습니다.`); nav(`/repos/${owner}/${repo}/pulls/${pr.number}`); },
  });

  if (!branches.data || !info.data) return <Card loading />;
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Link to={`${base}?tab=pulls`}>← {owner}/{repo} PR 목록</Link>
      <Card title="PR 만들기" style={{ maxWidth: 800 }}>
        {create.isError && <Alert type="error" message={(create.error as Error).message} style={{ marginBottom: 16 }} />}
        <Form layout="vertical" initialValues={{ base: sp.get('base') ?? defaultBase, head: sp.get('head') ?? undefined, title: sp.get('title') ?? undefined }} onFinish={(v) => create.mutate(v)}>
          <Space>
            <Form.Item name="base" label="기준 브랜치(여기로 병합)" rules={[{ required: true }]}>
              <Select style={{ width: 240 }} options={names.map((n) => ({ value: n, label: n }))} />
            </Form.Item>
            <Form.Item name="head" label="작업 브랜치" rules={[{ required: true, message: '작업 브랜치를 고르세요' }]}>
              <Select style={{ width: 280 }} showSearch options={names.filter((n) => n !== 'main' && n !== 'dev').map((n) => ({ value: n, label: n }))} />
            </Form.Item>
          </Space>
          <Form.Item name="title" label="제목" rules={[{ required: true, message: '제목을 넣으세요' }, { max: 255 }]}>
            <Input placeholder="예: [SR-123] 정산 비고 열 추가" />
          </Form.Item>
          <Form.Item name="body" label="설명">
            <Input.TextArea rows={8} placeholder="무엇을 왜 바꿨는지, 시험한 방법, DB 변경이 있으면 작업 스키마에 적용했는지" />
          </Form.Item>
          <Button type="primary" htmlType="submit" loading={create.isPending}>만들기</Button>
        </Form>
      </Card>
    </Space>
  );
}
