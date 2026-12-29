import { ArrowLeftOutlined } from '@ant-design/icons';
import { Button } from 'antd';
import { Fragment } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { gh } from '../theme';

/** 경로 조각 → 화면 이름(왼쪽 메뉴 이름과 맞춤). */
const LABEL: Record<string, string> = {
  repos: 'Repositories', orgs: 'Organizations', issues: 'Issues', pulls: 'Pull requests', notifications: 'Notifications',
  guides: 'Git Guides', settings: 'Settings', admin: 'Administration', systems: 'Target systems', users: 'Users',
  site: 'Gitea site admin', 'gitea-server': 'Gitea server', 'db-connections': 'DB connections', 'db-environments': 'DB environments',
  new: 'New', upload: 'Upload', commits: 'Commits', ext: 'Database', locks: 'Object locks',
};

interface Crumb { label: string; to?: string }

/** 주소에서 위치 표시를 만든다. to 가 없는 조각은 화면이 없는 묶음(예: Administration). */
export function crumbsFor(path: string): Crumb[] {
  const p = path.split('/').filter(Boolean).map(decodeURIComponent);
  const out: Crumb[] = [{ label: 'Home', to: '/' }];
  if (p[0] === 'repos' && p.length >= 3) {
    const [, owner, repo, kind, id] = p;
    out.push({ label: 'Repositories', to: '/repos' }, { label: owner, to: `/orgs/${owner}` }, { label: repo, to: `/repos/${owner}/${repo}` });
    if (kind === 'pulls' && id === 'new') out.push({ label: 'Pull requests' }, { label: 'New' });
    else if (kind === 'pulls' || kind === 'issues') out.push({ label: LABEL[kind] }, { label: `#${id}` });
    else if (kind === 'commits') out.push({ label: 'Commits' }, { label: (id ?? '').slice(0, 10) });
    else if (kind) out.push({ label: LABEL[kind] ?? kind });
    return out;
  }
  if (p[0] === 'admin') {
    out.push({ label: 'Administration' });
    if (p[1]) out.push({ label: p[1] === 'orgs' ? 'Manage organizations' : (LABEL[p[1]] ?? p[1]), to: `/admin/${p[1]}` });
    return out;
  }
  if (p[0] === 'ext') return [...out, { label: 'Database' }, { label: LABEL[p[2]] ?? p[2] ?? '' }];
  let acc = '';
  p.forEach((s) => { acc += `/${encodeURIComponent(s)}`; out.push({ label: LABEL[s] ?? s, to: acc }); });
  return out;
}

/** 각 화면 위: ← 뒤로 · Home › 묶음 › 화면 › 세부. 마지막 조각은 지금 화면이라 글로만. */
export default function Breadcrumbs() {
  const loc = useLocation();
  const nav = useNavigate();
  const crumbs = crumbsFor(loc.pathname);
  // 바로 이 화면으로 들어왔으면(브라우저 기록 없음) 뒤로 = 한 단계 위 화면
  const parent = [...crumbs.slice(0, -1)].reverse().find((c) => c.to)?.to ?? '/';
  const back = () => (loc.key === 'default' ? nav(parent) : nav(-1));
  return (
    <nav aria-label="Breadcrumb" style={{ display: 'flex', alignItems: 'center', gap: 8, padding: '8px 24px', borderBottom: `1px solid ${gh.border}`, fontSize: 13, color: gh.muted, flexWrap: 'wrap' }}>
      <Button size="small" type="text" icon={<ArrowLeftOutlined />} onClick={back} aria-label="Back" title="Back" />
      {crumbs.map((c, i) => {
        const last = i === crumbs.length - 1;
        return (
          <Fragment key={i}>
            {i > 0 && <span style={{ color: gh.border }}>›</span>}
            {last || !c.to
              ? <span style={{ color: last ? gh.fg : gh.muted, fontWeight: last ? 600 : 400 }}>{c.label}</span>
              : <Link to={c.to} style={{ color: gh.accent }}>{c.label}</Link>}
          </Fragment>
        );
      })}
    </nav>
  );
}
