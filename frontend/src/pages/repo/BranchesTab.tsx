import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Empty, Form, Input, Modal, Popconfirm, Radio, Select, Space, Table, Tooltip, Typography } from 'antd';
import { useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { del, post } from '../../api/client';
import { useSession } from '../../store/session';
import { Box, GreenButton, Label, gh } from '../../theme';
import { ago, firstLine } from '../../util/format';

export interface Branch {
  name: string;
  protected: boolean;
  commit: { id: string; message: string; timestamp: string; author?: { name: string; username?: string } };
}

const STALE_DAYS = 90; // GitHub 와 같이 3개월
const PREFIXES = ['feature/', 'fix/', 'hotfix/', 'release/'];
const FIXED = ['dev', 'main'];
type View = 'overview' | 'yours' | 'active' | 'stale' | 'all';

/** SCM-130 브랜치(GitHub Branches): 개요·내 브랜치·활성·오래됨·전체, 새 브랜치, 지우기, PR 만들기. */
export default function BranchesTab(props: {
  owner: string; repo: string; branches: Branch[]; loading: boolean; defaultBranch?: string; canWrite: boolean; onOpen: (r: string) => void;
}) {
  const { owner, repo, branches, defaultBranch } = props;
  const base = `/repos/${owner}/${repo}`;
  const me = useSession((s) => s.user?.giteaUsername);
  const { message } = App.useApp();
  const qc = useQueryClient();
  const nav = useNavigate();
  const [view, setView] = useState<View>('overview');
  const [q, setQ] = useState('');
  const [creating, setCreating] = useState(false);

  const refresh = () => qc.invalidateQueries({ queryKey: ['branches', owner, repo] });
  const remove = useMutation({
    mutationFn: (name: string) => del(`${base}/branches?name=${encodeURIComponent(name)}`),
    onSuccess: (_, name) => { message.success(`Deleted branch ${name}.`); refresh(); },
    onError: (e: Error) => message.error(e.message),
  });

  const sorted = useMemo(() => [...branches].sort((a, b) => b.commit.timestamp.localeCompare(a.commit.timestamp)), [branches]);
  const staleBefore = Date.now() - STALE_DAYS * 86400_000;
  const isStale = (b: Branch) => new Date(b.commit.timestamp).getTime() < staleBefore;
  const others = sorted.filter((b) => b.name !== defaultBranch);
  const lists: Record<Exclude<View, 'overview'>, Branch[]> = {
    yours: others.filter((b) => b.commit.author?.username === me),
    active: others.filter((b) => !isStale(b)),
    stale: others.filter(isStale),
    all: sorted,
  };
  const filter = (l: Branch[]) => (q ? l.filter((b) => b.name.toLowerCase().includes(q.toLowerCase())) : l);
  const def = sorted.find((b) => b.name === defaultBranch);

  const table = (rows: Branch[], empty: string) => (
    <Table<Branch>
      rowKey="name"
      size="middle"
      showHeader={false}
      loading={props.loading}
      dataSource={rows}
      pagination={rows.length > 30 ? { pageSize: 30 } : false}
      locale={{ emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={empty} /> }}
      columns={[
        {
          render: (_, b) => (
            <Space size={6} wrap>
              <a onClick={() => props.onOpen(b.name)} style={{ fontFamily: gh.mono, fontSize: 13, padding: '2px 6px', background: '#ddf4ff', borderRadius: 6 }}>{b.name}</a>
              {b.name === defaultBranch && <Label color={gh.accent}>Default</Label>}
              {b.protected && <Tooltip title="Protected branch: no direct pushes; merges only through approved pull requests"><Label color={gh.attention}>Protected</Label></Tooltip>}
            </Space>
          ),
        },
        {
          width: '42%',
          render: (_, b) => (
            <Typography.Text type="secondary" ellipsis style={{ maxWidth: 420 }}>
              {ago(b.commit.timestamp)} · {b.commit.author?.username ?? b.commit.author?.name} · {firstLine(b.commit.message)}
            </Typography.Text>
          ),
        },
        {
          width: 210,
          align: 'right',
          render: (_, b) => {
            const fixed = FIXED.includes(b.name) || b.name === defaultBranch;
            return (
              <Space size={4}>
                {!fixed && (
                  <Button size="small" onClick={() => nav(`${base}/pulls/new?head=${encodeURIComponent(b.name)}&title=${encodeURIComponent(firstLine(b.commit.message))}`)}>
                    New pull request
                  </Button>
                )}
                {props.canWrite && !fixed && !b.protected && (
                  <Popconfirm title={`Delete branch ${b.name}?`} description="Unmerged commits exist only on this branch." okText="Delete branch" okButtonProps={{ danger: true }}
                    onConfirm={() => remove.mutate(b.name)}>
                    <Button size="small" danger type="text" loading={remove.isPending && remove.variables === b.name}>Delete</Button>
                  </Popconfirm>
                )}
              </Space>
            );
          },
        },
      ]}
    />
  );

  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Space style={{ width: '100%', justifyContent: 'space-between' }} wrap>
        <Radio.Group value={view} onChange={(e) => setView(e.target.value)} optionType="button" buttonStyle="solid"
          options={[
            { value: 'overview', label: 'Overview' },
            { value: 'yours', label: `Yours ${lists.yours.length}` },
            { value: 'active', label: `Active ${lists.active.length}` },
            { value: 'stale', label: `Stale ${lists.stale.length}` },
            { value: 'all', label: `All ${lists.all.length}` },
          ]} />
        <Space>
          <Input.Search placeholder="Search branches..." allowClear onChange={(e) => setQ(e.target.value)} style={{ width: 240 }} />
          {props.canWrite && <GreenButton onClick={() => setCreating(true)}>New branch</GreenButton>}
        </Space>
      </Space>

      {view === 'overview' ? (
        <>
          <Box title="Default">{table(def ? filter([def]) : [], 'No default branch (empty repository)')}</Box>
          <Box title="Your branches" extra={lists.yours.length > 5 && <a onClick={() => setView('yours')}>View more branches</a>}>{table(filter(lists.yours).slice(0, 5), 'You have no recently pushed branches')}</Box>
          <Box title="Active branches" extra={lists.active.length > 5 && <a onClick={() => setView('active')}>View more branches</a>}>{table(filter(lists.active).slice(0, 5), `No branches with commits in the last ${STALE_DAYS} days`)}</Box>
        </>
      ) : (
        <Box title={{ yours: 'Your branches', active: 'Active branches', stale: `Stale branches (no commits in over ${STALE_DAYS} days)`, all: 'All branches' }[view]}>
          {table(filter(lists[view]), 'No branches')}
        </Box>
      )}

      <NewBranchModal open={creating} onClose={() => setCreating(false)} base={base} branches={sorted} defaultFrom={sorted.some((b) => b.name === 'dev') ? 'dev' : defaultBranch}
        onCreated={(n) => { setCreating(false); refresh(); message.success(`Created branch ${n}.`); }} />
    </Space>
  );
}

function NewBranchModal(props: { open: boolean; onClose: () => void; base: string; branches: Branch[]; defaultFrom?: string; onCreated: (name: string) => void }) {
  const [form] = Form.useForm<{ prefix: string; rest: string; from: string }>();
  const prefix = Form.useWatch('prefix', form);
  const rest = Form.useWatch('rest', form);
  const create = useMutation({
    mutationFn: (v: { prefix: string; rest: string; from: string }) => post(`${props.base}/branches`, { name: v.prefix + v.rest.trim(), from: v.from }),
    onSuccess: (_, v) => { form.resetFields(); props.onCreated(v.prefix + v.rest.trim()); },
  });
  return (
    <Modal title="Create a branch" open={props.open} onCancel={props.onClose} destroyOnHidden
      footer={[<Button key="c" onClick={props.onClose}>Cancel</Button>, <GreenButton key="o" loading={create.isPending} onClick={() => form.submit()}>Create new branch</GreenButton>]}>
      {create.isError && <Alert type="error" message={(create.error as Error).message} style={{ marginBottom: 12 }} />}
      <Form form={form} layout="vertical" requiredMark={false} initialValues={{ prefix: 'feature/', from: props.defaultFrom }} onFinish={(v) => create.mutate(v)}>
        <Form.Item label="New branch name" required
          extra="Work: feature/SR-number-description; defects: fix/; production emergencies: hotfix/ (from main); release preparation: release/version">
          <Space.Compact style={{ width: '100%' }}>
            <Form.Item name="prefix" noStyle><Select style={{ width: 120 }} options={PREFIXES.map((p) => ({ value: p, label: p }))} /></Form.Item>
            <Form.Item name="rest" noStyle rules={[{ required: true, message: 'Enter a name' }, { pattern: /^[A-Za-z0-9][A-Za-z0-9._-]{0,80}(\/[A-Za-z0-9._-]{1,80})?$/, message: 'Letters, digits and . _ - only' }]}>
              <Input placeholder="SR-1234-acct-inquiry" />
            </Form.Item>
          </Space.Compact>
        </Form.Item>
        <Form.Item name="from" label="Source (branch from)" rules={[{ required: true }]}
          extra={prefix === 'hotfix/' ? 'Production hotfixes branch from main.' : undefined}>
          <Select showSearch options={props.branches.map((b) => ({ value: b.name, label: b.name }))} />
        </Form.Item>
        {rest && (
          <Typography.Text type="secondary">
            On your PC: <Typography.Text code copyable>{`git fetch origin && git switch ${prefix}${rest.trim()}`}</Typography.Text>
          </Typography.Text>
        )}
      </Form>
    </Modal>
  );
}
