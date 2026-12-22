import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Radio, Space, Table, Tabs, Tag, Typography } from 'antd';
import { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { api } from '../../api/client';
import { useSession } from '../../store/session';
import { useNavigate } from 'react-router-dom';
import { NOTICE_SEEN_KEY, Notice } from '../../layout/notices';
import { g, useGList } from '../../api/gitea';
import { ago } from '../../util/format';

interface Thread {
  id: number; unread: boolean; pinned: boolean; updated_at: string;
  repository: { full_name: string };
  subject: { title: string; type: string; state?: string; url?: string; html_url?: string };
}
const TYPE: Record<string, string> = { Issue: '이슈', Pull: 'PR', Commit: '커밋', Repository: '저장소' };

/** 알림: Gitea 알림(지켜보는 저장소·멘션·리뷰 요청) + 형상관리 공지(DB 재적재·동기화 등, 결정 R3). */
export default function NotificationsPage() {
  const [sp, setSp] = useSearchParams();
  const tab = sp.get('tab') ?? 'gitea';
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Typography.Title level={4} style={{ margin: 0 }}>알림</Typography.Title>
      <Tabs activeKey={tab} onChange={(k) => setSp({ tab: k })} items={[
        { key: 'gitea', label: '저장소 알림', children: <GiteaNotifications /> },
        { key: 'notice', label: '형상관리 공지', children: <NoticeTab /> },
      ]} />
    </Space>
  );
}

const LEVEL: Record<string, { color: string; text: string }> = {
  WARN: { color: 'orange', text: '공지' }, OK: { color: 'green', text: '완료' }, ERROR: { color: 'red', text: '실패' }, INFO: { color: 'blue', text: '알림' },
};

function NoticeTab() {
  const systemId = useSession((s) => s.systemId);
  const qc = useQueryClient();
  const list = useQuery({ queryKey: ['notices', systemId], queryFn: () => api<Notice[]>(`/notices?limit=100${systemId ? `&systemId=${systemId}` : ''}`), refetchInterval: 60_000 });
  // 이 탭을 보면 읽은 것으로(머리글 배지가 사라진다)
  useEffect(() => {
    if (list.data) { localStorage.setItem(NOTICE_SEEN_KEY, new Date().toISOString()); qc.invalidateQueries({ queryKey: ['notices-badge'] }); }
  }, [list.data, qc]);
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Typography.Text type="secondary">공용 작업 스키마 재적재·동기화, 운용 데이터 재적재처럼 함께 쓰는 DB 에 영향이 있는 일을 알립니다. 같은 내용이 assetTalk 로도 갑니다.</Typography.Text>
      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Table<Notice> rowKey="noticeId" size="small" loading={list.isLoading} dataSource={list.data} pagination={{ pageSize: 30 }} locale={{ emptyText: '공지가 없습니다' }}
        columns={[
          { title: '', width: 70, render: (_, n) => <Tag color={LEVEL[n.level]?.color}>{LEVEL[n.level]?.text ?? n.level}</Tag> },
          { title: '내용', render: (_, n) => (
            <Space direction="vertical" size={0}>
              {n.link ? <Link to={n.link}>{n.title}</Link> : <Typography.Text strong>{n.title}</Typography.Text>}
              {n.body && <Typography.Text type="secondary" style={{ whiteSpace: 'pre-line', fontSize: 12 }}>{n.body}</Typography.Text>}
            </Space>
          ) },
          { title: '보낸 이', width: 110, dataIndex: 'createdBy' },
          { title: 'assetTalk', width: 150, render: (_, n) => <Typography.Text type="secondary" style={{ fontSize: 12 }}>{n.talkResult ?? '-'}</Typography.Text> },
          { title: '시각', width: 110, render: (_, n) => ago(n.createdAt) },
        ]} />
    </Space>
  );
}

function GiteaNotifications() {
  const [all, setAll] = useState('unread');
  const [page, setPage] = useState(1);
  const q = new URLSearchParams({ page: String(page), limit: '30' });
  if (all === 'all') q.set('all', 'true');
  if (all === 'unread') q.append('status-types', 'unread');
  if (all === 'pinned') q.append('status-types', 'pinned');
  const list = useGList<Thread>(`/notifications?${q}`);
  const qc = useQueryClient();
  const { message } = App.useApp();
  const nav = useNavigate();
  const refresh = () => qc.invalidateQueries({ queryKey: ['gl'] });
  const mark = useMutation({ mutationFn: ({ id, to }: { id: number; to: string }) => g.patch(`/notifications/threads/${id}?to-status=${to}`, {}), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });
  const readAll = useMutation({ mutationFn: () => g.put('/notifications?all=true', {}), onSuccess: refresh, onError: (e: Error) => message.error(e.message) });
  const open = (t: Thread) => {
    const m = t.subject.url?.match(/\/repos\/([^/]+)\/([^/]+)\/(issues|pulls)\/(\d+)/);
    if (t.unread) mark.mutate({ id: t.id, to: 'read' });
    if (m) nav(`/repos/${m[1]}/${m[2]}/${m[3]}/${m[4]}`);
    else nav(`/repos/${t.repository.full_name}`);
  };
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Space>
        <Radio.Group value={all} onChange={(e) => { setAll(e.target.value); setPage(1); }} optionType="button"
          options={[{ value: 'unread', label: '안 읽음' }, { value: 'pinned', label: '고정' }, { value: 'all', label: '전체' }]} />
        <Button onClick={() => readAll.mutate()}>모두 읽음</Button>
      </Space>
      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Table<Thread> rowKey="id" size="small" loading={list.isLoading} dataSource={list.data?.items} locale={{ emptyText: '알림이 없습니다' }}
        pagination={{ current: page, pageSize: 30, total: list.data?.total, onChange: setPage }}
        columns={[
          { title: '저장소', width: 220, render: (_, t) => t.repository.full_name },
          { title: '내용', render: (_, t) => <a onClick={() => open(t)} style={{ fontWeight: t.unread ? 600 : 400 }}><Tag>{TYPE[t.subject.type] ?? t.subject.type}</Tag>{t.subject.title}</a> },
          { title: '상태', width: 80, render: (_, t) => t.subject.state && <Tag color={t.subject.state === 'open' ? 'green' : 'purple'}>{t.subject.state === 'open' ? '열림' : t.subject.state === 'merged' ? '병합' : '닫힘'}</Tag> },
          { title: '때', width: 110, render: (_, t) => ago(t.updated_at) },
          { title: '', width: 170, render: (_, t) => (
            <Space>
              <Button size="small" onClick={() => mark.mutate({ id: t.id, to: t.unread ? 'read' : 'unread' })}>{t.unread ? '읽음' : '안 읽음'}</Button>
              <Button size="small" onClick={() => mark.mutate({ id: t.id, to: t.pinned ? 'read' : 'pinned' })}>{t.pinned ? '고정 풀기' : '고정'}</Button>
            </Space>) },
        ]} />
    </Space>
  );
}
