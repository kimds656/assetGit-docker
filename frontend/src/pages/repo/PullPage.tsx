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
  APPROVED: ['승인', 'green'],
  REQUEST_CHANGES: ['변경 요청', 'red'],
  COMMENT: ['의견', 'default'],
  PENDING: ['작성 중', 'default'],
};
const kindLabel: Record<string, string> = { OBJECT: '오브젝트', CHANGE: '변경 스크립트', ADMIN: '관리 작업', SEED: '기본정보', META: '자동 생성', OTHER: '기타' };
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
    onSuccess: () => { setReviewBody(''); message.success('리뷰를 남겼습니다.'); refresh(); },
    onError: onErr,
  });
  const merge = useMutation({
    mutationFn: () => post(`${base}/merge`, { style, deleteBranch }),
    onSuccess: () => { message.success('병합했습니다.'); refresh(); },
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
      tag: <Tag color={reviewLabel[r.state]?.[1]}>{reviewLabel[r.state]?.[0] ?? r.state}{r.stale ? ' (새 커밋 전)' : ''}</Tag>, body: r.body,
    })),
  ].sort((a, b) => a.at.localeCompare(b.at));

  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Link to={`/repos/${owner}/${repo}?tab=pulls`}>← {owner}/{repo} PR 목록</Link>
      <Space align="baseline" wrap>
        <Typography.Title level={4} style={{ margin: 0 }}>{pull.title} <Typography.Text type="secondary">#{pull.number}</Typography.Text></Typography.Title>
        {pull.merged ? <Tag color="purple">병합됨</Tag> : open ? <Tag color="green">열림</Tag> : <Tag>닫힘</Tag>}
        <Typography.Text>{pull.user.login} · <Typography.Text code>{pull.base.ref}</Typography.Text> ← <Typography.Text code>{pull.head.ref}</Typography.Text></Typography.Text>
        {dbr?.dbaApproval && <Tag color="volcano">관리 작업: dba 승인</Tag>}
        {dbr?.dbApproval && <Tag color="gold">DB 변경: db-approvers 승인</Tag>}
      </Space>
      <Row gutter={16}>
        <Col xs={24} xl={17}>
          <Tabs
            items={[
              {
                key: 'talk', label: '대화',
                children: (
                  <Space direction="vertical" style={{ width: '100%' }}>
                    <Card size="small" title={`${pull.user.login} · ${fmtTime(pull.created_at)}`}>
                      <Typography.Paragraph style={{ whiteSpace: 'pre-wrap', margin: 0 }}>{pull.body || '(설명 없음)'}</Typography.Paragraph>
                    </Card>
                    {timeline.map((t) => (
                      <Card key={t.key} size="small" title={<Space>{t.who}{t.tag}<Typography.Text type="secondary">{fmtTime(t.at)}</Typography.Text></Space>}>
                        <Typography.Paragraph style={{ whiteSpace: 'pre-wrap', margin: 0 }}>{t.body || ' '}</Typography.Paragraph>
                      </Card>
                    ))}
                    <Input.TextArea rows={3} value={comment} onChange={(e) => setComment(e.target.value)} placeholder="댓글" />
                    <Button onClick={() => addComment.mutate()} disabled={!comment.trim()} loading={addComment.isPending}>댓글 달기</Button>
                  </Space>
                ),
              },
              {
                key: 'files', label: `변경 파일 ${files.data ? files.data.length : ''}`,
                children: (
                  <Space direction="vertical" style={{ width: '100%' }}>
                    <Table<PrFile> rowKey="filename" size="small" pagination={false} dataSource={files.data} loading={files.isLoading}
                      columns={[
                        { title: '파일', dataIndex: 'filename' },
                        { title: '구분', dataIndex: 'status', width: 100 },
                        { title: '+', dataIndex: 'additions', width: 70 },
                        { title: '-', dataIndex: 'deletions', width: 70 },
                      ]} />
                    <DiffView diff={diff.data?.diff} />
                  </Space>
                ),
              },
              {
                key: 'commits', label: '커밋',
                children: (
                  <Table<Commit> rowKey="sha" size="small" pagination={false} dataSource={commits.data?.items} loading={commits.isLoading}
                    columns={[
                      { title: '메시지', render: (_, r) => <Link to={`/repos/${owner}/${repo}/commits/${r.sha}`}>{firstLine(r.commit.message)}</Link> },
                      { title: '작성자', width: 140, render: (_, r) => r.author?.login ?? r.commit.author.name },
                      { title: '시각', width: 160, render: (_, r) => fmtTime(r.commit.author.date) },
                      { title: '커밋', width: 120, render: (_, r) => <Typography.Text code>{shortSha(r.sha)}</Typography.Text> },
                    ]} />
                ),
              },
              {
                key: 'checks', label: <span>검사 {status?.state ? stateTag(status.state) : null}</span>,
                children: (status?.statuses ?? []).length === 0
                  ? <Empty description="아직 검사 결과가 없습니다(build·db-pr 워크플로)" />
                  : (
                    <Table<Status> rowKey="context" size="small" pagination={false} dataSource={status?.statuses ?? []}
                      columns={[
                        { title: '검사', dataIndex: 'context' },
                        { title: '결과', width: 100, render: (_, r) => stateTag(r.state) },
                        { title: '설명', dataIndex: 'description' },
                      ]} />
                  ),
              },
              ...(db.data?.enabled && dbr && dbr.items.length > 0
                ? [{
                    key: 'db', label: <span>DB 변경 {dbr.errors > 0 ? <Tag color="red">{dbr.errors}</Tag> : dbr.warnings > 0 ? <Tag color="orange">{dbr.warnings}</Tag> : <Tag color="green">OK</Tag>}</span>,
                    children: (
                      <Space direction="vertical" style={{ width: '100%' }}>
                        <Alert type="info" showIcon message="파일 이름·선점 기준 미리 보기입니다. 작업 스키마 대조·INVALID·CI 스키마 적용 결과는 '검사' 탭의 db-pr 결과로 봅니다." />
                        <Table<DbItem> rowKey="path" size="small" pagination={false} dataSource={dbr.items}
                          columns={[
                            { title: '파일', dataIndex: 'path' },
                            { title: '종류', width: 110, render: (_, r) => kindLabel[r.kind] ?? r.kind },
                            { title: '선점', width: 200, render: (_, r) => (r.lockHolder ? `${r.lockHolder} (${r.lockBranch})` : r.objectKey ? '없음' : '') },
                            { title: '판정', render: (_, r) => <Space direction="vertical" size={2}>{r.findings.map((f, i) => <span key={i}><Tag color={levelColor[f.level]}>{f.level === 'ERROR' ? '오류' : f.level === 'WARN' ? '주의' : '안내'}</Tag>{f.message}</span>)}</Space> },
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
            <Card size="small" title="리뷰">
              <List size="small" dataSource={verdicts} locale={{ emptyText: '아직 승인·변경 요청이 없습니다' }}
                renderItem={(r) => <List.Item>{r.user.login} <Tag color={reviewLabel[r.state][1]}>{reviewLabel[r.state][0]}{r.stale ? ' (새 커밋 전)' : ''}</Tag></List.Item>} />
              {open && (
                <Space direction="vertical" style={{ width: '100%', marginTop: 8 }}>
                  <Input.TextArea rows={3} value={reviewBody} onChange={(e) => setReviewBody(e.target.value)} placeholder="리뷰 내용(변경 요청·의견은 필수)" />
                  <Space wrap>
                    <Button type="primary" disabled={mine} title={mine ? '자기 PR 은 승인할 수 없습니다' : undefined} loading={review.isPending} onClick={() => review.mutate('APPROVED')}>승인</Button>
                    <Button danger disabled={mine || !reviewBody.trim()} loading={review.isPending} onClick={() => review.mutate('REQUEST_CHANGES')}>변경 요청</Button>
                    <Button disabled={!reviewBody.trim()} loading={review.isPending} onClick={() => review.mutate('COMMENT')}>의견</Button>
                  </Space>
                </Space>
              )}
            </Card>
            <Card size="small" title="병합">
              {pull.merged ? (
                <Typography.Text>{pull.merged_by?.login} 님이 {fmtTime(pull.merged_at)}에 병합했습니다.</Typography.Text>
              ) : !open ? (
                <Typography.Text type="secondary">닫힌 PR 입니다.</Typography.Text>
              ) : (
                <Space direction="vertical" style={{ width: '100%' }}>
                  {!pull.mergeable && <Alert type="warning" showIcon message="충돌이 있어 병합할 수 없습니다. 작업 브랜치에 기준 브랜치를 반영하세요." />}
                  {dbr && dbr.errors > 0 && <Alert type="error" showIcon message={`DB 변경 오류 ${dbr.errors}건을 먼저 고치세요.`} />}
                  <Select value={style} onChange={setStyle} style={{ width: '100%' }}
                    options={[{ value: 'squash', label: '스쿼시 병합(권장)' }, { value: 'merge', label: '병합 커밋' }, { value: 'rebase', label: '리베이스' }]} />
                  <Checkbox checked={deleteBranch} onChange={(e) => setDeleteBranch(e.target.checked)}>병합 뒤 작업 브랜치 지우기</Checkbox>
                  <Button type="primary" block disabled={!pull.mergeable || (dbr?.errors ?? 0) > 0} loading={merge.isPending} onClick={() => merge.mutate()}>병합</Button>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>승인 수·코드 소유자·필수 검사는 브랜치 보호 규칙이 판단합니다. 못 채우면 거절 사유가 보입니다.</Typography.Text>
                </Space>
              )}
            </Card>
          </Space>
        </Col>
      </Row>
    </Space>
  );
}
