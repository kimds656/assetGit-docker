import { useMutation, useQueryClient } from '@tanstack/react-query';
import { App, Button, Form, Input, Modal, Select, Space, Table, Tag } from 'antd';
import { useState } from 'react';
import { enc, g, useGList } from '../../api/gitea';
import { Box } from '../../theme';

interface Workflow { id: string; name: string; path: string; state: string }

/** 워크플로(GitHub Actions 의 왼쪽 목록): 켜기·끄기·수동 실행(workflow_dispatch). */
export default function WorkflowsPanel({ owner, repo, canWrite, branches, defaultBranch }: { owner: string; repo: string; canWrite: boolean; branches: string[]; defaultBranch?: string }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}/actions/workflows`;
  const wf = useGList<Workflow>(base);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [run, setRun] = useState<Workflow | null>(null);
  const [form] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['gl'] });
  const id = (w: Workflow) => enc(w.path.split('/').pop() ?? w.id);
  const toggle = useMutation({
    mutationFn: (w: Workflow) => g.put(`${base}/${id(w)}/${w.state === 'active' ? 'disable' : 'enable'}`),
    onSuccess: refresh, onError: (e: Error) => message.error(e.message),
  });
  const dispatch = useMutation({
    mutationFn: (v: { ref: string; inputs?: string }) => {
      const inputs: Record<string, string> = {};
      (v.inputs ?? '').split('\n').forEach((l) => { const [k, ...r] = l.split('='); if (k?.trim()) inputs[k.trim()] = r.join('=').trim(); });
      return g.post(`${base}/${id(run!)}/dispatches`, { ref: v.ref, inputs });
    },
    onSuccess: () => { setRun(null); message.success('실행을 요청했습니다. 아래 실행 기록을 보세요.'); qc.invalidateQueries({ queryKey: ['runs'] }); },
    onError: (e: Error) => message.error(e.message),
  });
  if (!wf.data?.items.length && !wf.isLoading) return null;
  return (
    <Box title="워크플로" style={{ marginBottom: 16 }}>
      <Table<Workflow> rowKey="id" size="small" loading={wf.isLoading} dataSource={wf.data?.items} pagination={false}
        columns={[
          { title: '이름', render: (_, w) => w.name || w.path },
          { title: '파일', dataIndex: 'path' },
          { title: '상태', width: 90, render: (_, w) => (w.state === 'active' ? <Tag color="green">켜짐</Tag> : <Tag>꺼짐</Tag>) },
          ...(canWrite ? [{ title: '', width: 190, render: (_: unknown, w: Workflow) => (
            <Space>
              <Button size="small" disabled={w.state !== 'active'} onClick={() => { form.setFieldsValue({ ref: defaultBranch, inputs: '' }); setRun(w); }}>실행</Button>
              <Button size="small" onClick={() => toggle.mutate(w)}>{w.state === 'active' ? '끄기' : '켜기'}</Button>
            </Space>) }] : []),
        ]} />
      <Modal open={!!run} title={`수동 실행: ${run?.name ?? ''}`} onCancel={() => setRun(null)} onOk={() => form.submit()} confirmLoading={dispatch.isPending}>
        <p style={{ color: '#59636e' }}>워크플로에 on: workflow_dispatch 가 있어야 실행됩니다.</p>
        <Form form={form} layout="vertical" onFinish={dispatch.mutate}>
          <Form.Item name="ref" label="브랜치" rules={[{ required: true }]}><Select showSearch options={branches.map((b) => ({ value: b, label: b }))} /></Form.Item>
          <Form.Item name="inputs" label="입력값(한 줄에 이름=값)"><Input.TextArea rows={4} placeholder={'target=dev\ndry_run=true'} /></Form.Item>
        </Form>
      </Modal>
    </Box>
  );
}
