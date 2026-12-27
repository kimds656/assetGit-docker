import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Card, Checkbox, Col, Empty, Input, List, Row, Select, Space, Table, Tabs, Tag, Typography } from 'antd';
import { useState, type ReactNode } from 'react';
import { Link, useParams } from 'react-router-dom';
import { api, post } from '../../api/client';
import DiffView from '../../components/DiffView';
import { useSession } from '../../store/session';
import { Page, firstLine, fmtTime, shortSha } from '../../util/format';
import { stateTag } from './RepoPage';

interface User { login: string; full_name?: string }
interface Pull {
  number: number; title: string; body: string; state: string; merged: boolean; mergeable: boolean;
  user: User; head: { ref: string; sha: string }; base: { ref: string }; created_at: string; merged_by?: User; merged_at?: string;
}
interface Review { id: number; user: User; state: string; body: string; submitted_at: string; stale?: boolean; dismissed?: boolean }
interface Comment { id: number; user: User; body: string; created_at: string }
interface Status { context: string; state: string; description: string; target_url: string }
interface Detail { pull: Pull; reviews: Review[]; comments: Comment[]; status?: { state: string; statuses: Status[] | null } }
interface PrFile { filename: string; status: string; additions: number; deletions: number }
interface Commit { sha: string; commit: { message: string; author: { name: string; date: string } }; author?: User }
interface Finding { level: 'ERROR' | 'WARN' | 'INFO'; message: string }
interface DbItem { path: string; status: string; kind: string; objectKey?: string; lockHolder?: string; lockBranch?: string; findings: Finding[] }
interface DbResult { enabled: boolean; systemId?: string; result?: { items: DbItem[]; dbaApproval: boolean; dbApproval: boolean; errors: number; warnings: number } }

const reviewLabel: Record<string, [string, string]> = {
  APPROVED: ['Approved', 'green'],
  REQUEST_CHANGES: ['Changes requested', 'red'],
  COMMENT: ['Commented', 'default'],
  PENDING: ['Pending', 'default'],
};
const kindLabel: Record<string, string> = { OBJECT: 'Object', CHANGE: 'Change script', ADMIN: 'Admin task', SEED: 'Seed data', META: 'Generated', OTHER: 'Other' };
const levelColor = { ERROR: 'red', WARN: 'orange', INFO: 'blue' } as const;

/** SCM-210 PR 상세, SCM-211 리뷰, SCM-212 병합, (확장) SCM-530 DB 변경 미리 보기. */
export default function PullPage() {
  const { owner = '', repo = '', n = '' } = useParams();
  const base = `/repos/${owner}/${repo}/pulls/${n}`;
  const qc = useQueryClient();
  const { message } = App.useApp();
  const { user } = useSession();
  const detail = useQuery({ queryKey: ['pull', owner, repo, n], queryFn: () => api<Detail>(base) });
  const files = useQuery({ queryKey: ['pull-files', owner, repo, n], queryFn: () => api<PrFile[]>(`${base}/files`) });
  const diff = useQuery({ queryKey: ['pull-diff', owner, repo, n], queryFn: () => api<{ diff: string }>(`${base}/diff`) });
  const commits = useQuery({ queryKey: ['pull-commits', owner, repo, n], queryFn: () => api<Page<Commit>>(`${base}/commits`) });
  const db = useQuery({ queryKey: ['pull-db', owner, repo, n], queryFn: () => api<DbResult>(`${base}/db`) });
  const refresh = () => qc.invalidateQueries({ predicate: (q) => String(q.queryKey[0]).startsWith('pull') });

  const [comment, setComment] = useState('');
  const [reviewBody, setReviewBody] = useState('');
  const [style, setStyle] = useState('squash');
  const [deleteBranch, setDeleteBranch] = useState(true);

  const onErr = (e: Error) => message.error(e.message);
  const addComment = useMutation({ mutationFn: () => post(`${base}/comments`, { body: comment }), onSuccess: () => { setComment(''); refresh(); }, onError: onErr });
  const review = useMutation({
    mutationFn: (event: string) => post(`${base}/reviews`, { event, body: reviewBody }),
    onSuccess: () => { setReviewBody(''); message.success('Review submitted.'); refresh(); },
    onError: onErr,
  });
  const merge = useMutation({
    mutationFn: () => post(`${base}/merge`, { style, deleteBranch }),
    onSuccess: () => { message.success('Pull request merged.'); refresh(); },
    onError: onErr,
  });

  if (detail.isError) return <Alert type="error" message={(detail.error as Error).message} />;
  if (!detail.data) return <Card loading />;
  const { pull, reviews, comments, status } = detail.data;
  const mine = pull.user.login === user?.giteaUsername;
  const open = pull.state === 'open' && !pull.merged;

  // 사람별 마지막 판정(의견은 판정이 아님). 새 커밋으로 무효가 된 승인(stale)은 따로 표시.
  const latest = new Map<string, Review>();
  reviews.filter((r) => r.state === 'APPROVED' || r.state === 'REQUEST_CHANGES').forEach((r) => latest.set(r.user.login, r));
  const verdicts = [...latest.values()].filter((r) => !r.dismissed);
  const dbr = db.data?.result;

  const timeline = [
    ...comments.map((c) => ({ key: `c${c.id}`, at: c.created_at, who: c.user.login, tag: null as ReactNode, body: c.body })),
    ...reviews.filter((r) => r.state !== 'PENDING').map((r) => ({
      key: `r${r.id}`, at: r.submitted_at, who: r.user.login,
      tag: <Tag color={reviewLabel[r.state]?.[1]}>{reviewLabel[r.state]?.[0] ?? r.state}{r.stale ? ' (outdated)' : ''}</Tag>, body: r.body,
    })),
  ].sort((a, b) => a.at.localeCompare(b.at));

  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Link to={`/repos/${owner}/${repo}?tab=pulls`}>← {owner}/{repo} pull requests</Link>
      <Space align="baseline" wrap>
        <Typography.Title level={4} style={{ margin: 0 }}>{pull.title} <Typography.Text type="secondary">#{pull.number}</Typography.Text></Typography.Title>
        {pull.merged ? <Tag color="purple">Merged</Tag> : open ? <Tag color="green">Open</Tag> : <Tag>Closed</Tag>}
        <Typography.Text>{pull.user.login} · <Typography.Text code>{pull.base.ref}</Typography.Text> ← <Typography.Text code>{pull.head.ref}</Typography.Text></Typography.Text>
        {dbr?.dbaApproval && <Tag color="volcano">Admin task: dba approval</Tag>}
        {dbr?.dbApproval && <Tag color="gold">DB change: db-approvers approval</Tag>}
      </Space>
      <Row gutter={16}>
        <Col xs={24} xl={17}>
          <Tabs
            items={[
              {
                key: 'talk', label: 'Conversation',
                children: (
                  <Space direction="vertical" style={{ width: '100%' }}>
                    <Card size="small" title={`${pull.user.login} · ${fmtTime(pull.created_at)}`}>
                      <Typography.Paragraph style={{ whiteSpace: 'pre-wrap', margin: 0 }}>{pull.body || '(No description provided.)'}</Typography.Paragraph>
                    </Card>
                    {timeline.map((t) => (
                      <Card key={t.key} size="small" title={<Space>{t.who}{t.tag}<Typography.Text type="secondary">{fmtTime(t.at)}</Typography.Text></Space>}>
                        <Typography.Paragraph style={{ whiteSpace: 'pre-wrap', margin: 0 }}>{t.body || ' '}</Typography.Paragraph>
                      </Card>
                    ))}
                    <Input.TextArea rows={3} value={comment} onChange={(e) => setComment(e.target.value)} placeholder="Leave a comment" />
                    <Button onClick={() => addComment.mutate()} disabled={!comment.trim()} loading={addComment.isPending}>Comment</Button>
                  </Space>
                ),
              },
              {
                key: 'files', label: `Files changed ${files.data ? files.data.length : ''}`,
                children: (
                  <Space direction="vertical" style={{ width: '100%' }}>
                    <Table<PrFile> rowKey="filename" size="small" pagination={false} dataSource={files.data} loading={files.isLoading}
                      columns={[
                        { title: 'File', dataIndex: 'filename' },
                        { title: 'Status', dataIndex: 'status', width: 100 },
                        { title: '+', dataIndex: 'additions', width: 70 },
                        { title: '-', dataIndex: 'deletions', width: 70 },
                      ]} />
                    <DiffView diff={diff.data?.diff} />
                  </Space>
                ),
              },
              {
                key: 'commits', label: 'Commits',
                children: (
                  <Table<Commit> rowKey="sha" size="small" pagination={false} dataSource={commits.data?.items} loading={commits.isLoading}
                    columns={[
                      { title: 'Message', render: (_, r) => <Link to={`/repos/${owner}/${repo}/commits/${r.sha}`}>{firstLine(r.commit.message)}</Link> },
                      { title: 'Author', width: 140, render: (_, r) => r.author?.login ?? r.commit.author.name },
                      { title: 'Date', width: 160, render: (_, r) => fmtTime(r.commit.author.date) },
                      { title: 'Commit', width: 120, render: (_, r) => <Typography.Text code>{shortSha(r.sha)}</Typography.Text> },
                    ]} />
                ),
              },
              {
                key: 'checks', label: <span>Checks {status?.state ? stateTag(status.state) : null}</span>,
                children: (status?.statuses ?? []).length === 0
                  ? <Empty description="No check results yet (build / db-pr workflows)" />
                  : (
                    <Table<Status> rowKey="context" size="small" pagination={false} dataSource={status?.statuses ?? []}
                      columns={[
                        { title: 'Check', dataIndex: 'context' },
                        { title: 'Result', width: 100, render: (_, r) => stateTag(r.state) },
                        { title: 'Description', dataIndex: 'description' },
                      ]} />
                  ),
              },
              ...(db.data?.enabled && dbr && dbr.items.length > 0
                ? [{
                    key: 'db', label: <span>DB changes {dbr.errors > 0 ? <Tag color="red">{dbr.errors}</Tag> : dbr.warnings > 0 ? <Tag color="orange">{dbr.warnings}</Tag> : <Tag color="green">OK</Tag>}</span>,
                    children: (
                      <Space direction="vertical" style={{ width: '100%' }}>
                        <Alert type="info" showIcon message="This preview is based on file names and locks only. For the work schema comparison, INVALID objects and CI schema apply results, see the db-pr result in the 'Checks' tab." />
                        <Table<DbItem> rowKey="path" size="small" pagination={false} dataSource={dbr.items}
                          columns={[
                            { title: 'File', dataIndex: 'path' },
                            { title: 'Kind', width: 110, render: (_, r) => kindLabel[r.kind] ?? r.kind },
                            { title: 'Lock', width: 200, render: (_, r) => (r.lockHolder ? `${r.lockHolder} (${r.lockBranch})` : r.objectKey ? 'None' : '') },
                            { title: 'Findings', render: (_, r) => <Space direction="vertical" size={2}>{r.findings.map((f, i) => <span key={i}><Tag color={levelColor[f.level]}>{f.level === 'ERROR' ? 'Error' : f.level === 'WARN' ? 'Warning' : 'Info'}</Tag>{f.message}</span>)}</Space> },
                          ]} />
                      </Space>
                    ),
                  }]
                : []),
            ]}
          />
        </Col>
        <Col xs={24} xl={7}>
          <Space direction="vertical" style={{ width: '100%' }}>
            <Card size="small" title="Reviewers">
              <List size="small" dataSource={verdicts} locale={{ emptyText: 'No reviews yet' }}
                renderItem={(r) => <List.Item>{r.user.login} <Tag color={reviewLabel[r.state][1]}>{reviewLabel[r.state][0]}{r.stale ? ' (outdated)' : ''}</Tag></List.Item>} />
              {open && (
                <Space direction="vertical" style={{ width: '100%', marginTop: 8 }}>
                  <Input.TextArea rows={3} value={reviewBody} onChange={(e) => setReviewBody(e.target.value)} placeholder="Leave a review comment (required for Request changes and Comment)" />
                  <Space wrap>
                    <Button type="primary" disabled={mine} title={mine ? 'You cannot approve your own pull request' : undefined} loading={review.isPending} onClick={() => review.mutate('APPROVED')}>Approve</Button>
                    <Button danger disabled={mine || !reviewBody.trim()} loading={review.isPending} onClick={() => review.mutate('REQUEST_CHANGES')}>Request changes</Button>
                    <Button disabled={!reviewBody.trim()} loading={review.isPending} onClick={() => review.mutate('COMMENT')}>Comment</Button>
                  </Space>
                </Space>
              )}
            </Card>
            <Card size="small" title="Merge pull request">
              {pull.merged ? (
                <Typography.Text>{pull.merged_by?.login} merged this pull request on {fmtTime(pull.merged_at)}.</Typography.Text>
              ) : !open ? (
                <Typography.Text type="secondary">This pull request is closed.</Typography.Text>
              ) : (
                <Space direction="vertical" style={{ width: '100%' }}>
                  {!pull.mergeable && <Alert type="warning" showIcon message="This branch has conflicts that must be resolved. Update the working branch with the base branch." />}
                  {dbr && dbr.errors > 0 && <Alert type="error" showIcon message={`Fix ${dbr.errors} DB change error(s) first.`} />}
                  <Select value={style} onChange={setStyle} style={{ width: '100%' }}
                    options={[{ value: 'squash', label: 'Squash and merge (recommended)' }, { value: 'merge', label: 'Create a merge commit' }, { value: 'rebase', label: 'Rebase and merge' }]} />
                  <Checkbox checked={deleteBranch} onChange={(e) => setDeleteBranch(e.target.checked)}>Delete the working branch after merge</Checkbox>
                  <Button type="primary" block disabled={!pull.mergeable || (dbr?.errors ?? 0) > 0} loading={merge.isPending} onClick={() => merge.mutate()}>Merge pull request</Button>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>Required approvals, code owners and required checks are enforced by branch protection rules. If they are not met, the reason is shown.</Typography.Text>
                </Space>
              )}
            </Card>
          </Space>
        </Col>
      </Row>
    </Space>
  );
}
