import { useQuery } from '@tanstack/react-query';
import { Notice, unseen } from './notices';
import { Badge, Layout, Menu, Select, Space, Button, Typography } from 'antd';
import type { MenuProps } from 'antd';
import { Outlet, useLocation, useNavigate } from 'react-router-dom';
import { api, post } from '../api/client';
import { isPortalAdmin, useSession } from '../store/session';

interface SystemView {
  systemId: string;
  name: string;
  giteaOrg: string;
  extensions: string[];
}

/** 공통 틀: 머리글(시스템 선택·사용자), 왼쪽 메뉴. 확장 메뉴는 고른 시스템에 켜진 것만(포털 설계서 1.5). */
export default function AppLayout() {
  const { user, systemId, setSystem, setUser } = useSession();
  const nav = useNavigate();
  const loc = useLocation();
  const menuKey = loc.pathname.startsWith('/repos') ? '/repos' : loc.pathname.startsWith('/orgs') ? '/orgs' : loc.pathname;
  const unread = useQuery({ queryKey: ['unread'], queryFn: () => api<{ new: number }>('/gitea/notifications/new'), refetchInterval: 60_000 });
  const systems = useQuery({ queryKey: ['systems'], queryFn: () => api<SystemView[]>('/systems') });
  const notices = useQuery({ queryKey: ['notices-badge', systemId], queryFn: () => api<Notice[]>(`/notices?limit=50${systemId ? `&systemId=${systemId}` : ''}`), refetchInterval: 60_000 });
  const newNotices = unseen(notices.data);

  const items: MenuProps['items'] = [
    { key: '/', label: '홈' },
    { key: '/repos', label: '프로젝트' },
    { key: '/orgs', label: '조직' },
    { key: '/notifications', label: <>알림 {unread.data?.new ? <Badge count={unread.data.new} size="small" style={{ marginLeft: 4 }} /> : null}
      {newNotices ? <Badge count={newNotices} size="small" color="orange" title="형상관리 공지" style={{ marginLeft: 4 }} /> : null}</> },
    { key: '/settings', label: '내 설정' },
  ];
  // 확장 메뉴: 고른 시스템에 켜진 것만. 시스템을 안 골랐으면 속한 시스템 중 하나라도 켜져 있을 때.
  const selected = systems.data?.find((s) => s.systemId === systemId);
  const hasExt = (ext: string) => (selected ? selected.extensions.includes(ext) : !!systems.data?.some((s) => s.extensions.includes(ext)));
  if (hasExt('dbconfig')) {
    items.push({ key: 'dbconfig', label: 'DB 형상', children: [{ key: '/ext/dbconfig/locks', label: '작업 선점' }] });
  }
  if (isPortalAdmin(user)) {
    items.push({
      key: 'admin',
      label: '관리',
      children: [
        { key: '/admin/systems', label: '대상 시스템' },
        { key: '/admin/users', label: '사용자' },
        { key: '/admin/orgs', label: '조직' },
        { key: '/admin/site', label: 'Gitea 사이트 관리' },
        { key: '/admin/gitea-server', label: 'Gitea 서버' },
        { key: '/admin/db-environments', label: 'DB 환경' },
        { key: '/admin/db-connections', label: 'DB 접속 정보' },
      ],
    });
  }

  const logout = async () => {
    await post('/auth/logout').catch(() => undefined);
    setUser(null);
  };

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Layout.Header style={{ display: 'flex', alignItems: 'center', gap: 16, background: '#fff', borderBottom: '1px solid #eee' }}>
        <Typography.Title level={4} style={{ margin: 0 }}>asset-cms</Typography.Title>
        <Select
          style={{ width: 220 }}
          placeholder="전체 시스템"
          allowClear
          value={systemId ?? undefined}
          onChange={(v) => setSystem(v ?? null)}
          loading={systems.isLoading}
          options={(systems.data ?? []).map((s) => ({ value: s.systemId, label: s.name }))}
          notFoundContent={systems.isError ? (systems.error as Error).message : '속한 시스템이 없습니다'}
        />
        <Space style={{ marginLeft: 'auto' }}>
          <span>{user?.displayName ?? user?.loginName}</span>
          <Button size="small" onClick={logout}>로그아웃</Button>
        </Space>
      </Layout.Header>
      <Layout>
        <Layout.Sider width={200} theme="light">
          <Menu mode="inline" selectedKeys={[menuKey]} defaultOpenKeys={['admin', 'dbconfig']} items={items} onClick={(e) => nav(e.key)} />
        </Layout.Sider>
        <Layout.Content style={{ padding: 24 }}>
          <Outlet />
        </Layout.Content>
      </Layout>
    </Layout>
  );
}
