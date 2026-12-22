import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Checkbox, Form, Input, List, Modal, Popconfirm, Radio, Select, Space, Table, Tag, Typography, Upload } from 'antd';
import { useState } from 'react';
import { enc, g, useGList } from '../../api/gitea';
import Markdown from '../../components/Markdown';
import { Box, GreenButton, Label, gh } from '../../theme';
import { ago, fmtBytes, shortSha } from '../../util/format';

interface Asset { id: number; name: string; size: number; download_count: number; browser_download_url: string }
interface Release { id: number; tag_name: string; target_commitish: string; name: string; body: string; draft: boolean; prerelease: boolean; created_at: string; published_at?: string; author: { login: string }; assets: Asset[] }
interface GTag { name: string; message?: string; commit: { sha: string; created?: string } }

/** 릴리스·태그(GitHub Releases / Tags). */
export default function ReleasesTab({ owner, repo, canWrite, branches }: { owner: string; repo: string; canWrite: boolean; branches: string[] }) {
  const [view, setView] = useState<'releases' | 'tags'>('releases');
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Radio.Group value={view} onChange={(e) => setView(e.target.value)} optionType="button" options={[{ value: 'releases', label: '릴리스' }, { value: 'tags', label: '태그' }]} />
      {view === 'releases' ? <Releases owner={owner} repo={repo} canWrite={canWrite} branches={branches} /> : <Tags owner={owner} repo={repo} canWrite={canWrite} branches={branches} />}
    </Space>
  );
}

function Releases({ owner, repo, canWrite, branches }: { owner: string; repo: string; canWrite: boolean; branches: string[] }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}/releases`;
  const [page, setPage] = useState(1);
  const rel = useGList<Release>(`${base}?page=${page}&limit=10`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [edit, setEdit] = useState<Partial<Release> | null>(null);
  const [form] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['gl'] });
  const err = (e: Error) => message.error(e.message);
  const save = useMutation({
    mutationFn: (v: Partial<Release>) => (edit?.id ? g.patch(`${base}/${edit.id}`, v) : g.post(base, v)),
    onSuccess: () => { setEdit(null); refresh(); message.success('저장했습니다'); },
    onError: err,
  });
  const remove = useMutation({ mutationFn: (id: number) => g.del(`${base}/${id}`), onSuccess: refresh, onError: err });
  const delAsset = useMutation({ mutationFn: ({ r, a }: { r: number; a: number }) => g.del(`${base}/${r}/assets/${a}`), onSuccess: refresh, onError: err });
  const upload = async (r: Release, file: File) => {
    const f = new FormData();
    f.append('attachment', file);
    try {
      await g.form(`${base}/${r.id}/assets?name=${enc(file.name)}`, f);
      message.success(`${file.name} 올림`);
      refresh();
    } catch (e) { err(e as Error); }
  };
  return (
    <>
      {canWrite && <GreenButton onClick={() => { form.resetFields(); form.setFieldsValue({ target_commitish: branches.includes('main') ? 'main' : branches[0] }); setEdit({}); }}>새 릴리스</GreenButton>}
      {rel.isError && <Alert type="error" message={(rel.error as Error).message} />}
      <List
        loading={rel.isLoading}
        dataSource={rel.data?.items}
        locale={{ emptyText: '릴리스가 없습니다' }}
        pagination={{ current: page, pageSize: 10, total: rel.data?.total, onChange: setPage }}
        renderItem={(r) => (
          <Box style={{ marginTop: 12 }}
            title={<Space>{r.name || r.tag_name}<Tag>{r.tag_name}</Tag>{r.draft && <Label color={gh.attention}>초안</Label>}{r.prerelease && <Label color={gh.attention}>시험판</Label>}</Space>}
            extra={canWrite && (
              <Space>
                <Upload showUploadList={false} beforeUpload={(f) => { upload(r, f); return false; }}><Button size="small">첨부 올리기</Button></Upload>
                <Button size="small" onClick={() => { form.setFieldsValue(r); setEdit(r); }}>고치기</Button>
                <Popconfirm title="릴리스를 지울까요? (태그는 남습니다)" onConfirm={() => remove.mutate(r.id)}><Button size="small" danger>지우기</Button></Popconfirm>
              </Space>
            )}>
            <Typography.Text type="secondary">{r.author.login} · {ago(r.published_at ?? r.created_at)} · 대상 {r.target_commitish}</Typography.Text>
            <div style={{ margin: '12px 0' }}><Markdown text={r.body} context={`${owner}/${repo}`} /></div>
            <Typography.Text strong>첨부 {r.assets.length}</Typography.Text>
            {r.assets.map((a) => (
              <div key={a.id} style={{ display: 'flex', gap: 12, padding: '4px 0', borderTop: `1px solid ${gh.border}` }}>
                <span style={{ flex: 1 }}>{a.name}</span>
                <span style={{ color: gh.muted }}>{fmtBytes(a.size)} · 내려받기 {a.download_count}</span>
                {canWrite && <a onClick={() => delAsset.mutate({ r: r.id, a: a.id })} style={{ color: gh.danger }}>지우기</a>}
              </div>
            ))}
            <div style={{ color: gh.muted, fontSize: 12, marginTop: 4 }}>소스: {r.tag_name}.zip · {r.tag_name}.tar.gz (Gitea 에서 내려받기)</div>
          </Box>
        )}
      />
      <Modal width={720} open={!!edit} title={edit?.id ? '릴리스 고치기' : '새 릴리스'} onCancel={() => setEdit(null)} onOk={() => form.submit()} confirmLoading={save.isPending}>
        <Form form={form} layout="vertical" onFinish={save.mutate}>
          <Form.Item name="tag_name" label="태그(없으면 새로 만듭니다)" rules={[{ required: true, pattern: /^[A-Za-z0-9._\-/]+$/, message: '예: v1.2.0' }]}><Input placeholder="v1.0.0" disabled={!!edit?.id} /></Form.Item>
          <Form.Item name="target_commitish" label="대상 브랜치(새 태그일 때)"><Select options={branches.map((b) => ({ value: b, label: b }))} disabled={!!edit?.id} /></Form.Item>
          <Form.Item name="name" label="제목"><Input /></Form.Item>
          <Form.Item name="body" label="내용(마크다운)"><Input.TextArea rows={8} /></Form.Item>
          <Space>
            <Form.Item name="draft" valuePropName="checked" noStyle><Checkbox>초안</Checkbox></Form.Item>
            <Form.Item name="prerelease" valuePropName="checked" noStyle><Checkbox>시험판</Checkbox></Form.Item>
          </Space>
        </Form>
      </Modal>
    </>
  );
}

function Tags({ owner, repo, canWrite, branches }: { owner: string; repo: string; canWrite: boolean; branches: string[] }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}/tags`;
  const [page, setPage] = useState(1);
  const tags = useGList<GTag>(`${base}?page=${page}&limit=30`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [open, setOpen] = useState(false);
  const [form] = Form.useForm();
  const refresh = () => qc.invalidateQueries({ queryKey: ['gl'] });
  const create = useMutation({ mutationFn: (v: unknown) => g.post(base, v), onSuccess: () => { setOpen(false); refresh(); }, onError: (e: Error) => message.error(e.message) });
  const remove = useMutation({ mutationFn: (t: string) => g.del(`${base}/${enc(t)}`), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });
  return (
    <>
      {canWrite && <GreenButton onClick={() => { form.resetFields(); setOpen(true); }}>새 태그</GreenButton>}
      <Table<GTag> rowKey="name" size="small" loading={tags.isLoading} dataSource={tags.data?.items} style={{ marginTop: 12 }}
        pagination={{ current: page, pageSize: 30, total: tags.data?.total, onChange: setPage }}
        columns={[
          { title: '태그', dataIndex: 'name', render: (v) => <Tag>{v}</Tag> },
          { title: '메시지', dataIndex: 'message' },
          { title: '커밋', width: 120, render: (_, t) => <Typography.Text code>{shortSha(t.commit.sha)}</Typography.Text> },
          ...(canWrite ? [{ title: '', width: 90, render: (_: unknown, t: GTag) => <Popconfirm title="태그를 지울까요?" onConfirm={() => remove.mutate(t.name)}><Button size="small" danger>지우기</Button></Popconfirm> }] : []),
        ]} />
      <Modal open={open} title="새 태그" onCancel={() => setOpen(false)} onOk={() => form.submit()} confirmLoading={create.isPending}>
        <Form form={form} layout="vertical" onFinish={create.mutate}>
          <Form.Item name="tag_name" label="태그" rules={[{ required: true, pattern: /^[A-Za-z0-9._\-/]+$/ }]}><Input placeholder="v1.0.0" /></Form.Item>
          <Form.Item name="target" label="대상(브랜치·커밋)" rules={[{ required: true }]}><Select showSearch options={branches.map((b) => ({ value: b, label: b }))} /></Form.Item>
          <Form.Item name="message" label="메시지(주석 태그)"><Input /></Form.Item>
        </Form>
      </Modal>
    </>
  );
}
