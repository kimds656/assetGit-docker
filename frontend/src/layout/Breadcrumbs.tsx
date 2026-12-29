import { ArrowLeftOutlined } from '@ant-design/icons';
import { Button } from 'antd';
import { Fragment } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { gh } from '../theme';
import { pageTitle } from './pageTitles';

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
    if (p[1]) out.push({ label: p[1] === 'orgs' ? 'Manage organizations' : (LABEL[p[1]] ?? p[1]), to: `/admin/${p[1]}` });
    return out;
  }
  if (p[0] === 'ext') return [...out, { label: 'Database' }, { label: LABEL[p[2]] ?? p[2] ?? '' }];
  let acc = '';
  p.forEach((s) => { acc += `/${encodeURIComponent(s)}`; out.push({ label: pageTitle(acc) ?? LABEL[s] ?? s, to: acc }); });
  return out;
}

/** 한 화면 주소의 이름(위치 표시 한 칸). */
export function labelFor(full: string, menu: Record<string, string>): string {
  const path = full.split('?')[0];
  if (menu[path]) return menu[path];
  const t = pageTitle(path);
  if (t) return t;
  const c = crumbsFor(path);
  return c[c.length - 1].label;
}

/** 지나온 경로 → 위치 표시. 경로가 없으면(주소로 바로 들어옴) 주소로 만든다. */
export function crumbsFromTrail(trail: string[], here: string, menu: Record<string, string>): Crumb[] {
  if (!trail.length || trail[trail.length - 1].split('?')[0] !== here) return crumbsFor(here);
  return [{ label: 'Home', to: '/' }, ...trail.map((t) => ({ label: labelFor(t, menu), to: t }))];
}

/** 각 화면 위: ← 뒤로 · Home › 들어온 메뉴 화면 › … › 지금 화면. 앞 칸은 그 단계로 돌아가는 링크, 마지막 칸은 글로만. */
export default function Breadcrumbs({ crumbs }: { crumbs: Crumb[] }) {
  const nav = useNavigate();
  // 뒤로 = 위치 표시의 바로 앞 단계 화면
  const parent = [...crumbs.slice(0, -1)].reverse().find((c) => c.to)?.to ?? '/';
  const back = () => nav(parent);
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
