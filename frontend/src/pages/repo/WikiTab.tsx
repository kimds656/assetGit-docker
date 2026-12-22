import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Col, Empty, Form, Input, List, Popconfirm, Row, Space, Typography } from 'antd';
import { useState } from 'react';
import { enc, g, useG } from '../../api/gitea';
import Markdown from '../../components/Markdown';
import { Box, GreenButton, gh } from '../../theme';
import { ago } from '../../util/format';

interface PageMeta { title: string; sub_url: string; last_commit?: { author?: { name: string }; created?: string } }
interface WikiPage extends PageMeta { content_base64: string; commit_count: number }

// Gitea 위키 본문은 base64(UTF-8)로 오고 간다.
const decode = (b64: string) => new TextDecoder().decode(Uint8Array.from(atob(b64), (c) => c.charCodeAt(0)));
const encode = (s: string) => btoa(String.fromCharCode(...new TextEncoder().encode(s)));

/** 위키(GitHub Wiki): 쪽 목록·보기·고치기·새 쪽·지우기. */
export default function WikiTab({ owner, repo, canWrite }: { owner: string; repo: string; canWrite: boolean }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}/wiki`;
  const pages = useG<PageMeta[]>(`${base}/pages?limit=100`);
  const [sel, setSel] = useState<string>();
  const [mode, setMode] = useState<'view' | 'edit' | 'new'>('view');
  const current = sel ?? pages.data?.[0]?.sub_url;
  const page = useG<WikiPage>(current && mode !== 'new' ? `${base}/page/${enc(current)}` : null);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [form] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['g'] });
  const save = useMutation({
    mutationFn: (v: { title: string; content: string; message?: string }) => {
      const body = { title: v.title, content_base64: encode(v.content ?? ''), message: v.message || undefined };
      return mode === 'new' ? g.post<WikiPage>(`${base}/new`, body) : g.patch<WikiPage>(`${base}/page/${enc(current!)}`, body);
    },
    onSuccess: (p) => { setMode('view'); setSel(p?.sub_url); refresh(); message.success('저장했습니다'); },
    onError: (e: Error) => message.error(e.message),
  });
  const remove = useMutation({ mutationFn: () => g.del(`${base}/page/${enc(current!)}`), onSuccess: () => { setSel(undefined); refresh(); }, onError: (e: Error) => message.error(e.message) });

  const editing = mode !== 'view';
  return (
    <Row gutter={24}>
      <Col flex="auto" style={{ minWidth: 0 }}>
        {pages.isError && <Alert type="error" message={(pages.error as Error).message} />}
        {editing ? (
          <Form form={form} layout="vertical" onFinish={save.mutate}>
            <Form.Item name="title" label="쪽 제목" rules={[{ required: true }]}><Input /></Form.Item>
            <Form.Item name="content" label="내용(마크다운)"><Input.TextArea rows={18} style={{ fontFamily: gh.mono }} /></Form.Item>
            <Form.Item name="message" label="바꾼 이유(커밋 메시지)"><Input /></Form.Item>
            <Space><GreenButton htmlType="submit" loading={save.isPending}>저장</GreenButton><Button onClick={() => setMode('view')}>그만</Button></Space>
          </Form>
        ) : page.data ? (
          <Box title={page.data.title} extra={canWrite && (
            <Space>
              <Button size="small" onClick={() => { form.setFieldsValue({ title: page.data!.title, content: decode(page.data!.content_base64), message: '' }); setMode('edit'); }}>고치기</Button>
              <Popconfirm title="이 쪽을 지울까요?" onConfirm={() => remove.mutate()}><Button size="small" danger>지우기</Button></Popconfirm>
            </Space>
          )}>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {page.data.last_commit?.author?.name} · {ago(page.data.last_commit?.created)} · 고친 횟수 {page.data.commit_count}
            </Typography.Text>
            <div style={{ marginTop: 12 }}><Markdown text={decode(page.data.content_base64)} context={`${owner}/${repo}`} /></div>
          </Box>
        ) : (
          <Empty description={pages.isLoading ? '읽는 중' : '위키가 비어 있습니다'}>
            {canWrite && <GreenButton onClick={() => { form.setFieldsValue({ title: 'Home', content: '', message: '' }); setMode('new'); }}>첫 쪽 만들기</GreenButton>}
          </Empty>
        )}
      </Col>
      <Col flex="260px">
        <Box title={`쪽 ${pages.data?.length ?? 0}`} extra={canWrite && <Button size="small" onClick={() => { form.setFieldsValue({ title: '', content: '', message: '' }); setMode('new'); }}>새 쪽</Button>}>
          <List size="small" dataSource={pages.data ?? []} renderItem={(p) => (
            <List.Item style={{ cursor: 'pointer', fontWeight: p.sub_url === current ? 600 : 400 }} onClick={() => { setSel(p.sub_url); setMode('view'); }}>{p.title}</List.Item>
          )} />
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>복제: git clone …/{repo}.wiki.git</Typography.Text>
        </Box>
      </Col>
    </Row>
  );
}
