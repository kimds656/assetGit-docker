import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Avatar, Breadcrumb, Button, Col, Divider, Form, Input, Row, Select, Space, Tag, Typography } from 'antd';
import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { GComment, GIssue, GLabel, GMilestone, GUser, enc, g, useG, useGList } from '../../api/gitea';
import Markdown from '../../components/Markdown';
import { Box, GreenButton, gh } from '../../theme';
import { ago, plural } from '../../util/format';
import { LabelTag } from './IssuesTab';

/** 이슈 한 건(GitHub 이슈 화면): 본문·댓글·라벨·담당자·마일스톤·닫기. n = "new" 면 새 이슈. */
export default function IssuePage() {
  const { owner = '', repo = '', n = '' } = useParams();
  if (n === 'new') return <NewIssue owner={owner} repo={repo} />;
  return <IssueView owner={owner} repo={repo} n={Number(n)} />;
}

function Crumb({ owner, repo, last }: { owner: string; repo: string; last: string }) {
  return <Breadcrumb items={[{ title: <Link to={`/repos/${owner}/${repo}`}>{owner}/{repo}</Link> }, { title: <Link to={`/repos/${owner}/${repo}?tab=issues`}>Issues</Link> }, { title: last }]} />;
}

function Meta({ owner, repo, value, onChange }: { owner: string; repo: string; value: { labels: number[]; assignees: string[]; milestone?: number }; onChange: (v: Partial<{ labels: number[]; assignees: string[]; milestone?: number | null }>) => void }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}`;
  const labels = useGList<GLabel>(`${base}/labels?limit=100`);
  const users = useG<GUser[]>(`${base}/assignees`);
  const ms = useGList<GMilestone>(`${base}/milestones?state=open&limit=100`);
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Typography.Text type="secondary">Assignees</Typography.Text>
      <Select mode="multiple" style={{ width: '100%' }} value={value.assignees} onChange={(v) => onChange({ assignees: v })}
        options={(users.data ?? []).map((u) => ({ value: u.login, label: u.full_name ? `${u.login} (${u.full_name})` : u.login }))} placeholder="None yet" />
      <Typography.Text type="secondary">Labels</Typography.Text>
      <Select mode="multiple" style={{ width: '100%' }} value={value.labels} onChange={(v) => onChange({ labels: v })}
        options={(labels.data?.items ?? []).map((l) => ({ value: l.id, label: l.name }))} placeholder="None yet" />
      <Typography.Text type="secondary">Milestone</Typography.Text>
      <Select allowClear style={{ width: '100%' }} value={value.milestone} onChange={(v) => onChange({ milestone: v ?? null })}
        options={(ms.data?.items ?? []).map((m) => ({ value: m.id, label: m.title }))} placeholder="None yet" />
    </Space>
  );
}

function NewIssue({ owner, repo }: { owner: string; repo: string }) {
  const nav = useNavigate();
  const { message } = App.useApp();
  const [meta, setMeta] = useState<{ labels: number[]; assignees: string[]; milestone?: number }>({ labels: [], assignees: [] });
  const [form] = Form.useForm();
  const create = useMutation({
    mutationFn: (v: { title: string; body?: string }) => g.post<GIssue>(`/repos/${enc(owner)}/${enc(repo)}/issues`, { ...v, ...meta }),
    onSuccess: (i) => nav(`/repos/${owner}/${repo}/issues/${i.number}`),
    onError: (e: Error) => message.error(e.message),
  });
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Crumb owner={owner} repo={repo} last="New issue" />
      <Row gutter={24}>
        <Col flex="auto">
          <Form form={form} layout="vertical" onFinish={create.mutate}>
            <Form.Item name="title" label="Title" rules={[{ required: true }]}><Input /></Form.Item>
            <Form.Item name="body" label="Description (Markdown)"><Input.TextArea rows={12} /></Form.Item>
            <GreenButton htmlType="submit" loading={create.isPending}>Submit new issue</GreenButton>
          </Form>
        </Col>
        <Col flex="280px"><Meta owner={owner} repo={repo} value={meta} onChange={(v) => setMeta({ ...meta, ...v, milestone: v.milestone === null ? undefined : (v.milestone ?? meta.milestone) })} /></Col>
      </Row>
    </Space>
  );
}

function IssueView({ owner, repo, n }: { owner: string; repo: string; n: number }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}/issues/${n}`;
  const issue = useG<GIssue>(base);
  const comments = useG<GComment[]>(`${base}/comments`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [text, setText] = useState('');
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState({ title: '', body: '' });
  const refresh = () => { qc.invalidateQueries({ queryKey: ['g', base] }); qc.invalidateQueries({ queryKey: ['g', `${base}/comments`] }); };
  const err = (e: Error) => message.error(e.message);
  const patch = useMutation({ mutationFn: (b: unknown) => g.patch(base, b), onSuccess: refresh, onError: err });
  const setLabels = useMutation({ mutationFn: (ids: number[]) => g.put(`${base}/labels`, { labels: ids }), onSuccess: refresh, onError: err });
  const comment = useMutation({ mutationFn: () => g.post(`${base}/comments`, { body: text }), onSuccess: () => { setText(''); refresh(); }, onError: err });
  const delComment = useMutation({ mutationFn: (id: number) => g.del(`/repos/${enc(owner)}/${enc(repo)}/issues/comments/${id}`), onSuccess: refresh, onError: err });
  const i = issue.data;
  if (issue.isError) return <Alert type="error" message={(issue.error as Error).message} />;
  if (!i) return null;
  const open = i.state === 'open';
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Crumb owner={owner} repo={repo} last={`#${n}`} />
      {editing ? (
        <Space.Compact style={{ width: '100%' }}>
          <Input value={draft.title} onChange={(e) => setDraft({ ...draft, title: e.target.value })} />
          <Button type="primary" onClick={() => { patch.mutate(draft); setEditing(false); }}>Save</Button>
          <Button onClick={() => setEditing(false)}>Cancel</Button>
        </Space.Compact>
      ) : (
        <Space align="baseline" wrap>
          <Typography.Title level={3} style={{ margin: 0 }}>{i.title} <span style={{ color: gh.muted, fontWeight: 300 }}>#{i.number}</span></Typography.Title>
          <Button size="small" onClick={() => { setDraft({ title: i.title, body: i.body }); setEditing(true); }}>Edit</Button>
        </Space>
      )}
      <Space>
        {open ? <Tag color="green">Open</Tag> : <Tag color="purple">Closed</Tag>}
        <Typography.Text type="secondary">{i.user.login} opened this issue {ago(i.created_at)} · {plural(i.comments, 'comment')}</Typography.Text>
      </Space>
      <Divider style={{ margin: 0 }} />
      <Row gutter={24}>
        <Col flex="auto" style={{ minWidth: 0 }}>
          <Space direction="vertical" style={{ width: '100%' }} size="middle">
            <Box title={<Space><Avatar size="small" src={i.user.avatar_url}>{i.user.login[0]}</Avatar>{i.user.login}<span style={{ color: gh.muted, fontWeight: 400 }}>{ago(i.created_at)}</span></Space>}>
              {editing ? <Input.TextArea rows={10} value={draft.body} onChange={(e) => setDraft({ ...draft, body: e.target.value })} /> : <Markdown text={i.body} context={`${owner}/${repo}`} />}
            </Box>
            {(comments.data ?? []).map((c) => (
              <Box key={c.id} title={<Space><Avatar size="small" src={c.user.avatar_url}>{c.user.login[0]}</Avatar>{c.user.login}<span style={{ color: gh.muted, fontWeight: 400 }}>{ago(c.created_at)}</span></Space>}
                extra={<Button size="small" type="text" danger onClick={() => delComment.mutate(c.id)}>Delete</Button>}>
                <Markdown text={c.body} context={`${owner}/${repo}`} />
              </Box>
            ))}
            <Box title="Add a comment">
              <Input.TextArea rows={5} value={text} onChange={(e) => setText(e.target.value)} placeholder="Leave a comment (Markdown supported)" />
              <Space style={{ marginTop: 12, justifyContent: 'flex-end', width: '100%' }}>
                <Button onClick={() => patch.mutate({ state: open ? 'closed' : 'open' })}>{open ? 'Close issue' : 'Reopen issue'}</Button>
                <GreenButton disabled={!text.trim()} loading={comment.isPending} onClick={() => comment.mutate()}>Comment</GreenButton>
              </Space>
            </Box>
          </Space>
        </Col>
        <Col flex="280px">
          <Meta owner={owner} repo={repo}
            value={{ labels: i.labels.map((l) => l.id), assignees: (i.assignees ?? []).map((a) => a.login), milestone: i.milestone?.id }}
            onChange={(v) => {
              if (v.labels) setLabels.mutate(v.labels);
              if (v.assignees) patch.mutate({ assignees: v.assignees });
              if (v.milestone !== undefined) patch.mutate({ milestone: v.milestone ?? 0 });
            }} />
          <Space wrap style={{ marginTop: 12 }}>{i.labels.map((l) => <LabelTag key={l.id} l={l} />)}</Space>
        </Col>
      </Row>
    </Space>
  );
}
