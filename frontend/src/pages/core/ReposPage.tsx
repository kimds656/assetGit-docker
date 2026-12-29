import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Input, Modal, Space, Table, Typography } from 'antd';
import { useEffect, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { api } from '../../api/client';
import { enc, g } from '../../api/gitea';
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
  const [removing, setRemoving] = useState<string | null>(null);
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
          ...(isPortalAdmin(user) ? [{ title: '', width: 160, render: (_: unknown, r: Repo) => (
            <Space onClick={(e) => e.stopPropagation()}>
              <Button size="small" onClick={() => nav(`/repos/${r.full_name}?tab=settings`)}>Settings</Button>
              <Button size="small" danger onClick={() => setRemoving(r.full_name)}>Delete</Button>
            </Space>) }] : []),
        ]}
      />
      {removing && <DeleteRepoModal fullName={removing} onClose={() => setRemoving(null)} />}
    </>
  );
}

/** 저장소 삭제(포털 관리자). 저장소 이름 전체(조직/이름)를 쳐야 삭제. 위키·이슈·릴리스도 함께 지워진다. */
function DeleteRepoModal({ fullName, onClose }: { fullName: string; onClose: () => void }) {
  const [typed, setTyped] = useState('');
  const qc = useQueryClient();
  const { message } = App.useApp();
  const [owner, name] = fullName.split('/');
  const remove = useMutation({
    mutationFn: () => g.del(`/repos/${enc(owner)}/${enc(name)}`, undefined, { admin: true }),
    onSuccess: () => { message.success(`Deleted ${fullName}.`); qc.invalidateQueries({ queryKey: ['repos'] }); onClose(); },
  });
  return (
    <Modal open width={560} title={`Delete repository ${fullName}`} onCancel={onClose} okText="Delete this repository"
      okButtonProps={{ danger: true, disabled: typed !== fullName }} confirmLoading={remove.isPending} onOk={() => remove.mutate()}>
      <Space direction="vertical" style={{ width: '100%' }}>
        <Typography.Paragraph style={{ margin: 0 }}>There is no going back. Its code, wiki, issues, pull requests and releases are deleted too.</Typography.Paragraph>
        <div>Type <Typography.Text code>{fullName}</Typography.Text> to confirm:</div>
        <Input value={typed} onChange={(e) => setTyped(e.target.value)} placeholder={fullName} autoFocus />
        {remove.isError && <Alert type="error" showIcon message={(remove.error as Error).message} />}
      </Space>
    </Modal>
  );
}
