import { useQuery } from '@tanstack/react-query';
import { Alert, Input, Space, Table } from 'antd';
import { useEffect, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { api } from '../../api/client';
import { isPortalAdmin, useSession } from '../../store/session';
import { GreenButton } from '../../theme';
import { fmtTime } from '../../util/format';

interface Repo {
  id: number;
  full_name: string;
  description: string;
  updated_at: string;
  default_branch: string;
}
interface Page<T> { items: T[]; total: number }

/** SCM-100 프로젝트 목록. Gitea 가 이 사용자에게 보여 주는 저장소만(Sudo). */
export default function ReposPage() {
  const { systemId, user } = useSession();
  const systems = useQuery({ queryKey: ['systems'], queryFn: () => api<{ systemId: string; giteaOrg: string }[]>('/systems') });
  const org = systems.data?.find((s) => s.systemId === systemId)?.giteaOrg;
  const [sp] = useSearchParams();
  const [q, setQ] = useState(sp.get('q') ?? '');
  useEffect(() => { setQ(sp.get('q') ?? ''); setPage(1); }, [sp]);
  const [page, setPage] = useState(1);
  const params = new URLSearchParams({ page: String(page), limit: '20' });
  if (q) params.set('q', q);
  if (org) params.set('org', org);
  const nav = useNavigate();
  const repos = useQuery({ queryKey: ['repos', q, page, org], queryFn: () => api<Page<Repo>>(`/repos?${params}`) });

  return (
    <>
      <Space style={{ width: '100%', justifyContent: 'space-between', marginBottom: 16 }}>
        <Input.Search key={q} defaultValue={q} placeholder="Find a repository…" allowClear onSearch={(v) => { setQ(v); setPage(1); }} style={{ width: 320 }} />
        {isPortalAdmin(user) && <GreenButton onClick={() => nav('/repos/new')}>New</GreenButton>}
      </Space>
      {repos.isError && <Alert type="error" message={(repos.error as Error).message} style={{ marginBottom: 16 }} />}
      <Table<Repo>
        rowKey="id"
        loading={repos.isLoading}
        dataSource={repos.data?.items}
        pagination={{ current: page, pageSize: 20, total: repos.data?.total, onChange: setPage }}
        onRow={(r) => ({ onClick: () => nav(`/repos/${r.full_name}`), style: { cursor: 'pointer' } })}
        columns={[
          { title: 'Repository', dataIndex: 'full_name', render: (v: string) => <Link to={`/repos/${v}`} onClick={(e) => e.stopPropagation()} style={{ fontWeight: 600 }}>{v}</Link> },
          { title: 'Description', dataIndex: 'description' },
          { title: 'Default branch', dataIndex: 'default_branch', width: 120 },
          { title: 'Updated', dataIndex: 'updated_at', width: 200, render: (v: string) => fmtTime(v) },
        ]}
      />
    </>
  );
}
