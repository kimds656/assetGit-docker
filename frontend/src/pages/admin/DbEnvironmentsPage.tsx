import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Checkbox, Col, Collapse, Form, Input, InputNumber, Modal, Result, Row, Select, Space, Table, Tooltip, Typography } from 'antd';
import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, post } from '../../api/client';
import { g } from '../../api/gitea';
import { useSession } from '../../store/session';
import { Box, GreenButton, Label, gh } from '../../theme';
import { Page, ago } from '../../util/format';
import HistoryResolveButton from './HistoryResolveButton';

interface SystemView { systemId: string; name: string; giteaOrg: string }
interface DbConn {
  connId: number; systemId: string; envCode: string; dbType: string; jdbcUrl: string; username: string; passwordSet: boolean;
  description: string | null; secretPrefix: string | null; syncTarget: string; enabled: boolean;
  lastTestResult: string | null; lastTestAt: string | null; lastSyncAt: string | null; updatedBy: string | null; updatedAt: string | null;
}
interface ProbeResult { ok: boolean; message: string; product?: string; version?: string; user?: string }
interface PersonalItem {
  schema: string; developer: string | null; createdAt: string | null; state: 'READY' | 'CLONE_FAILED' | 'NOT_CLONED' | 'UNTRACKED';
  objects: number; tables: number; synonyms: number; invalid: number; bytes?: number;
  clone?: { result: string; commit: string | null; branch: string | null; at: string | null };
  lastApply?: { result: string; commit: string | null; branch: string | null; by: string | null; at: string | null };
}
interface PersonalRes { available: boolean; ok?: boolean; message?: string; items?: PersonalItem[]; warnings?: string[]; prefix?: string; account?: string }
interface UserOpt { user: { loginName: string; giteaUsername: string | null; displayName: string | null; status: string } }
interface RequestResult { repo: string; pullNumber: number; branch: string; file: string; secret: string; connId: number | null }

/** 용도별 설명. DB_형상관리방안_3단계.md 4A.4 계정 분리와 같다. */
const ENVS: { code: string; title: string; who: string; creatable?: boolean; later?: boolean }[] = [
  { code: 'WORK', title: 'Shared work schema', who: 'db-deploy-dev after merge into dev (approved baseline); source of personal schema copies', creatable: true },
  { code: 'CI', title: 'CI schema', who: 'db-pr workflow (db verify)', creatable: true },
  { code: 'DEV', title: 'Base schema (development deploy)', who: 'db-deploy-dev workflow' },
  { code: 'ADMIN', title: 'Admin account', who: 'db-admin workflow (db/admin scripts)' },
  { code: 'PROD', title: 'Production deploy', who: 'deploy-prod workflow (dedicated repository secrets only)', later: true },
  { code: 'READONLY', title: 'assetGit read-only', who: 'Change history and drift pages', later: true },
];

/** 시스템별 DB 환경(GitHub Settings → Environments 와 같은 모양): 용도별 접속 정보·비밀값 반영·스키마 만들기 요청. */
export default function DbEnvironmentsPage() {
  const sessionSystem = useSession((s) => s.systemId);
  const systems = useQuery({ queryKey: ['systems'], queryFn: () => api<SystemView[]>('/systems') });
  const [systemId, setSystemId] = useState<string | null>(sessionSystem);
  useEffect(() => { if (!systemId && systems.data?.length) setSystemId(systems.data[0].systemId); }, [systemId, systems.data]);
  const sys = systems.data?.find((s) => s.systemId === systemId);
  const list = useQuery({
    queryKey: ['admin', 'db-connections', systemId],
    queryFn: () => api<DbConn[]>(`/admin/db-connections?systemId=${systemId}`),
    enabled: !!systemId,
  });
  const [requesting, setRequesting] = useState<string | null>(null);
  const byEnv = (code: string) => list.data?.find((c) => c.envCode === code);

  return (
    <Space direction="vertical" size="large" style={{ width: '100%', maxWidth: 1200 }}>
      <Space style={{ width: '100%', justifyContent: 'space-between' }} wrap>
        <div>
          <Typography.Title level={3} style={{ margin: 0 }}>DB environments</Typography.Title>
          <Typography.Text type="secondary">
            One connection per purpose. Passwords are stored encrypted and passed to workflows only as Actions secrets (<Typography.Text code>DB_&lt;ENV&gt;_JDBC_URL·USER·PASSWORD</Typography.Text>).
          </Typography.Text>
        </div>
        <Space>
          <Select style={{ width: 240 }} value={systemId ?? undefined} onChange={setSystemId} loading={systems.isLoading}
            options={(systems.data ?? []).map((s) => ({ value: s.systemId, label: `${s.giteaOrg} — ${s.name}` }))} />
          <Button disabled={!sys} onClick={() => setRequesting('ME')}>Request personal schema</Button>
          <GreenButton disabled={!sys} onClick={() => setRequesting('WORK')}>Request new schema</GreenButton>
        </Space>
      </Space>

      {systems.isSuccess && !systems.data?.length && (
        <Alert type="warning" showIcon message="No target system yet"
          description={<>Schemas belong to a target system. Register one first in <Link to="/admin/systems">Administration → Target systems</Link>, then come back here.</>} />
      )}
      {list.isError && <Alert type="error" message={(list.error as Error).message} />}

      {/* 도움말: 기본 닫힘. 진행 상태가 아니라 설명이므로 번호 목록으로만 */}
      <Collapse size="small" items={[{
        key: 'help', label: 'Help — how schemas are created and how the work schema works',
        children: (
          <Row gutter={[24, 12]}>
            <Col xs={24} lg={10}>
              <Typography.Text strong>How a schema is created (every step goes through a PR)</Typography.Text>
              <ol style={{ margin: '8px 0 0', paddingLeft: 20, lineHeight: 1.9 }}>
                <li><b>Request</b> on a card below — the password goes to repository secrets</li>
                <li><b>PR</b> is opened: <Typography.Text code>{'db/admin/A…__create_<schema>.sql'}</Typography.Text></li>
                <li><b>Approve &amp; merge</b> — dba approves, admins merge (protected files)</li>
                <li><b>db-admin</b> workflow runs it with the admin account (DB_ADMIN_*)</li>
                <li>Back here: <b>Test connection</b> and <b>Sync secrets</b> on the card</li>
              </ol>
              <Typography.Text type="secondary">Progress is shown by each card's status: Not registered → Not tested → Connected.</Typography.Text>
            </Col>
            <Col xs={24} lg={14}>
              <Typography.Text strong>Schema model: shared baseline + full personal copies</Typography.Text>
              <Typography.Paragraph style={{ margin: '8px 0 0' }}>
                The shared work schema (<Typography.Text code>{byEnv('WORK')?.username ?? '<BASE>_WORK'}</Typography.Text>) is the <b>approved baseline</b>: it changes only when a PR is merged into dev (db-deploy-dev).
                Each developer's personal schema (<Typography.Text code>{'<BASE>_<ID>'}</Typography.Text>) is a <b>full copy of its structure and code</b>, made once by the personal schema request, plus only the test data the developer loads.
              </Typography.Paragraph>
              <Typography.Paragraph type="secondary" style={{ margin: '8px 0 0' }}>
                On push, <Typography.Text code>db-me</Typography.Text> applies all of the branch's db/ changes (V scripts and objects) to the pusher's personal schema only
                (<Typography.Text code>{'DB_ME_SCHEMA_MAP=<BASE>=<BASE>_{ID}'}</Typography.Text>). Personal accounts can only SELECT from the shared work schema.
                Developers download their connection files in Settings → DB connection and connect the local web app and db tool to their own schema.
              </Typography.Paragraph>
            </Col>
          </Row>
        ),
      }]} />

      {/* 처음 할 것 */}
      <div>
        <Typography.Title level={5} style={{ margin: '0 0 8px' }}>Set up first</Typography.Title>
        <Row gutter={[16, 16]}>
          {ENVS.filter((e) => !e.later).map((e) => (
            <Col key={e.code} xs={24} md={12}>
              <EnvCard env={e} conn={byEnv(e.code)} loading={list.isLoading} noSystem={!sys} onRequest={() => setRequesting(e.code)} />
            </Col>
          ))}
        </Row>
      </div>

      {/* 개인 스키마 현황(관리 계정으로 읽기만) */}
      {sys && <PersonalSchemasBox system={sys} onRequest={() => setRequesting('ME')} />}

      {/* 나중에: 운용 배포·조회 전용 */}
      <div>
        <Typography.Title level={5} style={{ margin: '0 0 8px' }}>Later</Typography.Title>
        <Row gutter={[16, 16]}>
          {ENVS.filter((e) => e.later).map((e) => (
            <Col key={e.code} xs={24} md={12}>
              <EnvCard env={e} conn={byEnv(e.code)} loading={list.isLoading} noSystem={!sys} onRequest={() => setRequesting(e.code)} />
            </Col>
          ))}
        </Row>
      </div>

      {/* 고급 작업: 공용 작업 스키마가 등록된 뒤에만, 기본 닫힘 */}
      {sys && byEnv('WORK') && (
        <Collapse size="small" items={[{ key: 'ops', label: 'Advanced — shared work schema operations (compare, sync, reload, rebuild)', children: <WorkOpsBox system={sys} work={byEnv('WORK')?.username} /> }]} />
      )}

      {sys && (
        <SchemaRequestModal open={!!requesting} env={requesting ?? 'WORK'} system={sys} devConn={byEnv('DEV')} workConn={byEnv('WORK')} existing={requesting && requesting !== 'ME' ? byEnv(requesting) : undefined}
          onClose={() => setRequesting(null)} />
      )}
    </Space>
  );
}

function EnvCard({ env, conn, loading, noSystem, onRequest }: { env: (typeof ENVS)[number]; conn?: DbConn; loading: boolean; noSystem: boolean; onRequest: () => void }) {
  const { message } = App.useApp();
  const qc = useQueryClient();
  const nav = useNavigate();
  const refresh = () => qc.invalidateQueries({ queryKey: ['admin', 'db-connections'] });
  const test = useMutation({
    mutationFn: () => post<ProbeResult>(`/admin/db-connections/${conn!.connId}/test`),
    onSuccess: (r) => { r.ok ? message.success(`Connected: ${r.product} ${r.version} / ${r.user}`) : message.error(`Connection failed: ${r.message}`); refresh(); },
    onError: (e: Error) => message.error(e.message),
  });
  const sync = useMutation({
    mutationFn: () => post<{ target: string; names: string[] }>(`/admin/db-connections/${conn!.connId}/sync`),
    onSuccess: (r) => { message.success(`Synced ${r.names.join(', ')} to ${r.target}`); refresh(); },
    onError: (e: Error) => message.error(e.message),
  });
  const testOk = conn?.lastTestResult?.startsWith('OK');
  const status = !conn ? <Label>Not registered</Label> : !conn.enabled ? <Label>Disabled</Label>
    : conn.lastTestResult == null ? <Label color={gh.attention}>Not tested</Label>
    : testOk ? <Label color={gh.success}>Connected</Label> : <Label color={gh.danger}>Connection failed</Label>;
  const prefix = conn?.secretPrefix ?? `DB_${env.code}`;

  return (
    <Box style={{ height: '100%' }}
      title={<Space><span style={{ fontFamily: gh.mono }}>{env.code}</span><span>{env.title}</span></Space>}
      extra={status}>
      <Typography.Paragraph type="secondary" style={{ marginTop: -4 }}>Used by: {env.who}</Typography.Paragraph>
      {loading ? null : conn ? (
        <Space direction="vertical" size={4} style={{ width: '100%' }}>
          <Typography.Text style={{ fontFamily: gh.mono, fontSize: 12 }} ellipsis>{conn.jdbcUrl}</Typography.Text>
          <Typography.Text>Account <Typography.Text code>{conn.username}</Typography.Text> · password {conn.passwordSet ? 'set' : 'not set'} · {conn.dbType}</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            Actions secrets: {conn.syncTarget === 'NONE' ? 'Not synced' : `${conn.syncTarget} · ${prefix}_JDBC_URL·_USER·_PASSWORD`}
            {conn.lastSyncAt && ` · synced ${ago(conn.lastSyncAt)}`}
          </Typography.Text>
          {conn.lastTestResult && <Typography.Text type="secondary" style={{ fontSize: 12 }} ellipsis>Last tested {ago(conn.lastTestAt)}: {conn.lastTestResult}</Typography.Text>}
          <Space style={{ marginTop: 8 }} wrap>
            <Button size="small" loading={test.isPending} onClick={() => test.mutate()}>Test connection</Button>
            <Button size="small" disabled={conn.syncTarget === 'NONE'} loading={sync.isPending} onClick={() => sync.mutate()}>Sync secrets</Button>
            <Button size="small" onClick={() => nav('/admin/db-connections')}>Edit</Button>
          </Space>
        </Space>
      ) : (
        <Space direction="vertical">
          <Typography.Text type="secondary">No connection configured.</Typography.Text>
          <Space>
            {env.creatable && <Button size="small" disabled={noSystem} title={noSystem ? 'Register a target system first' : undefined} onClick={onRequest}>Request new schema</Button>}
            <Button size="small" disabled={noSystem} title={noSystem ? 'Register a target system first' : undefined} onClick={() => nav('/admin/db-connections')}>{env.creatable ? 'Register existing schema' : 'Register'}</Button>
          </Space>
        </Space>
      )}
    </Box>
  );
}

const STATE: Record<PersonalItem['state'], { text: string; color: string; tip: string }> = {
  READY: { text: 'Ready', color: gh.success, tip: 'Copied from the shared work schema (baseline commit recorded).' },
  CLONE_FAILED: { text: 'Copy failed', color: gh.danger, tip: 'Some objects failed to copy. See the db-admin run log of the request PR.' },
  NOT_CLONED: { text: 'Not copied', color: gh.attention, tip: 'The account exists but has no tables: an old overlay schema, or the request PR is not merged yet. Drop it (db/admin) and request again to get a full copy.' },
  UNTRACKED: { text: 'No copy record', color: gh.attention, tip: 'Has tables but no copy record from db-admin (made by hand or before this feature).' },
};

const size = (b?: number) => (b == null ? '—' : b >= 1 << 30 ? `${(b / (1 << 30)).toFixed(1)} GB` : `${Math.max(1, Math.round(b / (1 << 20)))} MB`);

/** 개인 스키마 현황: 관리 계정으로 딕셔너리·db 도구 이력만 읽는다. */
function PersonalSchemasBox({ system, onRequest }: { system: SystemView; onRequest: () => void }) {
  const q = useQuery({ queryKey: ['admin', 'personal-schemas', system.systemId], queryFn: () => api<PersonalRes>(`/admin/db-schemas/personal?systemId=${system.systemId}`) });
  const d = q.data;
  return (
    <Box title="Personal schemas" extra={<Space><Button size="small" loading={q.isFetching} onClick={() => q.refetch()}>Refresh</Button><Button size="small" onClick={onRequest}>Request personal schema</Button></Space>}>
      <Typography.Paragraph type="secondary" style={{ marginTop: -4 }}>
        One per developer: a full copy of the shared work schema's structure and code, plus the developer's own test data. Read with the ADMIN connection{d?.account ? <> (<Typography.Text code>{d.account}</Typography.Text>)</> : ''}.
      </Typography.Paragraph>
      {q.isError && <Alert type="error" showIcon message={(q.error as Error).message} />}
      {d && !d.available && <Alert type="info" showIcon message={d.message} />}
      {d?.available && d.ok === false && <Alert type="error" showIcon message={d.message} />}
      {d?.warnings?.map((w) => <Alert key={w} type="warning" showIcon message={w} style={{ marginBottom: 8 }} />)}
      {d?.available && d.ok !== false && (
        <Table<PersonalItem> rowKey="schema" size="small" pagination={false} dataSource={d.items ?? []}
          locale={{ emptyText: `No personal schemas yet (${d.prefix}_<ID>)` }}
          columns={[
            { title: 'Schema', render: (_, r) => <Typography.Text style={{ fontFamily: gh.mono }}>{r.schema}</Typography.Text> },
            { title: 'Developer', render: (_, r) => r.developer ?? <Typography.Text type="secondary">—</Typography.Text> },
            { title: 'State', render: (_, r) => <Tooltip title={STATE[r.state].tip}><span><Label color={STATE[r.state].color}>{STATE[r.state].text}</Label></span></Tooltip> },
            { title: 'Baseline', render: (_, r) => (r.clone ? <Tooltip title={`Copied ${r.clone.at ?? ''}`}><Typography.Text code>{(r.clone.commit ?? '').slice(0, 8) || '—'}</Typography.Text> {r.clone.at && <Typography.Text type="secondary">{ago(r.clone.at)}</Typography.Text>}</Tooltip> : '—') },
            { title: 'Objects', render: (_, r) => <span>{r.tables} tables · {r.objects} total{r.invalid > 0 && <> · <Typography.Text type="danger">{r.invalid} invalid</Typography.Text></>}</span> },
            { title: 'Size', render: (_, r) => size(r.bytes) },
            { title: 'Last push (db-me)', render: (_, r) => (r.lastApply ? <Tooltip title={`${r.lastApply.by ?? ''} · ${r.lastApply.result}`}><span>{r.lastApply.branch} <Typography.Text type="secondary">{ago(r.lastApply.at)}</Typography.Text></span></Tooltip> : '—') },
          ]} />
      )}
    </Box>
  );
}

interface ReqForm { envCode: string; schemaName: string; repo: string; baseBranch: string; tablespace?: string; quotaMb?: number; developer?: string; password: string; password2: string; register: boolean; jdbcUrl?: string; sharedSchema?: string }

/** 10~30자, 영문으로 시작, 영문·숫자·_ (서버 규칙과 같음). */
function genPassword() {
  const a = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz';
  const all = a + '23456789_';
  const buf = new Uint32Array(20);
  crypto.getRandomValues(buf);
  return a[buf[0] % a.length] + Array.from(buf.slice(1), (n) => all[n % all.length]).join('');
}

function SchemaRequestModal(props: { open: boolean; env: string; system: SystemView; devConn?: DbConn; workConn?: DbConn; existing?: DbConn; onClose: () => void }) {
  const [form] = Form.useForm<ReqForm>();
  const qc = useQueryClient();
  const env = Form.useWatch('envCode', form) ?? props.env;
  const register = Form.useWatch('register', form);
  const repos = useQuery({ queryKey: ['repos', 'org', props.system.giteaOrg], queryFn: () => api<Page<{ name: string }>>(`/repos?org=${props.system.giteaOrg}&limit=50`), enabled: props.open });
  const req = useMutation({
    mutationFn: (v: ReqForm) => post<RequestResult>('/admin/db-schemas/request', {
      systemId: props.system.systemId, envCode: v.envCode, schemaName: v.schemaName, repo: v.repo, baseBranch: v.baseBranch,
      tablespace: v.tablespace, password: v.password, jdbcUrl: v.register && v.envCode !== 'ME' ? v.jdbcUrl : null, dbType: props.devConn?.dbType ?? 'TIBERO',
      sharedSchema: v.envCode === 'ME' ? v.sharedSchema : null,
      quotaMb: v.envCode === 'ME' && v.tablespace ? v.quotaMb ?? null : null,
    }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin', 'db-connections'] }),
  });
  const org = props.system.giteaOrg.toUpperCase();
  const me = useSession((s) => s.user?.giteaUsername ?? '');
  const users = useQuery({ queryKey: ['admin', 'users'], queryFn: () => api<{ users: UserOpt[] }>('/admin/users'), enabled: props.open && env === 'ME' });
  const nameFor = (id: string) => `${org}_${String(id).toUpperCase().replace(/[^A-Z0-9_]/g, '_')}`;
  const defaultName = (e: string) => (e === 'ME' ? nameFor(me) : `${org}_${e}`);
  const close = () => { req.reset(); form.resetFields(); props.onClose(); };

  return (
    <Modal title={props.env === 'ME' ? 'Request personal schema' : 'Request new schema'} open={props.open} onCancel={close} width={680} destroyOnHidden
      footer={req.data ? [<Button key="c" onClick={close}>Close</Button>] : [<Button key="c" onClick={close}>Cancel</Button>, <GreenButton key="o" loading={req.isPending} onClick={() => form.submit()}>Create PR</GreenButton>]}>
      {req.data ? (
        <Result status="success" title={`Created PR #${req.data.pullNumber}`}
          subTitle={<>DBA approves → merge to dev → the db-admin workflow creates it. The password was saved to the repository secret <Typography.Text code>{req.data.secret}</Typography.Text>.</>}
          extra={<Link to={`/repos/${req.data.repo}/pulls/${req.data.pullNumber}`} onClick={close}>Open PR</Link>}>
          <Typography.Text type="secondary" style={{ fontFamily: gh.mono, fontSize: 12 }}>{req.data.file}</Typography.Text>
        </Result>
      ) : (
        <>
          {req.isError && <Alert type="error" message={(req.error as Error).message} style={{ marginBottom: 12 }} />}
          {props.existing && <Alert type="warning" showIcon style={{ marginBottom: 12 }} message={`A ${props.env} connection already exists (${props.existing.username}). Registering a connection will overwrite it.`} />}
          <Form form={form} layout="vertical" requiredMark={false} onFinish={(v) => req.mutate(v)}
            initialValues={{ envCode: props.env, schemaName: defaultName(props.env), sharedSchema: props.workConn?.username?.toUpperCase() ?? `${org}_WORK`, baseBranch: 'dev', register: true, jdbcUrl: props.devConn?.jdbcUrl, password: '', password2: '' }}>
            <Row gutter={12}>
              <Col span={8}>
                <Form.Item name="envCode" label="Purpose">
                  <Select options={[{ value: 'WORK', label: 'WORK shared work' }, { value: 'CI', label: 'CI schema' }, { value: 'ME', label: 'ME personal schema' }, { value: 'SNAP', label: 'SNAP production data load' }, { value: 'RO', label: 'RO developer read-only' }]}
                    onChange={(v) => form.setFieldValue('schemaName', defaultName(v))} />
                </Form.Item>
              </Col>
              <Col span={8}>
                <Form.Item name="schemaName" label="Schema (account) name" rules={[{ required: true }, { pattern: /^[A-Z][A-Z0-9_]{1,29}$/, message: 'Uppercase letters, digits and _' }]}
                  normalize={(v: string) => v?.toUpperCase()}>
                  <Input style={{ fontFamily: gh.mono }} />
                </Form.Item>
              </Col>
              <Col span={8}>
                <Form.Item name="tablespace" label="Default tablespace (optional)" normalize={(v: string) => v?.toUpperCase()}>
                  <Input style={{ fontFamily: gh.mono }} placeholder="DBA can set this in the PR" />
                </Form.Item>
              </Col>
            </Row>
            <Row gutter={12}>
              <Col span={16}>
                <Form.Item name="repo" label="Repository for the script (one with db/)" rules={[{ required: true, message: 'Select a repository' }]}>
                  <Select loading={repos.isLoading} showSearch options={(repos.data?.items ?? []).map((r) => ({ value: r.name, label: `${props.system.giteaOrg}/${r.name}` }))} />
                </Form.Item>
              </Col>
              <Col span={8}>
                <Form.Item name="baseBranch" label="PR base branch"><Input style={{ fontFamily: gh.mono }} /></Form.Item>
              </Col>
            </Row>
            <Form.Item label="Password" required extra="10–30 characters: letters, digits and _, starting with a letter. Never written to files or the PR; only saved as a repository Actions secret.">
              <Space.Compact style={{ width: '100%' }}>
                <Form.Item name="password" noStyle rules={[{ required: true, message: 'Enter a password' }, { pattern: /^[A-Za-z][A-Za-z0-9_]{9,29}$/, message: 'Does not match the rules' }]}>
                  <Input.Password autoComplete="new-password" />
                </Form.Item>
                <Button onClick={() => { const p = genPassword(); form.setFieldsValue({ password: p, password2: p }); }}>Generate</Button>
              </Space.Compact>
            </Form.Item>
            <Form.Item name="password2" label="Confirm password" dependencies={['password']}
              rules={[({ getFieldValue }) => ({ validator: (_, v) => (v === getFieldValue('password') ? Promise.resolve() : Promise.reject(new Error('Passwords do not match'))) })]}>
              <Input.Password autoComplete="new-password" />
            </Form.Item>
            {env === 'ME' ? (
              <>
                <Alert type="info" showIcon style={{ marginBottom: 12 }}
                  message="Personal schema: full structure copy of the shared work schema"
                  description={<>After approval and merge, db-admin creates the account and copies every table (keys, constraints), index, sequence, view and code object of the shared work schema into it. <b>No data</b> is copied: the developer loads only what they need (SELECT only on the shared schema).
                    This is an initial password: give it to the developer and have them change it right away. They download their connection files in Settings → DB connection.</>} />
                <Row gutter={12}>
                  <Col span={12}>
                    <Form.Item name="developer" label="Developer" extra="Sets the schema name to <ORG>_<Gitea ID>.">
                      <Select showSearch allowClear loading={users.isLoading} optionFilterProp="label"
                        options={(users.data?.users ?? []).filter((u) => u.user.giteaUsername && u.user.status === 'ACTIVE')
                          .map((u) => ({ value: u.user.giteaUsername!, label: `${u.user.loginName}${u.user.displayName ? ` (${u.user.displayName})` : ''} — ${u.user.giteaUsername}` }))}
                        onChange={(v?: string) => v && form.setFieldValue('schemaName', nameFor(v))} />
                    </Form.Item>
                  </Col>
                  <Col span={12}>
                    <Form.Item name="sharedSchema" label="Copy from (shared work schema)" rules={[{ required: true }, { pattern: /^[A-Z][A-Z0-9_]{1,29}$/, message: 'Uppercase letters, digits and _' }]}
                      normalize={(v: string) => v?.toUpperCase()} extra="Read-only grants. The copy itself uses the repository's DB_WORK_SCHEMA_MAP.">
                      <Input style={{ fontFamily: gh.mono }} />
                    </Form.Item>
                  </Col>
                </Row>
                <Form.Item name="quotaMb" label="Quota on the default tablespace (MB, optional)" extra="Needs a default tablespace above. Empty = unlimited.">
                  <InputNumber min={1} max={10000000} style={{ width: 200 }} />
                </Form.Item>
              </>
            ) : env === 'SNAP' ? (
              <Alert type="info" showIcon style={{ marginBottom: 12 }} message="Production data load schema"
                description="Where the db-prod-snapshot workflow loads exported files. The db tool creates tables on each load. No connection is registered (loaded with the admin account)." />
            ) : (
            <Form.Item name="register" valuePropName="checked" style={{ marginBottom: 4 }}>
              <Checkbox>Also register the {env} connection in assetGit (account = schema name)</Checkbox>
            </Form.Item>
            )}
            {register && env !== 'ME' && env !== 'SNAP' && env !== 'RO' && (
              <Form.Item name="jdbcUrl" rules={[{ required: true, message: 'Enter a JDBC URL' }, { pattern: /^jdbc:/, message: 'Must start with jdbc:' }]}
                extra={props.devConn ? 'There is one development DB, so the base schema (DEV) URL was filled in.' : undefined}>
                <Input style={{ fontFamily: gh.mono }} placeholder="jdbc:tibero:thin:@<host>:<port>:<db>" />
              </Form.Item>
            )}
          </Form>
        </>
      )}
    </Modal>
  );
}

type WorkOp = 'SYNC' | 'RELOAD' | 'SNAPSHOT' | 'REBUILD' | 'REBUILD_CI' | 'CLONE' | 'CLONE_CI';
const WORK_TITLE: Record<WorkOp, string> = {
  SYNC: 'Request shared work schema sync from source',
  RELOAD: 'Request shared work schema data reload',
  SNAPSHOT: 'Request production data reload (production → base → shared)',
  REBUILD: 'Request shared work schema rebuild (sync + full reload)',
  REBUILD_CI: 'Request CI schema rebuild (structure and code)',
  CLONE: 'Request initial clone of shared work schema (empty schema)',
  CLONE_CI: 'Request initial clone of CI schema (empty schema, structure and code)',
};
interface WorkReq { repo: string; op: WorkOp; tables: string[]; reason: string; baseBranch: string }
interface WorkCreated { repo: string; pullNumber: number; branch: string }

/**
 * 공용 작업 스키마 운영: 원본(기준 스키마)과 비교(읽기만, 워크플로 실행) · 동기화 요청 · 데이터 재적재 요청(PR → dba 승인 → db-admin).
 * 개발 서버 1대라 원본·공용이 같은 DB 안에 있다. 운용 DB → 개발 DB 재적재는 여기서 하지 않는다(연계 문서 2.9).
 */
function WorkOpsBox({ system, work }: { system: SystemView; work?: string }) {
  const { message } = App.useApp();
  const [form] = Form.useForm<WorkReq>();
  const [open, setOpen] = useState<WorkOp | null>(null);
  const [repo, setRepo] = useState<string>();
  const repos = useQuery({ queryKey: ['repos', 'org', system.giteaOrg], queryFn: () => api<Page<{ name: string }>>(`/repos?org=${system.giteaOrg}&limit=50`) });
  const compare = useMutation({
    mutationFn: (r: string) => g.post(`/repos/${encodeURIComponent(system.giteaOrg)}/${encodeURIComponent(r)}/actions/workflows/db-work-compare.yml/dispatches`, { ref: 'dev' }),
    onSuccess: () => message.success('Comparison started. See the db-work-compare result under repository → Pipelines.'),
    onError: (e: Error) => message.error(e.message),
  });
  const req = useMutation({
    mutationFn: (v: WorkReq) => post<WorkCreated>('/admin/db-work/request', { ...v, systemId: system.systemId, op: open }),
  });
  const close = () => { setOpen(null); req.reset(); form.resetFields(); };
  const shared = work?.toUpperCase() ?? `${system.giteaOrg.toUpperCase()}_WORK`;
  const baseName = system.giteaOrg.toUpperCase();

  return (
    <Box title={`Shared work schema operations — source ${baseName} → shared ${shared}`}>
      <Space direction="vertical" style={{ width: '100%' }}>
        <Typography.Text type="secondary">
          Compare is read-only (db-work-compare workflow). Sync and data reload open a PR with a request file; after dba approval and merge, the db-admin workflow runs it with the admin account.
        </Typography.Text>
        <Space wrap>
          <Select style={{ width: 220 }} placeholder="Repository with db/" value={repo} onChange={setRepo} loading={repos.isLoading}
            options={(repos.data?.items ?? []).map((r) => ({ value: r.name, label: r.name }))} />
          <Button disabled={!repo} loading={compare.isPending} onClick={() => repo && compare.mutate(repo)}>Compare with source</Button>
          {repo && <Link to={`/repos/${system.giteaOrg}/${repo}?tab=runs`}>Comparison results (pipeline)</Link>}
          <Button disabled={!repo} onClick={() => { setOpen('SYNC'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>Request sync from source</Button>
          <Button danger disabled={!repo} onClick={() => { setOpen('RELOAD'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>Request data reload</Button>
          <Button danger type="dashed" disabled={!repo} onClick={() => { setOpen('SNAPSHOT'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>Request production data reload</Button>
          <Button danger disabled={!repo} onClick={() => { setOpen('REBUILD'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>Request shared rebuild</Button>
          <Button disabled={!repo} onClick={() => { setOpen('REBUILD_CI'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>Request CI rebuild</Button>
          <Button type="dashed" disabled={!repo} onClick={() => { setOpen('CLONE'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>Request shared initial clone</Button>
          <Button type="dashed" disabled={!repo} onClick={() => { setOpen('CLONE_CI'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>Request CI initial clone</Button>
          <HistoryResolveButton systemId={system.systemId} repo={repo} />
        </Space>
      </Space>
      <Modal open={!!open} onCancel={close} forceRender width={620}
        title={open ? WORK_TITLE[open] : ''}
        footer={req.data ? [<Button key="c" onClick={close}>Close</Button>] : [<Button key="c" onClick={close}>Cancel</Button>, <GreenButton key="o" loading={req.isPending} onClick={() => form.submit()}>Create PR</GreenButton>]}>
        {req.data ? (
          <Result status="success" title={`Created PR #${req.data.pullNumber}`} subTitle="dba approves → admins merge → the db-admin workflow runs it."
            extra={<Link to={`/repos/${req.data.repo}/pulls/${req.data.pullNumber}`} onClick={close}>Open PR</Link>} />
        ) : (
          <Form form={form} layout="vertical" requiredMark={false} onFinish={(v) => req.mutate(v)}>
            {req.isError && <Alert type="error" message={(req.error as Error).message} style={{ marginBottom: 12 }} />}
            {open === 'SNAPSHOT' ? (
              <Alert type="error" showIcon style={{ marginBottom: 12 }} message="All data in the base schema (development server web) and the shared work schema will be replaced with production data."
                description={<>A production-only runner exports <b>data only</b> from the production DB (structure is not copied) and applies the masking rules in <Typography.Text code>db/config/masking.txt</Typography.Text> on the production server.
                  Excluded tables are listed in <Typography.Text code>db/config/reload-exclude.txt</Typography.Text>. Sequences are raised to at least the production values. Notices are posted to the configuration management board and assetTalk on request, merge and completion. Merge outside business hours.</>} />
            ) : open === 'CLONE' || open === 'CLONE_CI' ? (
              <Alert type="warning" showIcon style={{ marginBottom: 12 }}
                message={open === 'CLONE' ? 'Creates the entire base schema in the empty shared work schema and loads data according to the data rules.' : 'Creates the base schema structure and code in the empty CI schema (no data).'}
                description={<>Use once, after creating an empty schema with a new schema request (does not run if tables exist — use 'rebuild' to realign).
                  Order: sequences → tables (constraints) → {open === 'CLONE' && <>data (<Typography.Text code>db/config/data-rules.txt</Typography.Text>; does not run without it) → </>}indexes → foreign keys → views → code → synonyms → recompile.
                  DB links, libraries and privileges are not cloned. First check that DDL extraction works via Admin → DB connections → Dictionary check.</>} />
            ) : open === 'REBUILD' || open === 'REBUILD_CI' ? (
              <Alert type={open === 'REBUILD' ? 'warning' : 'info'} showIcon style={{ marginBottom: 12 }}
                message={open === 'REBUILD' ? 'Aligns the shared work schema with the source and replaces all test data with source data.' : 'Aligns the structure and code of the PR verification CI schema with the source (no data loaded).'}
                description={<>db-admin runs: sync from source (add tables and columns, align code source){open === 'REBUILD' ? <> → full reload (excluding <Typography.Text code>db/config/reload-exclude.txt</Typography.Text>) → raise sequences</> : ''}.
                  {open === 'REBUILD_CI' && <> Requires the CI schema mapping variable <Typography.Text code>DB_CI_SCHEMA_MAP</Typography.Text>.</>} Tables and objects that exist only in the target are not dropped. Notices are posted to the configuration management board and assetTalk on request, merge and completion.</>} />
            ) : open === 'SYNC' ? (
              <Alert type="info" showIcon style={{ marginBottom: 12 }} message="Adds tables and columns that exist only in the source to the shared schema, and replaces code objects whose source differs with the source version."
                description="Tables, columns and objects that exist only in the shared schema (unmerged changes) are not dropped. Column definition differences are only reported. Use 'Compare with source' first to see the differences." />
            ) : (
              <>
                <Alert type="warning" showIcon style={{ marginBottom: 12 }} message="Test data in the shared work schema will be deleted and replaced with source data."
                  description="Notices are posted to the configuration management board and assetTalk on request, merge and completion. Only columns with matching names are copied, committing per table (failed tables are left as is). Afterwards, sequences are raised to at least the source values." />
                <Form.Item name="tables" label="Target tables (leave empty for all except db/config/reload-exclude.txt)">
                  <Select mode="tags" tokenSeparators={[',', ' ']} placeholder="TB_SETTLE, TB_CODE" />
                </Form.Item>
              </>
            )}
            <Form.Item name="repo" hidden><Input /></Form.Item>
            <Form.Item name="baseBranch" label="PR base branch"><Input style={{ fontFamily: gh.mono }} /></Form.Item>
            <Form.Item name="reason" label="Reason" rules={[{ required: true, message: 'Enter a reason' }]}>
              <Input placeholder="e.g. apply updated source code tables, reset test data" />
            </Form.Item>
          </Form>
        )}
      </Modal>
    </Box>
  );
}
