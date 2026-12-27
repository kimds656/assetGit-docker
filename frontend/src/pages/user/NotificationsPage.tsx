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
const TYPE: Record<string, string> = { Issue: 'Issue', Pull: 'Pull request', Commit: 'Commit', Repository: 'Repository' };

/** 알림: Gitea 알림(지켜보는 저장소·멘션·리뷰 요청) + 형상관리 공지(DB 재적재·동기화 등, 결정 R3). */
export default function NotificationsPage() {
  const [sp, setSp] = useSearchParams();
  const tab = sp.get('tab') ?? 'gitea';
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Typography.Title level={4} style={{ margin: 0 }}>Notifications</Typography.Title>
      <Tabs activeKey={tab} onChange={(k) => setSp({ tab: k })} items={[
        { key: 'gitea', label: 'Inbox', children: <GiteaNotifications /> },
        { key: 'notice', label: 'asset-cms notices', children: <NoticeTab /> },
      ]} />
    </Space>
  );
}

const LEVEL: Record<string, { color: string; text: string }> = {
  WARN: { color: 'orange', text: 'Notice' }, OK: { color: 'green', text: 'Done' }, ERROR: { color: 'red', text: 'Failed' }, INFO: { color: 'blue', text: 'Info' },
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
      <Typography.Text type="secondary">Announcements about work that affects shared databases, such as reloading or syncing the shared work schema or reloading operational data. The same messages are also sent to assetTalk.</Typography.Text>
      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Table<Notice> rowKey="noticeId" size="small" loading={list.isLoading} dataSource={list.data} pagination={{ pageSize: 30 }} locale={{ emptyText: 'No notices' }}
        columns={[
          { title: '', width: 70, render: (_, n) => <Tag color={LEVEL[n.level]?.color}>{LEVEL[n.level]?.text ?? n.level}</Tag> },
          { title: 'Subject', render: (_, n) => (
            <Space direction="vertical" size={0}>
              {n.link ? <Link to={n.link}>{n.title}</Link> : <Typography.Text strong>{n.title}</Typography.Text>}
              {n.body && <Typography.Text type="secondary" style={{ whiteSpace: 'pre-line', fontSize: 12 }}>{n.body}</Typography.Text>}
            </Space>
          ) },
          { title: 'From', width: 110, dataIndex: 'createdBy' },
          { title: 'assetTalk', width: 150, render: (_, n) => <Typography.Text type="secondary" style={{ fontSize: 12 }}>{n.talkResult ?? '-'}</Typography.Text> },
          { title: 'Time', width: 110, render: (_, n) => ago(n.createdAt) },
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
          options={[{ value: 'unread', label: 'Unread' }, { value: 'pinned', label: 'Pinned' }, { value: 'all', label: 'All' }]} />
        <Button onClick={() => readAll.mutate()}>Mark all as read</Button>
      </Space>
      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Table<Thread> rowKey="id" size="small" loading={list.isLoading} dataSource={list.data?.items} locale={{ emptyText: 'All caught up!' }}
        pagination={{ current: page, pageSize: 30, total: list.data?.total, onChange: setPage }}
        columns={[
          { title: 'Repository', width: 220, render: (_, t) => t.repository.full_name },
          { title: 'Subject', render: (_, t) => <a onClick={() => open(t)} style={{ fontWeight: t.unread ? 600 : 400 }}><Tag>{TYPE[t.subject.type] ?? t.subject.type}</Tag>{t.subject.title}</a> },
          { title: 'State', width: 80, render: (_, t) => t.subject.state && <Tag color={t.subject.state === 'open' ? 'green' : 'purple'}>{t.subject.state === 'open' ? 'Open' : t.subject.state === 'merged' ? 'Merged' : 'Closed'}</Tag> },
          { title: 'Updated', width: 110, render: (_, t) => ago(t.updated_at) },
          { title: '', width: 170, render: (_, t) => (
            <Space>
              <Button size="small" onClick={() => mark.mutate({ id: t.id, to: t.unread ? 'read' : 'unread' })}>{t.unread ? 'Mark as read' : 'Mark as unread'}</Button>
              <Button size="small" onClick={() => mark.mutate({ id: t.id, to: t.pinned ? 'read' : 'pinned' })}>{t.pinned ? 'Unpin' : 'Pin'}</Button>
            </Space>) },
        ]} />
    </Space>
  );
}
