import { useQuery } from '@tanstack/react-query';
import { Alert, App, Button, Checkbox, Divider, Input, Progress, Radio, Result, Space, Table, Typography, Upload } from 'antd';
import type { RcFile } from 'antd/es/upload';
import { useMemo, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, uploadForm } from '../../api/client';
import { useSession } from '../../store/session';
import { Box, GreenButton, gh } from '../../theme';
import { Page, fmtBytes } from '../../util/format';

interface Repo { empty: boolean; default_branch: string; full_name: string }
interface Branch { name: string; protected: boolean }
interface UploadResult { branch: string; createdBranch: boolean; initialCommit: boolean; files: number; unchanged: number; commits: string[]; warnings: string[]; zipSha256: string | null }
interface Picked { file: RcFile; path: string }

const stamp = () => new Date().toISOString().slice(0, 16).replace(/[-:T]/g, '');

/** SCM-111 파일 올리기(GitHub "Upload files"). 빈 저장소면 최초 원본으로 기본 브랜치에 커밋. */
export default function UploadPage() {
  const { owner = '', repo = '' } = useParams();
  const [sp] = useSearchParams();
  const base = `/repos/${owner}/${repo}`;
  const nav = useNavigate();
  const { message } = App.useApp();
  const me = useSession((s) => s.user?.giteaUsername ?? 'me');
  const info = useQuery({ queryKey: ['repo', owner, repo], queryFn: () => api<Repo>(base) });
  const branches = useQuery({ queryKey: ['branches', owner, repo], queryFn: () => api<Page<Branch>>(`${base}/branches`), enabled: info.data?.empty === false });

  const [picked, setPicked] = useState<Picked[]>([]);
  const [dir, setDir] = useState(sp.get('path') ?? '');
  const [extractZip, setExtractZip] = useState(true);
  const [stripTop, setStripTop] = useState(true);
  const [msg, setMsg] = useState('');
  const [desc, setDesc] = useState('');
  const [mode, setMode] = useState<'direct' | 'branch' | null>(null);
  const [newBranch, setNewBranch] = useState(`feature/upload-${stamp()}`);
  const [progress, setProgress] = useState<number | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [done, setDone] = useState<UploadResult | null>(null);

  const empty = info.data?.empty === true;
  const branch = sp.get('ref') ?? (empty ? info.data?.default_branch : branches.data?.items.some((b) => b.name === 'dev') ? 'dev' : info.data?.default_branch) ?? '';
  const isProtected = !!branches.data?.items.find((b) => b.name === branch)?.protected;
  const effectiveMode = empty ? 'direct' : mode ?? (isProtected ? 'branch' : 'direct');
  const total = useMemo(() => picked.reduce((n, p) => n + p.file.size, 0), [picked]);
  const singleZip = picked.length === 1 && picked[0].file.name.toLowerCase().endsWith('.zip');

  const add = (file: RcFile) => {
    const path = (file as RcFile & { webkitRelativePath?: string }).webkitRelativePath || file.name;
    setPicked((cur) => (cur.some((p) => p.path === path) ? cur : [...cur, { file, path }]));
    return false; // 바로 보내지 않고 모아 둔다
  };

  const submit = async () => {
    setErr(null);
    const form = new FormData();
    picked.forEach((p) => { form.append('files', p.file, p.file.name); form.append('paths', p.path); });
    if (!empty) form.append('branch', branch);
    if (effectiveMode === 'branch') form.append('newBranch', newBranch.trim());
    form.append('message', msg || (empty ? 'Initial upload' : `Add ${picked.length} files via upload`));
    if (desc) form.append('description', desc);
    if (dir) form.append('dir', dir);
    form.append('extractZip', String(singleZip && extractZip));
    form.append('stripTop', String(stripTop));
    setProgress(0);
    try {
      const r = await uploadForm<UploadResult>(`${base}/upload`, form, setProgress);
      setDone(r);
      message.success(r.files ? `Committed ${r.files} files.` : 'No files changed.');
    } catch (e) {
      setErr((e as Error).message);
    } finally {
      setProgress(null);
    }
  };

  if (info.isError) return <Alert type="error" message={(info.error as Error).message} />;
  if (done) {
    const pr = `${base}/pulls/new?head=${encodeURIComponent(done.branch)}&title=${encodeURIComponent(msg || 'Add files via upload')}`;
    return (
      <Result status="success" title={done.initialCommit ? 'Initial files uploaded' : done.files ? 'Files uploaded' : 'No files changed'}
        subTitle={`${done.branch} · ${done.commits.length} commits · ${done.files} files${done.unchanged ? ` · ${done.unchanged} unchanged files skipped` : ''}${done.zipSha256 ? ` · zip SHA-256 ${done.zipSha256.slice(0, 16)}…` : ''}`}
        extra={[
          done.createdBranch && <GreenButton key="pr" onClick={() => nav(pr)}>Create pull request</GreenButton>,
          done.initialCommit && <GreenButton key="setup" onClick={() => nav(`${base}?tab=settings`)}>Finish initial setup</GreenButton>,
          <Button key="code" onClick={() => nav(`${base}?ref=${encodeURIComponent(done.branch)}`)}>View code</Button>,
        ]}>
        {done.warnings.length > 0 && <Alert type="warning" showIcon message="Notice" description={<ul style={{ margin: 0, paddingLeft: 18 }}>{done.warnings.map((w) => <li key={w}>{w}</li>)}</ul>} />}
      </Result>
    );
  }

  return (
    <Space direction="vertical" size="large" style={{ width: '100%', maxWidth: 1000 }}>
      <Space size={4} style={{ fontSize: 18 }}>
        <Link to={base}>{owner}/{repo}</Link>
        <span style={{ color: gh.muted }}>/</span>
        <Input size="small" placeholder="Folder (blank = root)" value={dir} onChange={(e) => setDir(e.target.value.replace(/^\/+/, ''))} style={{ width: 260, fontFamily: gh.mono }} />
        <span style={{ color: gh.muted }}>/</span>
      </Space>
      {empty && <Alert type="info" showIcon message={`This repository is empty. The uploaded files become the first commit (initial upload) on the ${info.data?.default_branch} branch.`} />}

      <Upload.Dragger multiple beforeUpload={add} showUploadList={false} style={{ padding: 24 }}>
        <Typography.Title level={5} style={{ margin: 0 }}>Drag files here to add them to your repository, or click to choose files</Typography.Title>
        <Typography.Text type="secondary">Upload a single zip and the server extracts and commits it (limit 2 GB, 50 MB per file).</Typography.Text>
      </Upload.Dragger>
      <Upload directory beforeUpload={add} showUploadList={false}>
        <Button>Choose a folder</Button>
      </Upload>

      {picked.length > 0 && (
        <Box title={`${picked.length} files · ${fmtBytes(total)}`} extra={<Button size="small" onClick={() => setPicked([])}>Remove all</Button>}>
          {singleZip && (
            <Space direction="vertical" style={{ marginBottom: 12 }}>
              <Checkbox checked={extractZip} onChange={(e) => setExtractZip(e.target.checked)}>Extract the zip and upload the files inside</Checkbox>
              {extractZip && <Checkbox checked={stripTop} onChange={(e) => setStripTop(e.target.checked)}>Strip the top-level folder if the archive has only one</Checkbox>}
            </Space>
          )}
          {!singleZip && picked.some((p) => p.path.includes('/')) && (
            <Checkbox checked={stripTop} onChange={(e) => setStripTop(e.target.checked)} style={{ marginBottom: 12 }}>Upload only the files inside the chosen folder, without the folder name</Checkbox>
          )}
          <Table<Picked> rowKey="path" size="small" showHeader={false} dataSource={picked.slice(0, 200)} pagination={false}
            footer={picked.length > 200 ? () => `…and ${picked.length - 200} more` : undefined}
            columns={[
              { render: (_, p) => <Typography.Text style={{ fontFamily: gh.mono, fontSize: 12 }}>{p.path}</Typography.Text> },
              { width: 100, align: 'right', render: (_, p) => fmtBytes(p.file.size) },
              { width: 60, render: (_, p) => <a onClick={() => setPicked((c) => c.filter((x) => x.path !== p.path))}>Remove</a> },
            ]} />
        </Box>
      )}

      <Box title="Commit changes">
        <Space direction="vertical" style={{ width: '100%' }}>
          <Input value={msg} onChange={(e) => setMsg(e.target.value)} placeholder={empty ? 'Initial upload' : `Add ${picked.length || ''} files via upload`} />
          <Input.TextArea value={desc} onChange={(e) => setDesc(e.target.value)} rows={3} placeholder={empty ? 'Source, as-of date, etc. (e.g. production release 2026-12-20, PB final)' : 'Add an optional extended description...'} />
          <Divider style={{ margin: '8px 0' }} />
          {empty ? (
            <Typography.Text>The initial upload is committed directly to <Typography.Text code>{branch}</Typography.Text>.</Typography.Text>
          ) : (
            <Radio.Group value={effectiveMode} onChange={(e) => setMode(e.target.value)}>
              <Space direction="vertical">
                <Radio value="direct" disabled={isProtected}>
                  Commit directly to the <Typography.Text code>{branch}</Typography.Text> branch
                  {isProtected && <Typography.Text type="secondary"> — this branch is protected, so you cannot commit directly</Typography.Text>}
                </Radio>
                <Radio value="branch">Create a <b>new branch</b> for this commit and start a pull request</Radio>
              </Space>
            </Radio.Group>
          )}
          {effectiveMode === 'branch' && !empty && (
            <Input value={newBranch} onChange={(e) => setNewBranch(e.target.value)} style={{ width: 360, fontFamily: gh.mono }} addonBefore={`${branch} →`} />
          )}
          {err && <Alert type="error" showIcon message={err} />}
          {progress !== null && <Progress percent={progress} status="active" format={(p) => (p === 100 ? 'Committing on the server…' : `${p}%`)} />}
          <Space>
            <GreenButton disabled={!picked.length || !branch || progress !== null} loading={progress !== null} onClick={submit}>Commit changes</GreenButton>
            <Button onClick={() => nav(base)}>Cancel</Button>
            <Typography.Text type="secondary">The commit will be authored as {me}.</Typography.Text>
          </Space>
        </Space>
      </Box>
    </Space>
  );
}
