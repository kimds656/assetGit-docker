import { Alert, Empty, Input, Pagination, Spin } from 'antd';
import { ExclamationCircleOutlined, PullRequestOutlined } from '@ant-design/icons';
import { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { GIssue, useGList } from '../../api/gitea';
import { Count, SideNav, SidebarLayout } from '../../layout/GhNav';
import { gh } from '../../theme';
import { ago, plural } from '../../util/format';
import { LabelTag } from '../repo/IssuesTab';

type Kind = 'issues' | 'pulls';
interface Found extends GIssue { repository?: { full_name: string } }

/** 모든 저장소의 내 이슈·PR(GitHub 머리글의 Issues·Pull requests 화면). Gitea 이슈 검색 API. */
export default function MyIssuesPage({ kind }: { kind: Kind }) {
  const [sp, setSp] = useSearchParams();
  const filter = sp.get('filter') ?? 'created';
  const state = sp.get('state') ?? 'open';
  const [q, setQ] = useState(sp.get('q') ?? '');
  const page = Number(sp.get('page') ?? '1');
  const set = (k: string, v: string) => { const n = new URLSearchParams(sp); n.set(k, v); if (k !== 'page') n.delete('page'); setSp(n); };
  const p = new URLSearchParams({ type: kind, state, page: String(page), limit: '25', [filter]: 'true' });
  if (sp.get('q')) p.set('q', sp.get('q')!);
  const list = useGList<Found>(`/repos/issues/search?${p}`);
  const pulls = kind === 'pulls';
  const items = pulls
    ? [{ key: 'created', label: 'Created' }, { key: 'assigned', label: 'Assigned' }, { key: 'mentioned', label: 'Mentioned' }, { key: 'review_requested', label: 'Review requests' }]
    : [{ key: 'created', label: 'Created' }, { key: 'assigned', label: 'Assigned' }, { key: 'mentioned', label: 'Mentioned' }];
  const title = pulls ? 'Pull requests' : 'Issues';
  return (
    <SidebarLayout side={<SideNav title={title} items={items} active={filter} onSelect={(k) => set('filter', k)} />}>
      <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        <Input.Search value={q} onChange={(e) => setQ(e.target.value)} onSearch={(v) => set('q', v)} allowClear
          placeholder={`Search all ${title.toLowerCase()}`} addonBefore={`is:${pulls ? 'pr' : 'issue'} is:${state} ${filter}:@me`} />
        <section style={{ border: `1px solid ${gh.border}`, borderRadius: 6, overflow: 'hidden' }}>
          <div style={{ background: gh.subtle, borderBottom: `1px solid ${gh.border}`, padding: '10px 16px', display: 'flex', gap: 16 }}>
            {(['open', 'closed'] as const).map((s) => (
              <a key={s} onClick={() => set('state', s)} style={{ color: state === s ? gh.fg : gh.muted, fontWeight: state === s ? 600 : 400 }}>
                {s === 'open' ? 'Open' : 'Closed'}
              </a>
            ))}
            <span style={{ flex: 1 }} />
            {list.data && <Count n={list.data.total} />}
          </div>
          {list.isError && <Alert type="error" message={(list.error as Error).message} style={{ margin: 12 }} />}
          {list.isLoading && <Spin style={{ display: 'block', margin: 24 }} />}
          {list.data && !list.data.items.length && <Empty style={{ margin: 32 }} description={`No ${title.toLowerCase()} matched your search`} />}
          {list.data?.items.map((it) => {
            const repo = it.repository?.full_name ?? '';
            return (
              <div key={it.id} style={{ display: 'flex', gap: 12, padding: '10px 16px', borderBottom: `1px solid ${gh.border}` }}>
                <span style={{ color: it.state === 'open' ? '#1a7f37' : gh.done, marginTop: 2 }}>{pulls ? <PullRequestOutlined /> : <ExclamationCircleOutlined />}</span>
                <div style={{ flex: 1, minWidth: 0 }}>
                  <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', alignItems: 'center' }}>
                    <Link to={`/repos/${repo}`} style={{ color: gh.muted }}>{repo}</Link>
                    <Link to={`/repos/${repo}/${pulls ? 'pulls' : 'issues'}/${it.number}`} style={{ color: gh.fg, fontWeight: 600, fontSize: 16 }}>{it.title}</Link>
                    {it.labels.map((l) => <LabelTag key={l.id} l={l} />)}
                  </div>
                  <div style={{ color: gh.muted, fontSize: 12, marginTop: 4 }}>#{it.number} opened {ago(it.created_at)} by {it.user.login}</div>
                </div>
                {it.comments > 0 && <span style={{ color: gh.muted, fontSize: 12 }}>{plural(it.comments, 'comment')}</span>}
              </div>
            );
          })}
        </section>
        {(list.data?.total ?? 0) > 25 && <Pagination align="center" current={page} pageSize={25} total={list.data?.total} onChange={(n) => set('page', String(n))} showSizeChanger={false} />}
      </div>
    </SidebarLayout>
  );
}
