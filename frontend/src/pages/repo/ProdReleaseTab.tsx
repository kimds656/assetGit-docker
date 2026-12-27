import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Form, Input, Modal, Popconfirm, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { api, post } from '../../api/client';
import { Box, GreenButton } from '../../theme';
import { fmtTime, shortSha } from '../../util/format';

interface Req {
  requestId: number; repo: string; tag: string; targetSha: string; notes: string; status: string;
  requestedBy: string; requestedAt: string; decidedBy?: string; decidedAt?: string; decisionNote?: string; error?: string;
}
interface View {
  items: Req[]; me: string; canApprove: boolean; approverTeams: string[];
  main: { sha?: string | null; message?: string; author?: string; at?: string };
}

const STATUS: Record<string, { text: string; color: string }> = {
  REQUESTED: { text: '승인 대기', color: 'gold' },
  TAGGING: { text: '태그 만드는 중', color: 'blue' },
  TAGGED: { text: '승인·태그 생성', color: 'green' },
  REJECTED: { text: '반려', color: 'red' },
  CANCELLED: { text: '취소', color: 'default' },
  FAILED: { text: '태그 실패', color: 'red' },
};

/** 운영 반영 요청·승인(운영 승인 게이트). 태그 v* 는 여기서 승인된 요청으로만 생긴다. */
export default function ProdReleaseTab({ owner, repo }: { owner: string; repo: string }) {
  const base = `/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/release-requests`;
  const q = useQuery({ queryKey: ['release-requests', owner, repo], queryFn: () => api<View>(base) });
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [open, setOpen] = useState(false);
  const [decide, setDecide] = useState<{ r: Req; kind: 'approve' | 'reject' } | null>(null);
  const [form] = Form.useForm();
  const [note, setNote] = useState('');
  const refresh = () => qc.invalidateQueries({ queryKey: ['release-requests', owner, repo] });
  const create = useMutation({
    mutationFn: (v: { tag: string; notes: string }) => post<Req>(base, v),
    onSuccess: () => { setOpen(false); refresh(); message.success('요청했습니다. 다른 승인자가 승인하면 태그가 만들어지고 운영 반영이 시작됩니다.'); },
    onError: (e: Error) => message.error(e.message),
  });
  const act = useMutation({
    mutationFn: ({ id, kind, note }: { id: number; kind: string; note?: string }) => post<Req>(`/release-requests/${id}/${kind}`, kind === 'cancel' ? undefined : { note }),
    onSuccess: (_r, v) => { setDecide(null); setNote(''); refresh(); message.success(v.kind === 'approve' ? '승인했습니다. 태그를 만들었고 운영 반영 파이프라인(db-deploy-prod)이 시작됩니다.' : '처리했습니다'); },
    onError: (e: Error) => { refresh(); message.error(e.message); },
  });
  const v = q.data;
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Alert type="info" showIcon message="운영 반영은 승인으로만 시작됩니다"
        description={<>
          요청하면 지금의 <b>main 커밋이 고정</b>되고, <b>요청자가 아닌</b> {v?.approverTeams.join('·') ?? 'release·admins'} 팀원이 승인하면
          asset-cms 가 그 커밋에 태그를 만들어 운영 반영(db-deploy-prod)이 시작됩니다. 태그 v* 를 직접 만들거나 지울 수는 없습니다(태그 보호).
        </>} />
      {q.isError && <Alert type="error" message={(q.error as Error).message} />}
      <Box title="main 현재 커밋" extra={<GreenButton disabled={!v?.main.sha} onClick={() => { form.resetFields(); setOpen(true); }}>운영 반영 요청</GreenButton>}>
        {v?.main.sha
          ? <Typography.Text><Typography.Text code>{shortSha(v.main.sha)}</Typography.Text> {v.main.message} · {v.main.author} · {fmtTime(v.main.at)}</Typography.Text>
          : <Typography.Text type="secondary">{q.isLoading ? '불러오는 중' : 'main 브랜치가 없습니다'}</Typography.Text>}
      </Box>
      <Table<Req>
        rowKey="requestId" size="small" loading={q.isLoading} dataSource={v?.items} pagination={false}
        locale={{ emptyText: '운영 반영 요청이 없습니다' }}
        expandable={{ expandedRowRender: (r) => <>
          <Typography.Paragraph style={{ whiteSpace: 'pre-wrap', marginBottom: 4 }}>{r.notes}</Typography.Paragraph>
          {r.decisionNote && <div>판단 메모: {r.decisionNote}</div>}
          {r.error && <Alert type="error" message={r.error} />}
        </> }}
        columns={[
          { title: '#', dataIndex: 'requestId', width: 60 },
          { title: '태그', dataIndex: 'tag', render: (t) => <Tag>{t}</Tag> },
          { title: '대상 커밋', dataIndex: 'targetSha', render: (s) => <Typography.Text code>{shortSha(s)}</Typography.Text> },
          { title: '상태', dataIndex: 'status', render: (s) => <Tag color={STATUS[s]?.color}>{STATUS[s]?.text ?? s}</Tag> },
          { title: '요청', render: (_, r) => <>{r.requestedBy}<br /><Typography.Text type="secondary">{fmtTime(r.requestedAt)}</Typography.Text></> },
          { title: '승인·반려', render: (_, r) => r.decidedBy ? <>{r.decidedBy}<br /><Typography.Text type="secondary">{fmtTime(r.decidedAt)}</Typography.Text></> : '' },
          { title: '', render: (_, r) => r.status !== 'REQUESTED' ? null : r.requestedBy.toLowerCase() === v?.me.toLowerCase()
            ? <Popconfirm title="요청을 취소할까요?" onConfirm={() => act.mutate({ id: r.requestId, kind: 'cancel' })}><Button size="small">취소</Button></Popconfirm>
            : v?.canApprove ? <Space>
                <Button size="small" type="primary" onClick={() => setDecide({ r, kind: 'approve' })}>승인</Button>
                <Button size="small" danger onClick={() => setDecide({ r, kind: 'reject' })}>반려</Button>
              </Space> : <Typography.Text type="secondary">승인 대기</Typography.Text> },
        ]} />
      <Modal open={open} title="운영 반영 요청" okText="요청" confirmLoading={create.isPending} onCancel={() => setOpen(false)} onOk={() => form.submit()}>
        <Typography.Paragraph>대상 커밋: <Typography.Text code>{shortSha(v?.main.sha ?? '')}</Typography.Text> {v?.main.message}</Typography.Paragraph>
        <Form form={form} layout="vertical" onFinish={(x) => create.mutate(x)}>
          <Form.Item name="tag" label="태그" rules={[{ required: true, pattern: /^v[0-9A-Za-z][0-9A-Za-z._-]{0,39}$/, message: 'v 로 시작, 영문·숫자·. _ - (예: v2026.12.27-1)' }]}>
            <Input placeholder="예: v2026.12.27-1" />
          </Form.Item>
          <Form.Item name="notes" label="반영 내용(무엇이 운영에 나가는지·확인한 것)" rules={[{ required: true, message: '반영 내용을 적어 주세요' }]}>
            <Input.TextArea rows={5} maxLength={4000} />
          </Form.Item>
        </Form>
      </Modal>
      <Modal open={!!decide} title={decide?.kind === 'approve' ? `승인: ${decide?.r.tag}` : `반려: ${decide?.r.tag}`}
        okText={decide?.kind === 'approve' ? '승인하고 태그 만들기' : '반려'} okButtonProps={{ danger: decide?.kind === 'reject' }}
        confirmLoading={act.isPending} onCancel={() => setDecide(null)}
        onOk={() => decide && act.mutate({ id: decide.r.requestId, kind: decide.kind, note })}>
        {decide && <>
          <Typography.Paragraph>요청 {decide.r.requestedBy} · 대상 커밋 <Typography.Text code>{shortSha(decide.r.targetSha)}</Typography.Text></Typography.Paragraph>
          <Typography.Paragraph style={{ whiteSpace: 'pre-wrap' }}>{decide.r.notes}</Typography.Paragraph>
          {decide.kind === 'approve' && <Alert type="warning" showIcon style={{ marginBottom: 8 }} message="승인하면 곧바로 운영 DB 반영이 시작됩니다." />}
          <Input.TextArea rows={3} value={note} onChange={(e) => setNote(e.target.value)} placeholder={decide.kind === 'approve' ? '메모(선택)' : '반려 사유(필수)'} />
        </>}
      </Modal>
    </Space>
  );
}
