import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Radio, Space, Table, Tag, Typography } from 'antd';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { g, useGList } from '../../api/gitea';
import { ago } from '../../util/format';

interface Thread {
  id: number; unread: boolean; pinned: boolean; updated_at: string;
  repository: { full_name: string };
  subject: { title: string; type: string; state?: string; url?: string; html_url?: string };
}
const TYPE: Record<string, string> = { Issue: '이슈', Pull: 'PR', Commit: '커밋', Repository: '저장소' };

/** 알림(GitHub Notifications): 지켜보는 저장소·멘션·리뷰 요청. */
export default function NotificationsPage() {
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
      <Typography.Title level={4} style={{ margin: 0 }}>알림</Typography.Title>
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
