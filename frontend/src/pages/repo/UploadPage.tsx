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
    form.append('message', msg || (empty ? '최초 원본 올리기' : `파일 올리기 ${picked.length}개`));
    if (desc) form.append('description', desc);
    if (dir) form.append('dir', dir);
    form.append('extractZip', String(singleZip && extractZip));
    form.append('stripTop', String(stripTop));
    setProgress(0);
    try {
      const r = await uploadForm<UploadResult>(`${base}/upload`, form, setProgress);
      setDone(r);
      message.success(r.files ? `${r.files}개 파일을 커밋했습니다.` : '바뀐 파일이 없습니다.');
    } catch (e) {
      setErr((e as Error).message);
    } finally {
      setProgress(null);
    }
  };

  if (info.isError) return <Alert type="error" message={(info.error as Error).message} />;
  if (done) {
    const pr = `${base}/pulls/new?head=${encodeURIComponent(done.branch)}&title=${encodeURIComponent(msg || '파일 올리기')}`;
    return (
      <Result status="success" title={done.initialCommit ? '최초 원본을 올렸습니다' : done.files ? '파일을 올렸습니다' : '바뀐 파일이 없습니다'}
        subTitle={`${done.branch} · 커밋 ${done.commits.length}개 · 파일 ${done.files}개${done.unchanged ? ` · 같은 내용이라 건너뜀 ${done.unchanged}개` : ''}${done.zipSha256 ? ` · zip SHA-256 ${done.zipSha256.slice(0, 16)}…` : ''}`}
        extra={[
          done.createdBranch && <GreenButton key="pr" onClick={() => nav(pr)}>PR 만들기</GreenButton>,
          done.initialCommit && <GreenButton key="setup" onClick={() => nav(`${base}?tab=settings`)}>초기 설정 마무리로</GreenButton>,
          <Button key="code" onClick={() => nav(`${base}?ref=${encodeURIComponent(done.branch)}`)}>코드 보기</Button>,
        ]}>
        {done.warnings.length > 0 && <Alert type="warning" showIcon message="알림" description={<ul style={{ margin: 0, paddingLeft: 18 }}>{done.warnings.map((w) => <li key={w}>{w}</li>)}</ul>} />}
      </Result>
    );
  }

  return (
    <Space direction="vertical" size="large" style={{ width: '100%', maxWidth: 1000 }}>
      <Space size={4} style={{ fontSize: 18 }}>
        <Link to={base}>{owner}/{repo}</Link>
        <span style={{ color: gh.muted }}>/</span>
        <Input size="small" placeholder="폴더(빈 칸 = 최상위)" value={dir} onChange={(e) => setDir(e.target.value.replace(/^\/+/, ''))} style={{ width: 260, fontFamily: gh.mono }} />
        <span style={{ color: gh.muted }}>/</span>
      </Space>
      {empty && <Alert type="info" showIcon message={`빈 저장소입니다. 올린 파일이 ${info.data?.default_branch} 브랜치의 첫 커밋(최초 원본)이 됩니다.`} />}

      <Upload.Dragger multiple beforeUpload={add} showUploadList={false} style={{ padding: 24 }}>
        <Typography.Title level={5} style={{ margin: 0 }}>파일을 끌어다 놓거나 눌러서 고르세요</Typography.Title>
        <Typography.Text type="secondary">zip 하나를 올리면 서버에서 풀어서 커밋합니다(한도 2GB, 파일 하나 50MB).</Typography.Text>
      </Upload.Dragger>
      <Upload directory beforeUpload={add} showUploadList={false}>
        <Button>폴더째 고르기</Button>
      </Upload>

      {picked.length > 0 && (
        <Box title={`${picked.length}개 · ${fmtBytes(total)}`} extra={<Button size="small" onClick={() => setPicked([])}>모두 빼기</Button>}>
          {singleZip && (
            <Space direction="vertical" style={{ marginBottom: 12 }}>
              <Checkbox checked={extractZip} onChange={(e) => setExtractZip(e.target.checked)}>zip 을 풀어서 안의 파일을 올리기</Checkbox>
              {extractZip && <Checkbox checked={stripTop} onChange={(e) => setStripTop(e.target.checked)}>압축 안 최상위 폴더가 하나뿐이면 벗기기</Checkbox>}
            </Space>
          )}
          {!singleZip && picked.some((p) => p.path.includes('/')) && (
            <Checkbox checked={stripTop} onChange={(e) => setStripTop(e.target.checked)} style={{ marginBottom: 12 }}>고른 폴더 이름은 빼고 그 안의 파일만 올리기</Checkbox>
          )}
          <Table<Picked> rowKey="path" size="small" showHeader={false} dataSource={picked.slice(0, 200)} pagination={false}
            footer={picked.length > 200 ? () => `…외 ${picked.length - 200}개` : undefined}
            columns={[
              { render: (_, p) => <Typography.Text style={{ fontFamily: gh.mono, fontSize: 12 }}>{p.path}</Typography.Text> },
              { width: 100, align: 'right', render: (_, p) => fmtBytes(p.file.size) },
              { width: 60, render: (_, p) => <a onClick={() => setPicked((c) => c.filter((x) => x.path !== p.path))}>빼기</a> },
            ]} />
        </Box>
      )}

      <Box title="변경 커밋">
        <Space direction="vertical" style={{ width: '100%' }}>
          <Input value={msg} onChange={(e) => setMsg(e.target.value)} placeholder={empty ? '최초 원본 올리기' : `파일 올리기 ${picked.length || ''}개`} />
          <Input.TextArea value={desc} onChange={(e) => setDesc(e.target.value)} rows={3} placeholder={empty ? '출처·기준일 등(예: 운영 반영본 2026-12-20, PB 최종본)' : '설명 (선택)'} />
          <Divider style={{ margin: '8px 0' }} />
          {empty ? (
            <Typography.Text>최초 원본으로 <Typography.Text code>{branch}</Typography.Text> 에 바로 커밋합니다.</Typography.Text>
          ) : (
            <Radio.Group value={effectiveMode} onChange={(e) => setMode(e.target.value)}>
              <Space direction="vertical">
                <Radio value="direct" disabled={isProtected}>
                  <Typography.Text code>{branch}</Typography.Text> 브랜치에 바로 커밋
                  {isProtected && <Typography.Text type="secondary"> — 보호 브랜치라 바로 커밋할 수 없습니다</Typography.Text>}
                </Radio>
                <Radio value="branch">이 커밋으로 <b>새 브랜치</b>를 만들고 PR 시작</Radio>
              </Space>
            </Radio.Group>
          )}
          {effectiveMode === 'branch' && !empty && (
            <Input value={newBranch} onChange={(e) => setNewBranch(e.target.value)} style={{ width: 360, fontFamily: gh.mono }} addonBefore={`${branch} →`} />
          )}
          {err && <Alert type="error" showIcon message={err} />}
          {progress !== null && <Progress percent={progress} status="active" format={(p) => (p === 100 ? '서버에서 커밋 중…' : `${p}%`)} />}
          <Space>
            <GreenButton disabled={!picked.length || !branch || progress !== null} loading={progress !== null} onClick={submit}>변경 커밋</GreenButton>
            <Button onClick={() => nav(base)}>취소</Button>
            <Typography.Text type="secondary">커밋은 {me} 이름으로 남습니다.</Typography.Text>
          </Space>
        </Space>
      </Box>
    </Space>
  );
}
