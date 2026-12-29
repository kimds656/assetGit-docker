import { useQuery } from '@tanstack/react-query';
import { Notice, unseen } from './notices';
import { Badge, Button, Drawer, Dropdown, Grid, Input, Select } from 'antd';
import type { InputRef, MenuProps } from 'antd';
import {
  AppstoreOutlined, BellOutlined, ReadOutlined, BookOutlined, BranchesOutlined, DatabaseOutlined, ExclamationCircleOutlined, HomeOutlined,
  LockOutlined, MenuOutlined, PlusOutlined, PullRequestOutlined, SearchOutlined, SettingOutlined, TeamOutlined,
} from '@ant-design/icons';
import { useEffect, useRef, useState } from 'react';
import { Link, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { api, post } from '../api/client';
import { isPortalAdmin, useSession } from '../store/session';
import { gh } from '../theme';
import { SideNav, SideItem } from './GhNav';
import Breadcrumbs, { crumbsFromTrail } from './Breadcrumbs';
import { loadTrail, nextTrail, pathOf, saveTrail } from './trail';

interface SystemView {
  systemId: string;
  name: string;
  giteaOrg: string;
  extensions: string[];
}
interface RepoLite { id: number; full_name: string }

/** 머리글 왼쪽 글: 저장소 안이면 조직 / 저장소, 아니면 화면 이름(GitHub 의 Dashboard 자리). */
function Context({ path }: { path: string }) {
  const p = path.split('/').filter(Boolean).map(decodeURIComponent);
  const crumb = { color: gh.fg, fontSize: 14 };
  if (p[0] === 'repos' && p.length >= 3) {
    return (
      <span style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
        <Link to={`/orgs/${p[1]}`} style={crumb}>{p[1]}</Link>
        <span style={{ color: gh.muted }}>/</span>
        <Link to={`/repos/${p[1]}/${p[2]}`} style={{ ...crumb, fontWeight: 600 }}>{p[2]}</Link>
      </span>
    );
  }
  if (p[0] === 'orgs' && p[1]) return <Link to={`/orgs/${p[1]}`} style={{ ...crumb, fontWeight: 600 }}>{p[1]}</Link>;
  const names: Record<string, string> = {
    '': 'Dashboard', repos: 'Repositories', orgs: 'Organizations', issues: 'Issues', pulls: 'Pull requests',
    notifications: 'Notifications', guides: 'Git Guides', settings: 'Settings', admin: 'Administration', ext: 'Database',
  };
  return <span style={{ ...crumb, fontWeight: 600 }}>{names[p[0] ?? ''] ?? ''}</span>;
}

const iconBtn = { width: 32, height: 32, padding: 0, display: 'inline-flex', alignItems: 'center', justifyContent: 'center', color: gh.muted, background: '#fff' };

/** 공통 틀(GitHub 배치): 머리글 = 메뉴 단추 · 로고 · 위치 | 시스템 · 검색 · + · Issues · Pull requests · 알림 · 내 계정.
 *  전역 메뉴는 넓은 화면(lg 이상)에서 왼쪽 고정 패널(☰ 로 접고 펴기, 브라우저에 기억), 좁은 화면에서는 왼쪽 서랍. */
export default function AppLayout() {
  const { user, systemId, setSystem, setUser } = useSession();
  const nav = useNavigate();
  const loc = useLocation();
  const [drawer, setDrawer] = useState(false);
  // 지나온 화면(위치 표시). 메뉴·머리글로 이동하면 새로 시작(go), 화면 안 링크는 이어 붙임
  const fromMenu = useRef(false);
  const [trail, setTrail] = useState<string[]>(loadTrail);
  const go = (to: string) => { fromMenu.current = true; nav(to); };
  // Git Guides 는 하던 화면을 두고 볼 수 있게 새 창(탭)으로
  const NEW_WINDOW = new Set(['/guides']);
  const pick = (to: string) => (NEW_WINDOW.has(to) ? window.open(to, '_blank', 'noopener') : go(to));
  // 머리글을 위에 고정. 높이(줄바꿈되면 커짐)를 재서 왼쪽 패널·위치 표시를 그 아래에 붙인다
  const header = useRef<HTMLElement>(null);
  const [hdr, setHdr] = useState(57);
  useEffect(() => {
    const el = header.current;
    if (!el) return;
    const ro = new ResizeObserver(() => setHdr(el.offsetHeight));
    ro.observe(el);
    return () => ro.disconnect();
  }, []);
  useEffect(() => {
    const t = nextTrail(loadTrail(), loc.pathname + loc.search, { fromMenu: fromMenu.current });
    fromMenu.current = false;
    saveTrail(t);
    setTrail(t);
  }, [loc.key]);  // eslint-disable-line react-hooks/exhaustive-deps
  const wide = !!Grid.useBreakpoint().lg;
  const [pinned, setPinned] = useState(() => localStorage.getItem('assetgit.sidenav') !== 'off');
  useEffect(() => { localStorage.setItem('assetgit.sidenav', pinned ? 'on' : 'off'); }, [pinned]);
  // Git Guides(새 창으로 엶)는 가이드만: 왼쪽 메뉴 패널을 두지 않고 ☰ 로만 서랍을 연다
  const guides = loc.pathname.startsWith('/guides');
  const docked = wide && !guides;
  const panel = docked && pinned;
  const search = useRef<InputRef>(null);
  const unread = useQuery({ queryKey: ['unread'], queryFn: () => api<{ new: number }>('/gitea/notifications/new'), refetchInterval: 60_000 });
  const systems = useQuery({ queryKey: ['systems'], queryFn: () => api<SystemView[]>('/systems') });
  const notices = useQuery({ queryKey: ['notices-badge', systemId], queryFn: () => api<Notice[]>(`/notices?limit=50${systemId ? `&systemId=${systemId}` : ''}`), refetchInterval: 60_000 });
  const top = useQuery({ queryKey: ['top-repos'], queryFn: () => api<{ items: RepoLite[] }>('/repos?page=1&limit=8'), enabled: drawer || panel });
  const newNotices = unseen(notices.data);
  const admin = isPortalAdmin(user);

  // GitHub 처럼 / 를 누르면 검색칸으로(글 입력 중이 아닐 때만).
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement;
      if (e.key === '/' && !['INPUT', 'TEXTAREA', 'SELECT'].includes(t.tagName) && !t.isContentEditable) {
        e.preventDefault();
        search.current?.focus();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);
  useEffect(() => setDrawer(false), [loc.pathname]);

  const selected = systems.data?.find((s) => s.systemId === systemId);
  // 저장해 둔 시스템이 없어졌거나 볼 수 없게 되면 선택을 비운다
  useEffect(() => { if (systemId && systems.data && !selected) setSystem(null); }, [systemId, systems.data, selected, setSystem]);
  const hasExt = (ext: string) => (selected ? selected.extensions.includes(ext) : !!systems.data?.some((s) => s.extensions.includes(ext)));

  // 전역 메뉴(GitHub 왼쪽 서랍 순서): Home · Issues · Pull requests · Repositories · Organizations | 확장 | 관리 | Top repositories
  const globalItems: SideItem[] = [
    { key: '/', label: 'Home', icon: <HomeOutlined /> },
    { key: '/issues', label: 'All issues', icon: <ExclamationCircleOutlined /> },
    { key: '/pulls', label: 'All pull requests', icon: <PullRequestOutlined /> },
    { key: '/repos', label: 'All repositories', icon: <BookOutlined /> },
    { key: '/orgs', label: 'Organizations', icon: <TeamOutlined /> },
    { key: '/notifications', label: 'Notifications', icon: <BellOutlined />, count: (unread.data?.new ?? 0) + newNotices || null },
  ];
  if (hasExt('dbconfig')) {
    globalItems.push({ divider: true }, { group: 'Database' }, { key: '/ext/dbconfig/locks', label: 'Object locks', icon: <LockOutlined /> });
  }
  if (admin) {
    globalItems.push(
      { divider: true }, { group: 'Administration' },
      { key: '/admin/systems', label: 'Target systems', icon: <AppstoreOutlined /> },
      { key: '/admin/users', label: 'Users', icon: <TeamOutlined /> },
      { key: '/admin/orgs', label: 'Manage organizations', icon: <TeamOutlined /> },
      { key: '/admin/db-environments', label: 'DB environments', icon: <DatabaseOutlined /> },
      { key: '/admin/db-connections', label: 'DB connections', icon: <DatabaseOutlined /> },
      { key: '/admin/gitea-server', label: 'Gitea server', icon: <SettingOutlined /> },
      { key: '/admin/site', label: 'Gitea site admin', icon: <SettingOutlined /> },
    );
  }
  const topRepos = top.data?.items ?? [];
  if (topRepos.length) {
    globalItems.push({ divider: true }, { group: 'Top repositories' },
      ...topRepos.map((r) => ({ key: `/repos/${r.full_name}`, label: r.full_name, icon: <BranchesOutlined /> })));
  }

  const createItems: MenuProps['items'] = [
    ...(admin ? [{ key: '/repos/new', label: 'New repository' }, { key: '/admin/orgs', label: 'New organization' }] : []),
    ...(hasExt('dbconfig') ? [{ key: '/ext/dbconfig/locks', label: 'New object lock' }] : []),
  ];

  const logout = async () => {
    await post('/auth/logout').catch(() => undefined);
    setUser(null);
  };
  const who = user?.displayName ?? user?.loginName ?? '';
  const accountItems: MenuProps['items'] = [
    { key: 'who', label: <span>Signed in as <b>{user?.giteaUsername ?? user?.loginName}</b></span>, disabled: true },
    { type: 'divider' },
    { key: '/settings', label: 'Settings' },
    { key: '/orgs', label: 'Your organizations' },
    { key: '/notifications', label: 'Notifications' },
    { type: 'divider' },
    { key: 'logout', label: 'Sign out' },
  ];
  // 왼쪽 메뉴 선택 = 주소와 앞부분이 가장 길게 맞는 메뉴(예: /orgs/icam → Organizations, /repos/a/b/pulls/3 → 그 저장소 또는 All repositories)
  const here = loc.pathname.startsWith('/repos/') && loc.pathname.split('/').length >= 4
    ? `/repos/${loc.pathname.split('/').slice(2, 4).join('/')}`
    : loc.pathname;
  const menuLabels: Record<string, string> = Object.fromEntries(
    globalItems.flatMap((it) => ('key' in it && typeof it.label === 'string' ? [[it.key, it.label]] : [])));
  const keys = globalItems.map((it) => ('key' in it ? it.key : undefined)).filter((k): k is string => !!k);
  // 들어온 메뉴 화면이 있으면 그 메뉴를 선택(예: Target systems → testapp 조직 화면이어도 Target systems)
  const root = trail.length && pathOf(trail[trail.length - 1]) === loc.pathname ? pathOf(trail[0]) : null;
  const active = root && keys.includes(root) ? root
    : keys.includes(here) ? here
    : keys.filter((k) => k !== '/' && (here === k || here.startsWith(`${k}/`))).sort((a, b) => b.length - a.length)[0] ?? here;
  // 저장소 화면은 머리글 아래 회색 띠(탭)까지 붙어야 해서 바깥 여백을 두지 않는다. 나머지 화면은 여백을 둔다.
  const bare = /^\/repos\/[^/]+\/[^/]+$/.test(loc.pathname) || loc.pathname === '/' || loc.pathname === '/issues' || loc.pathname === '/pulls' || loc.pathname.startsWith('/guides');

  return (
    <div style={{ minHeight: '100vh', background: '#fff' }}>
      <header ref={header} style={{ position: 'sticky', top: 0, zIndex: 100, background: gh.subtle, borderBottom: bare && loc.pathname.startsWith('/repos/') ? 'none' : `1px solid ${gh.border}`, padding: '12px 16px', display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
        <Button aria-label="Open global navigation" style={iconBtn} icon={<MenuOutlined />} onClick={() => (docked ? setPinned((v) => !v) : setDrawer(true))} />
        <Link to="/" aria-label="assetGit home" style={{ width: 32, height: 32, borderRadius: 8, background: gh.fg, color: '#fff', display: 'inline-flex', alignItems: 'center', justifyContent: 'center', fontWeight: 700, fontSize: 13 }}>aG</Link>
        <Context path={loc.pathname} />
        <div style={{ flex: 1 }} />
        <Select
          size="middle" style={{ width: 180 }} placeholder="All systems" allowClear
          value={systemId ?? undefined} onChange={(v) => setSystem(v ?? null)} loading={systems.isLoading}
          options={(systems.data ?? []).map((s) => ({ value: s.systemId, label: s.name }))}
          notFoundContent={systems.isError ? (systems.error as Error).message : 'No systems'}
        />
        <Input
          ref={search} style={{ width: 280 }} prefix={<SearchOutlined style={{ color: gh.muted }} />}
          placeholder="Type / to search" allowClear
          onPressEnter={(e) => { const v = (e.target as HTMLInputElement).value.trim(); go(v ? `/repos?q=${encodeURIComponent(v)}` : '/repos'); }}
        />
        {createItems.length > 0 && (
          <Dropdown menu={{ items: createItems, onClick: (e) => go(e.key) }} trigger={['click']}>
            <Button aria-label="Create new" style={{ ...iconBtn, width: 48 }}><PlusOutlined /> ▾</Button>
          </Dropdown>
        )}
        <Button aria-label="Your issues" title="Your issues" style={iconBtn} icon={<ExclamationCircleOutlined />} onClick={() => go('/issues')} />
        <Button aria-label="Your pull requests" title="Your pull requests" style={iconBtn} icon={<PullRequestOutlined />} onClick={() => go('/pulls')} />
        <Badge dot={!!unread.data?.new || !!newNotices} color={newNotices ? 'orange' : gh.accent} offset={[-4, 4]}>
          <Button aria-label="Notifications" title="Notifications" style={iconBtn} icon={<BellOutlined />} onClick={() => go('/notifications')} />
        </Badge>
        <Button aria-label="Git Guides" title="Git Guides (opens in a new window)" style={iconBtn} icon={<ReadOutlined />}
          onClick={() => window.open('/guides', '_blank', 'noopener')} />
        <Dropdown menu={{ items: accountItems, onClick: (e) => (e.key === 'logout' ? logout() : go(e.key)) }} trigger={['click']}>
          <button type="button" aria-label={`Account menu for ${who}`} style={{ width: 32, height: 32, borderRadius: '50%', border: 0, background: gh.done, color: '#fff', fontWeight: 600, fontSize: 12, cursor: 'pointer' }}>
            {who.slice(0, 2).toUpperCase()}
          </button>
        </Dropdown>
      </header>
      <Drawer
        open={drawer && !docked} onClose={() => setDrawer(false)} placement="left" width={320}
        title={<span style={{ width: 32, height: 32, borderRadius: 8, background: gh.fg, color: '#fff', display: 'inline-flex', alignItems: 'center', justifyContent: 'center', fontWeight: 700, fontSize: 13 }}>aG</span>}
        styles={{ body: { padding: '8px 8px 8px 16px' } }}
      >
        <SideNav items={globalItems} active={active} onSelect={(k) => { setDrawer(false); pick(k); }} />
      </Drawer>
      <div style={{ display: 'flex', alignItems: 'flex-start' }}>
        {panel && (
          <aside style={{ width: 240, flex: '0 0 240px', position: 'sticky', top: hdr, maxHeight: `calc(100vh - ${hdr}px)`, overflowY: 'auto', borderRight: `1px solid ${gh.border}`, padding: '8px 8px 16px 12px', alignSelf: 'flex-start', minHeight: `calc(100vh - ${hdr}px)`, boxSizing: 'border-box' }}>
            <SideNav items={globalItems} active={active} onSelect={(k) => pick(k)} />
          </aside>
        )}
        <div style={{ flex: 1, minWidth: 0 }}>
          {loc.pathname !== '/' && <div style={{ position: 'sticky', top: hdr, zIndex: 90, background: '#fff' }}><Breadcrumbs crumbs={crumbsFromTrail(trail, loc.pathname, menuLabels)} /></div>}
          <main style={bare ? undefined : { padding: 24, maxWidth: 1280, margin: '0 auto' }}>
            <Outlet />
          </main>
        </div>
      </div>
    </div>
  );
}
