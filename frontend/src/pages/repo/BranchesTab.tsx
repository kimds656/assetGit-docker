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
    onSuccess: (_, name) => { message.success(`${name} 브랜치를 지웠습니다.`); refresh(); },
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
              {b.name === defaultBranch && <Label color={gh.accent}>기본</Label>}
              {b.protected && <Tooltip title="보호 브랜치: 직접 push 불가, PR·승인으로만 병합"><Label color={gh.attention}>보호</Label></Tooltip>}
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
                    PR 만들기
                  </Button>
                )}
                {props.canWrite && !fixed && !b.protected && (
                  <Popconfirm title={`${b.name} 브랜치를 지울까요?`} description="병합하지 않은 커밋은 이 브랜치에만 있습니다." okText="지우기" okButtonProps={{ danger: true }}
                    onConfirm={() => remove.mutate(b.name)}>
                    <Button size="small" danger type="text" loading={remove.isPending && remove.variables === b.name}>지우기</Button>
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
            { value: 'overview', label: '개요' },
            { value: 'yours', label: `내 브랜치 ${lists.yours.length}` },
            { value: 'active', label: `활성 ${lists.active.length}` },
            { value: 'stale', label: `오래됨 ${lists.stale.length}` },
            { value: 'all', label: `전체 ${lists.all.length}` },
          ]} />
        <Space>
          <Input.Search placeholder="브랜치 검색" allowClear onChange={(e) => setQ(e.target.value)} style={{ width: 240 }} />
          {props.canWrite && <GreenButton onClick={() => setCreating(true)}>새 브랜치</GreenButton>}
        </Space>
      </Space>

      {view === 'overview' ? (
        <>
          <Box title="기본 브랜치">{table(def ? filter([def]) : [], '기본 브랜치가 없습니다(빈 저장소)')}</Box>
          <Box title="내 브랜치" extra={lists.yours.length > 5 && <a onClick={() => setView('yours')}>모두 보기</a>}>{table(filter(lists.yours).slice(0, 5), '최근 커밋한 브랜치가 없습니다')}</Box>
          <Box title="활성 브랜치" extra={lists.active.length > 5 && <a onClick={() => setView('active')}>모두 보기</a>}>{table(filter(lists.active).slice(0, 5), `최근 ${STALE_DAYS}일 안에 커밋한 브랜치가 없습니다`)}</Box>
        </>
      ) : (
        <Box title={{ yours: '내 브랜치', active: '활성 브랜치', stale: `오래된 브랜치 (${STALE_DAYS}일 넘게 커밋 없음)`, all: '모든 브랜치' }[view]}>
          {table(filter(lists[view]), '브랜치가 없습니다')}
        </Box>
      )}

      <NewBranchModal open={creating} onClose={() => setCreating(false)} base={base} branches={sorted} defaultFrom={sorted.some((b) => b.name === 'dev') ? 'dev' : defaultBranch}
        onCreated={(n) => { setCreating(false); refresh(); message.success(`${n} 브랜치를 만들었습니다.`); }} />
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
    <Modal title="새 브랜치 만들기" open={props.open} onCancel={props.onClose} destroyOnClose
      footer={[<Button key="c" onClick={props.onClose}>취소</Button>, <GreenButton key="o" loading={create.isPending} onClick={() => form.submit()}>브랜치 만들기</GreenButton>]}>
      {create.isError && <Alert type="error" message={(create.error as Error).message} style={{ marginBottom: 12 }} />}
      <Form form={form} layout="vertical" requiredMark={false} initialValues={{ prefix: 'feature/', from: props.defaultFrom }} onFinish={(v) => create.mutate(v)}>
        <Form.Item label="새 브랜치 이름" required
          extra="작업은 feature/SR번호-설명, 결함은 fix/, 운영 긴급은 hotfix/(main 에서), 출시 준비는 release/버전">
          <Space.Compact style={{ width: '100%' }}>
            <Form.Item name="prefix" noStyle><Select style={{ width: 120 }} options={PREFIXES.map((p) => ({ value: p, label: p }))} /></Form.Item>
            <Form.Item name="rest" noStyle rules={[{ required: true, message: '이름을 넣으세요' }, { pattern: /^[A-Za-z0-9][A-Za-z0-9._-]{0,80}(\/[A-Za-z0-9._-]{1,80})?$/, message: '영문·숫자·. _ - 만' }]}>
              <Input placeholder="SR-1234-acct-inquiry" />
            </Form.Item>
          </Space.Compact>
        </Form.Item>
        <Form.Item name="from" label="원본 (여기서 갈라짐)" rules={[{ required: true }]}
          extra={prefix === 'hotfix/' ? '운영 긴급 수정은 main 에서 갈라집니다.' : undefined}>
          <Select showSearch options={props.branches.map((b) => ({ value: b.name, label: b.name }))} />
        </Form.Item>
        {rest && (
          <Typography.Text type="secondary">
            개발 PC: <Typography.Text code copyable>{`git fetch origin && git switch ${prefix}${rest.trim()}`}</Typography.Text>
          </Typography.Text>
        )}
      </Form>
    </Modal>
  );
}
