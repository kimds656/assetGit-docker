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
  const sel = opts.data?.find((o) => o.systemId === Form.useWatch('systemId', form));
  const name = Form.useWatch('name', form) as string | undefined;
  const create = useMutation({
    mutationFn: (v: Values) =>
      post<Created>('/admin/projects', { systemId: v.systemId, name: v.name, description: v.description, isPrivate: v.visibility === 'private', useTemplate: v.useTemplate }),
    onSuccess: (r) => nav(`/repos/${r.owner}/${r.name}${r.empty ? '' : '?tab=settings'}`),
  });

  if (opts.isError) return <Alert type="error" message={(opts.error as Error).message} />;
  return (
    <div style={{ maxWidth: 720, margin: '0 auto' }}>
      <Typography.Title level={3} style={{ marginBottom: 4 }}>새 저장소 만들기</Typography.Title>
      <Typography.Text type="secondary">
        저장소에는 프로젝트의 파일과 변경 이력이 모두 들어갑니다. 이미 다른 곳에 있는 원본은 만든 뒤 <b>git push</b> 또는 <b>파일 올리기</b>로 넣습니다.
      </Typography.Text>
      <Divider />
      {create.isError && <Alert type="error" message={(create.error as Error).message} style={{ marginBottom: 16 }} />}
      <Form form={form} layout="vertical" requiredMark={false} disabled={opts.isLoading}
        initialValues={{ systemId: systemId ?? undefined, visibility: 'private', useTemplate: false }}
        onFinish={(v) => create.mutate(v)}>
        <Space align="start" size={8}>
          <Form.Item name="systemId" label="소유자 (시스템)" rules={[{ required: true, message: '시스템을 고르세요' }]}>
            <Select style={{ width: 220 }} loading={opts.isLoading}
              options={(opts.data ?? []).map((o) => ({ value: o.systemId, label: `${o.giteaOrg} — ${o.name}` }))} />
          </Form.Item>
          <div style={{ paddingTop: 34, fontSize: 18, color: gh.muted }}>/</div>
          <Form.Item name="name" label="저장소 이름"
            rules={[{ required: true, message: '이름을 넣으세요' }, { pattern: /^[a-z0-9][a-z0-9._-]{0,99}$/, message: '영문 소문자·숫자·. _ - 만 씁니다' }]}>
            <Input style={{ width: 300 }} placeholder="icam-batch" />
          </Form.Item>
        </Space>
        {sel && name && <Typography.Paragraph type="secondary" style={{ marginTop: -8 }}>만들 저장소: <b>{sel.giteaOrg}/{name}</b></Typography.Paragraph>}
        <Form.Item name="description" label={<span>설명 <Typography.Text type="secondary">(선택)</Typography.Text></span>}>
          <Input maxLength={255} />
        </Form.Item>
        <Divider />
        <Form.Item name="visibility" label="공개 범위">
          <Radio.Group>
            <Space direction="vertical">
              <Radio value="private"><b>Private</b> — 시스템 팀과 권한을 받은 사람만 봅니다.</Radio>
              <Radio value="internal"><b>Internal</b> — asset-cms 로그인 사용자 모두가 봅니다(쓰기는 권한이 있어야).</Radio>
            </Space>
          </Radio.Group>
        </Form.Item>
        <Divider />
        <Typography.Text strong>초기화</Typography.Text>
        <Form.Item name="useTemplate" valuePropName="checked" style={{ marginTop: 8 }}
          extra={sel?.templateRepo
            ? `켜면 ${sel.giteaOrg}/${sel.templateRepo} 의 워크플로·CODEOWNERS·db/ 폴더와 dev·main 보호 규칙을 복사합니다. 이때 원본은 PR 로 올립니다.`
            : '이 시스템에는 템플릿 저장소가 없습니다.'}>
          <Checkbox disabled={!sel?.templateRepo}>템플릿으로 시작 {sel?.templateRepo && <Typography.Text code>{sel.templateRepo}</Typography.Text>}</Checkbox>
        </Form.Item>
        <Alert type="info" showIcon style={{ marginBottom: 16 }}
          message="빈 저장소로 만들면"
          description="① 최초 원본을 main 에 올리고(git push 또는 파일 올리기) ② 설정 탭에서 '초기 설정 마무리'를 누르면 dev 를 만들고, 기본 브랜치를 dev 로 바꾸고, dev·main 보호 규칙을 겁니다." />
        <Divider />
        <div style={{ textAlign: 'right' }}>
          <GreenButton htmlType="submit" loading={create.isPending}>저장소 만들기</GreenButton>
        </div>
      </Form>
    </div>
  );
}
