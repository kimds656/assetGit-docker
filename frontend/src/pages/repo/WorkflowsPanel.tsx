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
    onSuccess: () => { setRun(null); message.success('Workflow run requested. See the runs below.'); qc.invalidateQueries({ queryKey: ['runs'] }); },
    onError: (e: Error) => message.error(e.message),
  });
  if (!wf.data?.items.length && !wf.isLoading) return null;
  return (
    <Box title="Workflows" style={{ marginBottom: 16 }}>
      <Table<Workflow> rowKey="id" size="small" loading={wf.isLoading} dataSource={wf.data?.items} pagination={false}
        columns={[
          { title: 'Name', render: (_, w) => w.name || w.path },
          { title: 'File', dataIndex: 'path' },
          { title: 'State', width: 90, render: (_, w) => (w.state === 'active' ? <Tag color="green">Active</Tag> : <Tag>Disabled</Tag>) },
          ...(canWrite ? [{ title: '', width: 230, render: (_: unknown, w: Workflow) => (
            <Space>
              <Button size="small" disabled={w.state !== 'active'} onClick={() => { form.setFieldsValue({ ref: defaultBranch, inputs: '' }); setRun(w); }}>Run workflow</Button>
              <Button size="small" onClick={() => toggle.mutate(w)}>{w.state === 'active' ? 'Disable' : 'Enable'}</Button>
            </Space>) }] : []),
        ]} />
      <Modal open={!!run} title={`Run workflow: ${run?.name ?? ''}`} onCancel={() => setRun(null)} onOk={() => form.submit()} confirmLoading={dispatch.isPending}>
        <p style={{ color: '#59636e' }}>This workflow needs an on: workflow_dispatch trigger.</p>
        <Form form={form} layout="vertical" onFinish={dispatch.mutate}>
          <Form.Item name="ref" label="Use workflow from" rules={[{ required: true }]}><Select showSearch options={branches.map((b) => ({ value: b, label: b }))} /></Form.Item>
          <Form.Item name="inputs" label="Inputs (one name=value per line)"><Input.TextArea rows={4} placeholder={'target=dev\ndry_run=true'} /></Form.Item>
        </Form>
      </Modal>
    </Box>
  );
}
