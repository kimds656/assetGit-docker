import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Card, Empty, Form, Input, Modal, Popconfirm, Radio, Select, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { GIssue, g, useG, useGList } from '../../api/gitea';
import { GreenButton, gh } from '../../theme';
import { ago } from '../../util/format';

interface Project { id: number; title: string; description?: string; state?: string; is_closed?: boolean; created_at?: string; updated_at?: string; num_open_issues?: number; num_closed_issues?: number }
interface Column { id: number; title: string; default?: boolean; sorting?: number; color?: string }

/**
 * 프로젝트 보드(GitHub Projects): 칸반. base = /repos/{o}/{r} 또는 /orgs/{org}.
 * 이슈를 칸에 넣고 칸 사이로 옮긴다.
 */
export default function ProjectsTab({ base, repoBase, canWrite }: { base: string; repoBase?: string; canWrite: boolean }) {
  const [state, setState] = useState('open');
  const list = useGList<Project>(`${base}/projects?state=${state}&limit=50`);
  const [sel, setSel] = useState<Project | null>(null);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [form] = Form.useForm();
  const [open, setOpen] = useState(false);
  const refresh = () => qc.invalidateQueries({ queryKey: ['gl'] });
  const create = useMutation({ mutationFn: (v: unknown) => g.post(`${base}/projects`, v), onSuccess: () => { setOpen(false); refresh(); }, onError: (e: Error) => message.error(e.message) });
  const toggle = useMutation({ mutationFn: (p: Project) => g.patch(`${base}/projects/${p.id}`, { state: isClosed(p) ? 'open' : 'closed' }), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });
  const remove = useMutation({ mutationFn: (p: Project) => g.del(`${base}/projects/${p.id}`), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });

  if (sel) return <Board base={base} repoBase={repoBase} project={sel} canWrite={canWrite} onBack={() => setSel(null)} />;
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Space>
        <Radio.Group value={state} onChange={(e) => setState(e.target.value)} optionType="button" options={[{ value: 'open', label: 'Open' }, { value: 'closed', label: 'Closed' }]} />
        {canWrite && <GreenButton onClick={() => { form.resetFields(); setOpen(true); }}>New project</GreenButton>}
      </Space>
      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Table<Project> rowKey="id" size="small" loading={list.isLoading} dataSource={list.data?.items} pagination={false}
        locale={{ emptyText: 'No projects' }}
        onRow={(p) => ({ onClick: () => setSel(p), style: { cursor: 'pointer' } })}
        columns={[
          { title: 'Project', render: (_, p) => <><b>{p.title}</b><div style={{ color: gh.muted }}>{p.description}</div></> },
          { title: 'Issues', width: 120, render: (_, p) => (p.num_open_issues !== undefined ? `${p.num_open_issues} open · ${p.num_closed_issues} closed` : '') },
          { title: 'Updated', width: 120, render: (_, p) => ago(p.updated_at) },
          ...(canWrite ? [{ title: '', width: 160, render: (_: unknown, p: Project) => (
            <Space onClick={(e) => e.stopPropagation()}>
              <Button size="small" onClick={() => toggle.mutate(p)}>{isClosed(p) ? 'Reopen' : 'Close'}</Button>
              <Popconfirm title="Delete this project?" onConfirm={() => remove.mutate(p)}><Button size="small" danger>Delete</Button></Popconfirm>
            </Space>) }] : []),
        ]} />
      <Modal open={open} title="New project" onCancel={() => setOpen(false)} onOk={() => form.submit()} confirmLoading={create.isPending}>
        <Form form={form} layout="vertical" onFinish={create.mutate} initialValues={{ template_type: 'basic_kanban' }}>
          <Form.Item name="title" label="Project name" rules={[{ required: true }]}><Input /></Form.Item>
          <Form.Item name="description" label="Description"><Input.TextArea rows={3} /></Form.Item>
          <Form.Item name="template_type" label="Template">
            <Radio.Group options={[{ value: 'none', label: 'Empty board' }, { value: 'basic_kanban', label: 'Basic kanban (To do, In progress, Done)' }, { value: 'bug_triage', label: 'Bug triage' }]} />
          </Form.Item>
        </Form>
      </Modal>
    </Space>
  );
}

const isClosed = (p: Project) => p.is_closed ?? p.state === 'closed';

function Board({ base, repoBase, project, canWrite, onBack }: { base: string; repoBase?: string; project: Project; canWrite: boolean; onBack: () => void }) {
  const pb = `${base}/projects/${project.id}`;
  const cols = useG<Column[]>(`${pb}/columns`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const refresh = () => qc.invalidateQueries({ queryKey: ['g'] });
  const err = (e: Error) => message.error(e.message);
  const addCol = useMutation({ mutationFn: (title: string) => g.post(`${pb}/columns`, { title }), onSuccess: refresh, onError: err });
  const delCol = useMutation({ mutationFn: (id: number) => g.del(`${pb}/columns/${id}`), onSuccess: refresh, onError: err });
  const [name, setName] = useState('');
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Space><Button onClick={onBack}>← Projects</Button><Typography.Title level={4} style={{ margin: 0 }}>{project.title}</Typography.Title></Space>
      {cols.isError && <Alert type="error" message={(cols.error as Error).message} />}
      <div style={{ display: 'flex', gap: 12, overflowX: 'auto', paddingBottom: 8 }}>
        {(cols.data ?? []).map((c) => (
          <ColumnCard key={c.id} pb={pb} repoBase={repoBase} col={c} cols={cols.data ?? []} canWrite={canWrite} onDelete={() => delCol.mutate(c.id)} />
        ))}
        {canWrite && (
          <Card size="small" style={{ minWidth: 240, background: gh.subtle }}>
            <Space.Compact style={{ width: '100%' }}>
              <Input placeholder="New column name" value={name} onChange={(e) => setName(e.target.value)} />
              <Button disabled={!name.trim()} onClick={() => { addCol.mutate(name.trim()); setName(''); }}>Add column</Button>
            </Space.Compact>
          </Card>
        )}
        {cols.data?.length === 0 && !canWrite && <Empty description="No columns" />}
      </div>
    </Space>
  );
}

function ColumnCard({ pb, repoBase, col, cols, canWrite, onDelete }: { pb: string; repoBase?: string; col: Column; cols: Column[]; canWrite: boolean; onDelete: () => void }) {
  const issues = useG<GIssue[]>(`${pb}/columns/${col.id}/issues`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const refresh = () => qc.invalidateQueries({ queryKey: ['g'] });
  const move = useMutation({
    mutationFn: ({ issue, to }: { issue: number; to: number }) => g.post(`${pb}/issues/${issue}/move`, { column_id: to }),
    onSuccess: refresh, onError: (e: Error) => message.error(e.message),
  });
  // 이 저장소의 열린 이슈를 칸에 넣는다(저장소 보드일 때).
  const open = useGList<GIssue>(repoBase && canWrite ? `${repoBase}/issues?state=open&type=issues&limit=50` : null);
  const add = useMutation({
    mutationFn: (issueId: number) => g.post(`${pb}/columns/${col.id}/issues/${issueId}`, {}),
    onSuccess: refresh, onError: (e: Error) => message.error(e.message),
  });
  return (
    <Card size="small" style={{ minWidth: 280, maxWidth: 320, background: gh.subtle }}
      title={<Space>{col.title}<Tag>{issues.data?.length ?? 0}</Tag>{col.default && <Tag>Default</Tag>}</Space>}
      extra={canWrite && <Popconfirm title="Delete this column? (Its issues move to the default column.)" onConfirm={onDelete}><a style={{ color: gh.danger }}>Delete</a></Popconfirm>}>
      <Space direction="vertical" style={{ width: '100%' }}>
        {(issues.data ?? []).map((i) => (
          <Card key={i.id} size="small">
            <div><b>#{i.number}</b> {i.title}</div>
            {canWrite && (
              <Select size="small" style={{ width: '100%', marginTop: 6 }} value={col.id}
                onChange={(to) => move.mutate({ issue: i.id, to })}
                options={cols.map((c) => ({ value: c.id, label: `→ ${c.title}` }))} />
            )}
          </Card>
        ))}
        {repoBase && canWrite && (
          <Select size="small" style={{ width: '100%' }} placeholder="+ Add issue" value={null} showSearch optionFilterProp="label"
            onChange={(id) => id && add.mutate(id)}
            options={(open.data?.items ?? []).map((i) => ({ value: i.id, label: `#${i.number} ${i.title}` }))} />
        )}
      </Space>
    </Card>
  );
}
