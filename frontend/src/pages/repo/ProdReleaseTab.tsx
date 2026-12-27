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
  REQUESTED: { text: 'Waiting', color: 'gold' },
  TAGGING: { text: 'Tagging', color: 'blue' },
  TAGGED: { text: 'Approved', color: 'green' },
  REJECTED: { text: 'Rejected', color: 'red' },
  CANCELLED: { text: 'Cancelled', color: 'default' },
  FAILED: { text: 'Tag failed', color: 'red' },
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
    onSuccess: () => { setOpen(false); refresh(); message.success('Release requested. Another approver must approve it.'); },
    onError: (e: Error) => message.error(e.message),
  });
  const act = useMutation({
    mutationFn: ({ id, kind, note }: { id: number; kind: string; note?: string }) => post<Req>(`/release-requests/${id}/${kind}`, kind === 'cancel' ? undefined : { note }),
    onSuccess: (_r, v) => { setDecide(null); setNote(''); refresh(); message.success(v.kind === 'approve' ? 'Approved. The tag was created and db-deploy-prod is starting.' : 'Done'); },
    onError: (e: Error) => { refresh(); message.error(e.message); },
  });
  const v = q.data;
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Alert type="info" showIcon message="Production deploys start only after approval"
        description={<>
          A release pins the current <b>main</b> commit. Someone <b>other than the requester</b> in {v?.approverTeams.join(' or ') ?? 'release or admins'} must approve it;
          asset-cms then creates the tag and <b>db-deploy-prod</b> starts. <code>v*</code> tags cannot be created or deleted by hand.
        </>} />
      {q.isError && <Alert type="error" message={(q.error as Error).message} />}
      <Box title="Latest commit on main" extra={<GreenButton disabled={!v?.main.sha} onClick={() => { form.resetFields(); setOpen(true); }}>Request release</GreenButton>}>
        {v?.main.sha
          ? <Typography.Text><Typography.Text code>{shortSha(v.main.sha)}</Typography.Text> {v.main.message} · {v.main.author} · {fmtTime(v.main.at)}</Typography.Text>
          : <Typography.Text type="secondary">{q.isLoading ? 'Loading…' : 'No main branch'}</Typography.Text>}
      </Box>
      <Table<Req>
        rowKey="requestId" size="small" loading={q.isLoading} dataSource={v?.items} pagination={false}
        locale={{ emptyText: 'No releases requested yet' }}
        expandable={{ expandedRowRender: (r) => <>
          <Typography.Paragraph style={{ whiteSpace: 'pre-wrap', marginBottom: 4 }}>{r.notes}</Typography.Paragraph>
          {r.decisionNote && <div>Comment: {r.decisionNote}</div>}
          {r.error && <Alert type="error" message={r.error} />}
        </> }}
        columns={[
          { title: '#', dataIndex: 'requestId', width: 60 },
          { title: 'Tag', dataIndex: 'tag', render: (t) => <Tag>{t}</Tag> },
          { title: 'Pinned commit', dataIndex: 'targetSha', render: (s) => <Typography.Text code>{shortSha(s)}</Typography.Text> },
          { title: 'Status', dataIndex: 'status', render: (s) => <Tag color={STATUS[s]?.color}>{STATUS[s]?.text ?? s}</Tag> },
          { title: 'Requested', render: (_, r) => <>{r.requestedBy}<br /><Typography.Text type="secondary">{fmtTime(r.requestedAt)}</Typography.Text></> },
          { title: 'Decided', render: (_, r) => r.decidedBy ? <>{r.decidedBy}<br /><Typography.Text type="secondary">{fmtTime(r.decidedAt)}</Typography.Text></> : '' },
          { title: '', render: (_, r) => r.status !== 'REQUESTED' ? null : r.requestedBy.toLowerCase() === v?.me.toLowerCase()
            ? <Popconfirm title="Cancel this request?" onConfirm={() => act.mutate({ id: r.requestId, kind: 'cancel' })}><Button size="small">Cancel</Button></Popconfirm>
            : v?.canApprove ? <Space>
                <Button size="small" type="primary" onClick={() => setDecide({ r, kind: 'approve' })}>Approve</Button>
                <Button size="small" danger onClick={() => setDecide({ r, kind: 'reject' })}>Reject</Button>
              </Space> : <Typography.Text type="secondary">Waiting for approval</Typography.Text> },
        ]} />
      <Modal open={open} title="Request release" okText="Request" confirmLoading={create.isPending} onCancel={() => setOpen(false)} onOk={() => form.submit()}>
        <Typography.Paragraph>Pinned commit: <Typography.Text code>{shortSha(v?.main.sha ?? '')}</Typography.Text> {v?.main.message}</Typography.Paragraph>
        <Form form={form} layout="vertical" onFinish={(x) => create.mutate(x)}>
          <Form.Item name="tag" label="Tag" rules={[{ required: true, pattern: /^v[0-9A-Za-z][0-9A-Za-z._-]{0,39}$/, message: 'Starts with v; letters, digits, . _ - (e.g. v2026.12.27-1)' }]}>
            <Input placeholder="e.g. v2026.12.27-1" />
          </Form.Item>
          <Form.Item name="notes" label="Release notes (what goes to production, what you checked)" rules={[{ required: true, message: 'Write the release notes' }]}>
            <Input.TextArea rows={5} maxLength={4000} />
          </Form.Item>
        </Form>
      </Modal>
      <Modal open={!!decide} title={decide?.kind === 'approve' ? `Approve ${decide?.r.tag}` : `Reject ${decide?.r.tag}`}
        okText={decide?.kind === 'approve' ? 'Approve and deploy' : 'Reject'} okButtonProps={{ danger: decide?.kind === 'reject' }}
        confirmLoading={act.isPending} onCancel={() => setDecide(null)}
        onOk={() => decide && act.mutate({ id: decide.r.requestId, kind: decide.kind, note })}>
        {decide && <>
          <Typography.Paragraph>Requested by {decide.r.requestedBy} · pinned commit <Typography.Text code>{shortSha(decide.r.targetSha)}</Typography.Text></Typography.Paragraph>
          <Typography.Paragraph style={{ whiteSpace: 'pre-wrap' }}>{decide.r.notes}</Typography.Paragraph>
          {decide.kind === 'approve' && <Alert type="warning" showIcon style={{ marginBottom: 8 }} message="Approving starts the production database deploy right away." />}
          <Input.TextArea rows={3} value={note} onChange={(e) => setNote(e.target.value)} placeholder={decide.kind === 'approve' ? 'Comment (optional)' : 'Reason (required)'} />
        </>}
      </Modal>
    </Space>
  );
}
