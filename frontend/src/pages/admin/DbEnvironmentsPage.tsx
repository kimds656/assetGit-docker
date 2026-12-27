import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Checkbox, Col, Form, Input, Modal, Result, Row, Select, Space, Steps, Typography } from 'antd';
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
interface RequestResult { repo: string; pullNumber: number; branch: string; file: string; secret: string; connId: number | null }

/** 용도별 설명. DB_형상관리방안_3단계.md 4A.4 계정 분리와 같다. */
const ENVS: { code: string; title: string; who: string; creatable?: boolean }[] = [
  { code: 'WORK', title: '공용 작업 스키마', who: '브랜치 push 때 db-me(표 변경·트리거)', creatable: true },
  { code: 'CI', title: 'CI 스키마', who: 'db-pr 워크플로(db verify)', creatable: true },
  { code: 'DEV', title: '기준 스키마 (개발 배포)', who: 'db-deploy-dev 워크플로' },
  { code: 'PROD', title: '운영 배포', who: 'deploy-prod 워크플로(전용 저장소 비밀값만)' },
  { code: 'ADMIN', title: '관리 계정', who: 'db-admin 워크플로(db/admin 스크립트)' },
  { code: 'READONLY', title: 'asset-cms 조회용', who: '변경 이력·드리프트 화면' },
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
    <Space direction="vertical" size="large" style={{ width: '100%', maxWidth: 1100 }}>
      <Space style={{ width: '100%', justifyContent: 'space-between' }} wrap>
        <div>
          <Typography.Title level={3} style={{ margin: 0 }}>DB 환경</Typography.Title>
          <Typography.Text type="secondary">
            용도마다 접속 정보 1개. 비밀번호는 암호화해 두고, 워크플로에는 Actions 비밀값(<Typography.Text code>DB_용도_JDBC_URL·USER·PASSWORD</Typography.Text>)으로만 넘깁니다.
          </Typography.Text>
        </div>
        <Space>
          <Select style={{ width: 240 }} value={systemId ?? undefined} onChange={setSystemId} loading={systems.isLoading}
            options={(systems.data ?? []).map((s) => ({ value: s.systemId, label: `${s.giteaOrg} — ${s.name}` }))} />
          <Button disabled={!sys} onClick={() => setRequesting('ME')}>개인 스키마 요청</Button>
          <GreenButton disabled={!sys} onClick={() => setRequesting('WORK')}>스키마 만들기 요청</GreenButton>
        </Space>
      </Space>

      <Box title="스키마를 만드는 길 (모든 작업은 PR → 승인 → 파이프라인)">
        <Steps size="small" items={[
          { title: '요청', description: '비밀번호는 저장소 비밀값으로' },
          { title: 'PR', description: 'db/admin/A…__create_스키마.sql' },
          { title: '승인·병합', description: 'dba 승인 → admins 병합(보호 파일)' },
          { title: 'db-admin 실행', description: '관리 계정(DB_ADMIN_*)' },
          { title: '연결 시험·비밀값 반영', description: '이 화면' },
        ]} />
      </Box>

      <Box title="작업 스키마 운영: ③ 공용 + 개인 덧씌움">
        <Typography.Paragraph style={{ margin: 0 }}>
          표·데이터·안정된 코드는 공용 작업 스키마(<Typography.Text code>{byEnv('WORK')?.username ?? '<기준>_WORK'}</Typography.Text>) 한 벌,
          개발자마다 개인 스키마(<Typography.Text code>{'<기준>_아이디'}</Typography.Text>)에는 <b>고친 코드 오브젝트만</b> 둡니다.
          나머지 이름은 공용을 가리키는 개인 동의어입니다. 로컬 웹은 <Typography.Text code>{'CURRENT_SCHEMA=<기준>_아이디'}</Typography.Text> 로 붙어
          내가 고친 프로시저를 시험하고, 다른 사람은 공용(기존) 것을 그대로 씁니다.
        </Typography.Paragraph>
        <Typography.Paragraph type="secondary" style={{ margin: '8px 0 0' }}>
          사용자 PC 에는 git 만 있습니다. 작업 브랜치를 push 하면 asset-cms 서버의 <Typography.Text code>db-me</Typography.Text> 가 코드는 push 한 사람의 개인 스키마로,
          표 변경(V)·트리거는 공용으로 나눠 넣습니다(저장소 변수 <Typography.Text code>{'DB_ME_SCHEMA_MAP=<기준>=<기준>_{ID}'}</Typography.Text>).
          dev 병합 뒤 db-deploy-dev 가 공용에도 반영하면, 같아진 개인 덧씌움은 다음 push 때 풀립니다(모두 풀기: db-me 실행 action=clean).
        </Typography.Paragraph>
      </Box>

      {sys && <WorkOpsBox system={sys} work={byEnv('WORK')?.username} />}

      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Row gutter={[16, 16]}>
        {ENVS.map((e) => (
          <Col key={e.code} xs={24} md={12}>
            <EnvCard env={e} conn={byEnv(e.code)} loading={list.isLoading} onRequest={() => setRequesting(e.code)} />
          </Col>
        ))}
      </Row>

      {sys && (
        <SchemaRequestModal open={!!requesting} env={requesting ?? 'WORK'} system={sys} devConn={byEnv('DEV')} workConn={byEnv('WORK')} existing={requesting && requesting !== 'ME' ? byEnv(requesting) : undefined}
          onClose={() => setRequesting(null)} />
      )}
    </Space>
  );
}

function EnvCard({ env, conn, loading, onRequest }: { env: (typeof ENVS)[number]; conn?: DbConn; loading: boolean; onRequest: () => void }) {
  const { message } = App.useApp();
  const qc = useQueryClient();
  const nav = useNavigate();
  const refresh = () => qc.invalidateQueries({ queryKey: ['admin', 'db-connections'] });
  const test = useMutation({
    mutationFn: () => post<ProbeResult>(`/admin/db-connections/${conn!.connId}/test`),
    onSuccess: (r) => { r.ok ? message.success(`연결 성공: ${r.product} ${r.version} / ${r.user}`) : message.error(`연결 실패: ${r.message}`); refresh(); },
    onError: (e: Error) => message.error(e.message),
  });
  const sync = useMutation({
    mutationFn: () => post<{ target: string; names: string[] }>(`/admin/db-connections/${conn!.connId}/sync`),
    onSuccess: (r) => { message.success(`${r.target} 에 ${r.names.join(', ')} 반영`); refresh(); },
    onError: (e: Error) => message.error(e.message),
  });
  const testOk = conn?.lastTestResult?.startsWith('OK');
  const status = !conn ? <Label>미등록</Label> : !conn.enabled ? <Label>사용 안 함</Label>
    : conn.lastTestResult == null ? <Label color={gh.attention}>시험 안 함</Label>
    : testOk ? <Label color={gh.success}>연결됨</Label> : <Label color={gh.danger}>연결 실패</Label>;
  const prefix = conn?.secretPrefix ?? `DB_${env.code}`;

  return (
    <Box style={{ height: '100%' }}
      title={<Space><span style={{ fontFamily: gh.mono }}>{env.code}</span><span>{env.title}</span></Space>}
      extra={status}>
      <Typography.Paragraph type="secondary" style={{ marginTop: -4 }}>쓰는 곳: {env.who}</Typography.Paragraph>
      {loading ? null : conn ? (
        <Space direction="vertical" size={4} style={{ width: '100%' }}>
          <Typography.Text style={{ fontFamily: gh.mono, fontSize: 12 }} ellipsis>{conn.jdbcUrl}</Typography.Text>
          <Typography.Text>계정 <Typography.Text code>{conn.username}</Typography.Text> · 비밀번호 {conn.passwordSet ? '설정됨' : '없음'} · {conn.dbType}</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            Actions 비밀값: {conn.syncTarget === 'NONE' ? '반영 안 함' : `${conn.syncTarget} · ${prefix}_JDBC_URL·_USER·_PASSWORD`}
            {conn.lastSyncAt && ` · ${ago(conn.lastSyncAt)} 반영`}
          </Typography.Text>
          {conn.lastTestResult && <Typography.Text type="secondary" style={{ fontSize: 12 }} ellipsis>마지막 시험 {ago(conn.lastTestAt)}: {conn.lastTestResult}</Typography.Text>}
          <Space style={{ marginTop: 8 }} wrap>
            <Button size="small" loading={test.isPending} onClick={() => test.mutate()}>연결 시험</Button>
            <Button size="small" disabled={conn.syncTarget === 'NONE'} loading={sync.isPending} onClick={() => sync.mutate()}>비밀값 반영</Button>
            <Button size="small" onClick={() => nav('/admin/db-connections')}>고치기</Button>
          </Space>
        </Space>
      ) : (
        <Space direction="vertical">
          <Typography.Text type="secondary">접속 정보가 없습니다.</Typography.Text>
          <Space>
            {env.creatable && <Button size="small" onClick={onRequest}>스키마 만들기 요청</Button>}
            <Button size="small" onClick={() => nav('/admin/db-connections')}>{env.creatable ? '이미 있는 스키마 등록' : '등록'}</Button>
          </Space>
        </Space>
      )}
    </Box>
  );
}

interface ReqForm { envCode: string; schemaName: string; repo: string; baseBranch: string; tablespace?: string; password: string; password2: string; register: boolean; jdbcUrl?: string; sharedSchema?: string }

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
    }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin', 'db-connections'] }),
  });
  const org = props.system.giteaOrg.toUpperCase();
  const me = useSession((s) => s.user?.giteaUsername ?? '');
  const defaultName = (e: string) => (e === 'ME' ? `${org}_${String(me).toUpperCase().replace(/[^A-Z0-9_]/g, '_')}` : `${org}_${e}`);
  const close = () => { req.reset(); form.resetFields(); props.onClose(); };

  return (
    <Modal title={props.env === 'ME' ? '개인 덧씌움 스키마 요청' : '스키마 만들기 요청'} open={props.open} onCancel={close} width={680} destroyOnClose
      footer={req.data ? [<Button key="c" onClick={close}>닫기</Button>] : [<Button key="c" onClick={close}>취소</Button>, <GreenButton key="o" loading={req.isPending} onClick={() => form.submit()}>PR 만들기</GreenButton>]}>
      {req.data ? (
        <Result status="success" title={`PR #${req.data.pullNumber} 을 만들었습니다`}
          subTitle={<>DBA 승인 → dev 병합 → db-admin 워크플로가 만듭니다. 비밀번호는 저장소 비밀값 <Typography.Text code>{req.data.secret}</Typography.Text> 에 넣었습니다.</>}
          extra={<Link to={`/repos/${req.data.repo}/pulls/${req.data.pullNumber}`} onClick={close}>PR 열기</Link>}>
          <Typography.Text type="secondary" style={{ fontFamily: gh.mono, fontSize: 12 }}>{req.data.file}</Typography.Text>
        </Result>
      ) : (
        <>
          {req.isError && <Alert type="error" message={(req.error as Error).message} style={{ marginBottom: 12 }} />}
          {props.existing && <Alert type="warning" showIcon style={{ marginBottom: 12 }} message={`${props.env} 접속 정보가 이미 있습니다(${props.existing.username}). 접속 정보를 등록하면 덮어씁니다.`} />}
          <Form form={form} layout="vertical" requiredMark={false} onFinish={(v) => req.mutate(v)}
            initialValues={{ envCode: props.env, schemaName: defaultName(props.env), sharedSchema: props.workConn?.username?.toUpperCase() ?? `${org}_WORK`, baseBranch: 'dev', register: true, jdbcUrl: props.devConn?.jdbcUrl, password: '', password2: '' }}>
            <Row gutter={12}>
              <Col span={8}>
                <Form.Item name="envCode" label="용도">
                  <Select options={[{ value: 'WORK', label: 'WORK 공용 작업' }, { value: 'CI', label: 'CI 스키마' }, { value: 'ME', label: 'ME 개인 덧씌움' }, { value: 'SNAP', label: 'SNAP 운용 적재용' }, { value: 'RO', label: 'RO 개발자 조회 전용' }]}
                    onChange={(v) => form.setFieldValue('schemaName', defaultName(v))} />
                </Form.Item>
              </Col>
              <Col span={8}>
                <Form.Item name="schemaName" label="스키마(계정) 이름" rules={[{ required: true }, { pattern: /^[A-Z][A-Z0-9_]{1,29}$/, message: '대문자·숫자·_' }]}
                  normalize={(v: string) => v?.toUpperCase()}>
                  <Input style={{ fontFamily: gh.mono }} />
                </Form.Item>
              </Col>
              <Col span={8}>
                <Form.Item name="tablespace" label="기본 테이블스페이스 (선택)" normalize={(v: string) => v?.toUpperCase()}>
                  <Input style={{ fontFamily: gh.mono }} placeholder="DBA 가 PR 에서 정해도 됨" />
                </Form.Item>
              </Col>
            </Row>
            <Row gutter={12}>
              <Col span={16}>
                <Form.Item name="repo" label="스크립트를 올릴 저장소 (db/ 가 있는 곳)" rules={[{ required: true, message: '저장소를 고르세요' }]}>
                  <Select loading={repos.isLoading} showSearch options={(repos.data?.items ?? []).map((r) => ({ value: r.name, label: `${props.system.giteaOrg}/${r.name}` }))} />
                </Form.Item>
              </Col>
              <Col span={8}>
                <Form.Item name="baseBranch" label="PR 기준 브랜치"><Input style={{ fontFamily: gh.mono }} /></Form.Item>
              </Col>
            </Row>
            <Form.Item label="비밀번호" required extra="영문으로 시작, 영문·숫자·_ 10~30자. 파일·PR 에는 들어가지 않고 저장소 Actions 비밀값으로만 갑니다.">
              <Space.Compact style={{ width: '100%' }}>
                <Form.Item name="password" noStyle rules={[{ required: true, message: '비밀번호를 넣으세요' }, { pattern: /^[A-Za-z][A-Za-z0-9_]{9,29}$/, message: '규칙에 맞지 않습니다' }]}>
                  <Input.Password autoComplete="new-password" />
                </Form.Item>
                <Button onClick={() => { const p = genPassword(); form.setFieldsValue({ password: p, password2: p }); }}>만들기</Button>
              </Space.Compact>
            </Form.Item>
            <Form.Item name="password2" label="비밀번호 확인" dependencies={['password']}
              rules={[({ getFieldValue }) => ({ validator: (_, v) => (v === getFieldValue('password') ? Promise.resolve() : Promise.reject(new Error('다릅니다'))) })]}>
              <Input.Password autoComplete="new-password" />
            </Form.Item>
            {env === 'ME' ? (
              <>
                <Alert type="info" showIcon style={{ marginBottom: 12 }}
                  message="개인 덧씌움 스키마"
                  description={<>스키마 이름은 <Typography.Text code>{org}_아이디</Typography.Text>(그 개발자의 아이디로 바꾸세요). 공용 작업 스키마 오브젝트 권한을 역할이 아니라 계정에 직접 줍니다(PL/SQL 컴파일에 필요).
                    비밀번호는 첫 비밀번호이므로 개발자에게 전하고 바로 바꾸게 하세요. 접속 정보는 asset-cms 에 등록하지 않고 개발자 PC 의 <Typography.Text code>DB_ME_*</Typography.Text> 로만 씁니다.</>} />
                <Form.Item name="sharedSchema" label="공용 작업 스키마" rules={[{ required: true }, { pattern: /^[A-Z][A-Z0-9_]{1,29}$/, message: '대문자·숫자·_' }]}
                  normalize={(v: string) => v?.toUpperCase()}>
                  <Input style={{ fontFamily: gh.mono }} />
                </Form.Item>
              </>
            ) : env === 'SNAP' ? (
              <Alert type="info" showIcon style={{ marginBottom: 12 }} message="운용 데이터 적재용 스키마"
                description="db-prod-snapshot 워크플로가 반출 파일을 넣는 곳입니다. 표는 db 도구가 적재 때마다 만듭니다. 접속 정보는 등록하지 않습니다(관리 계정으로 넣음)." />
            ) : (
            <Form.Item name="register" valuePropName="checked" style={{ marginBottom: 4 }}>
              <Checkbox>asset-cms 에 {env} 접속 정보도 등록 (계정 = 스키마 이름)</Checkbox>
            </Form.Item>
            )}
            {register && env !== 'ME' && env !== 'SNAP' && env !== 'RO' && (
              <Form.Item name="jdbcUrl" rules={[{ required: true, message: 'JDBC 주소' }, { pattern: /^jdbc:/, message: 'jdbc: 로 시작' }]}
                extra={props.devConn ? '개발 DB 는 1대라 기준 스키마(DEV)와 같은 주소를 채워 두었습니다.' : undefined}>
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
  SYNC: '공용 작업 스키마 원본 동기화 요청',
  RELOAD: '공용 작업 스키마 데이터 재적재 요청',
  SNAPSHOT: '운용 데이터 재적재 요청 (운용 → 기준 → 공용)',
  REBUILD: '공용 작업 스키마 다시 채우기 요청 (동기화 + 전체 재적재)',
  REBUILD_CI: 'CI 스키마 다시 채우기 요청 (구조·코드)',
  CLONE: '공용 작업 스키마 처음 복제 요청 (빈 스키마)',
  CLONE_CI: 'CI 스키마 처음 복제 요청 (빈 스키마, 구조·코드)',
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
    onSuccess: () => message.success('비교를 시작했습니다. 저장소 → 파이프라인에서 db-work-compare 결과를 보세요.'),
    onError: (e: Error) => message.error(e.message),
  });
  const req = useMutation({
    mutationFn: (v: WorkReq) => post<WorkCreated>('/admin/db-work/request', { ...v, systemId: system.systemId, op: open }),
  });
  const close = () => { setOpen(null); req.reset(); form.resetFields(); };
  const shared = work?.toUpperCase() ?? `${system.giteaOrg.toUpperCase()}_WORK`;
  const baseName = system.giteaOrg.toUpperCase();

  return (
    <Box title={`공용 작업 스키마 운영 — 원본 ${baseName} → 공용 ${shared}`}>
      <Space direction="vertical" style={{ width: '100%' }}>
        <Typography.Text type="secondary">
          비교는 읽기만 합니다(db-work-compare 워크플로). 동기화·데이터 재적재는 요청 파일로 PR 을 열고, dba 승인·병합 뒤 db-admin 워크플로가 관리 계정으로 실행합니다.
        </Typography.Text>
        <Space wrap>
          <Select style={{ width: 220 }} placeholder="db/ 가 있는 저장소" value={repo} onChange={setRepo} loading={repos.isLoading}
            options={(repos.data?.items ?? []).map((r) => ({ value: r.name, label: r.name }))} />
          <Button disabled={!repo} loading={compare.isPending} onClick={() => repo && compare.mutate(repo)}>원본과 비교</Button>
          {repo && <Link to={`/repos/${system.giteaOrg}/${repo}?tab=runs`}>비교 결과(파이프라인)</Link>}
          <Button disabled={!repo} onClick={() => { setOpen('SYNC'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>원본 동기화 요청</Button>
          <Button danger disabled={!repo} onClick={() => { setOpen('RELOAD'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>데이터 재적재 요청</Button>
          <Button danger type="dashed" disabled={!repo} onClick={() => { setOpen('SNAPSHOT'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>운용 데이터 재적재 요청</Button>
          <Button danger disabled={!repo} onClick={() => { setOpen('REBUILD'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>공용 다시 채우기 요청</Button>
          <Button disabled={!repo} onClick={() => { setOpen('REBUILD_CI'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>CI 다시 채우기 요청</Button>
          <Button type="dashed" disabled={!repo} onClick={() => { setOpen('CLONE'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>공용 처음 복제 요청</Button>
          <Button type="dashed" disabled={!repo} onClick={() => { setOpen('CLONE_CI'); form.setFieldsValue({ repo, baseBranch: 'dev', tables: [] }); }}>CI 처음 복제 요청</Button>
          <HistoryResolveButton systemId={system.systemId} repo={repo} />
        </Space>
      </Space>
      <Modal open={!!open} onCancel={close} destroyOnClose width={620}
        title={open ? WORK_TITLE[open] : ''}
        footer={req.data ? [<Button key="c" onClick={close}>닫기</Button>] : [<Button key="c" onClick={close}>취소</Button>, <GreenButton key="o" loading={req.isPending} onClick={() => form.submit()}>PR 만들기</GreenButton>]}>
        {req.data ? (
          <Result status="success" title={`PR #${req.data.pullNumber} 을 만들었습니다`} subTitle="dba 승인 → admins 병합 → db-admin 워크플로가 실행합니다."
            extra={<Link to={`/repos/${req.data.repo}/pulls/${req.data.pullNumber}`} onClick={close}>PR 열기</Link>} />
        ) : (
          <Form form={form} layout="vertical" requiredMark={false} onFinish={(v) => req.mutate(v)}>
            {req.isError && <Alert type="error" message={(req.error as Error).message} style={{ marginBottom: 12 }} />}
            {open === 'SNAPSHOT' ? (
              <Alert type="error" showIcon style={{ marginBottom: 12 }} message="기준 스키마(개발 서버 웹)와 공용 작업 스키마의 데이터가 모두 운용 데이터로 바뀝니다."
                description={<>운영 전용 실행기가 운용 DB 에서 <b>데이터만</b> 반출하고(구조는 옮기지 않음), 가림 규칙 <Typography.Text code>db/config/masking.txt</Typography.Text> 를 운영 서버 안에서 적용합니다.
                  제외 표는 <Typography.Text code>db/config/reload-exclude.txt</Typography.Text>. 시퀀스는 운용 값 이상으로 올립니다. 요청·병합·완료 때 형상관리 공지와 assetTalk 로 알립니다. 업무 외 시간에 병합하세요.</>} />
            ) : open === 'CLONE' || open === 'CLONE_CI' ? (
              <Alert type="warning" showIcon style={{ marginBottom: 12 }}
                message={open === 'CLONE' ? '빈 공용 작업 스키마에 기준 스키마를 통째로 만들고 데이터 규칙대로 데이터를 넣습니다.' : '빈 CI 스키마에 기준 스키마의 구조·코드를 만듭니다(데이터 없음).'}
                description={<>스키마 만들기 요청으로 빈 스키마를 먼저 만든 뒤 한 번만 씁니다(표가 있으면 실행하지 않음 — 맞추기는 '다시 채우기').
                  순서: 시퀀스 → 표(제약) → {open === 'CLONE' && <>데이터(<Typography.Text code>db/config/data-rules.txt</Typography.Text>, 없으면 실행 안 함) → </>}인덱스 → 외래키 → 뷰 → 코드 → 동의어 → 다시 컴파일.
                  DB 링크·라이브러리·권한은 복제하지 않습니다. 먼저 관리 → DB 접속 정보 → 딕셔너리 점검으로 DDL 추출이 되는지 확인하세요.</>} />
            ) : open === 'REBUILD' || open === 'REBUILD_CI' ? (
              <Alert type={open === 'REBUILD' ? 'warning' : 'info'} showIcon style={{ marginBottom: 12 }}
                message={open === 'REBUILD' ? '공용 작업 스키마를 원본에 맞추고 시험 데이터를 모두 원본 데이터로 다시 채웁니다.' : 'PR 검증용 CI 스키마의 구조·코드를 원본에 맞춥니다(데이터는 넣지 않음).'}
                description={<>원본 동기화(표·열 추가, 코드 원문 맞춤){open === 'REBUILD' ? <> → 전체 재적재(<Typography.Text code>db/config/reload-exclude.txt</Typography.Text> 제외) → 시퀀스 올림</> : ''} 순으로 db-admin 이 실행합니다.
                  {open === 'REBUILD_CI' && <> CI 스키마 대응 변수 <Typography.Text code>DB_CI_SCHEMA_MAP</Typography.Text> 이 필요합니다.</>} 대상에만 있는 표·오브젝트는 지우지 않습니다. 요청·병합·완료 때 형상관리 공지와 assetTalk 로 알립니다.</>} />
            ) : open === 'SYNC' ? (
              <Alert type="info" showIcon style={{ marginBottom: 12 }} message="원본에만 있는 표·열을 공용에 더하고, 원문이 다른 코드 오브젝트를 원본 것으로 맞춥니다."
                description="공용에만 있는 표·열·오브젝트(병합 전 변경)는 지우지 않습니다. 열 정의가 다른 것은 보고만 합니다. 먼저 '원본과 비교'로 차이를 보세요." />
            ) : (
              <>
                <Alert type="warning" showIcon style={{ marginBottom: 12 }} message="공용 작업 스키마의 시험 데이터가 지워지고 원본 데이터로 바뀝니다."
                  description="요청·병합·완료 때 형상관리 공지와 assetTalk 로 알립니다. 같은 이름 열만 복사하고, 표마다 따로 커밋합니다(실패한 표는 그대로). 끝나면 시퀀스를 원본 값 이상으로 올립니다." />
                <Form.Item name="tables" label="대상 표 (비우면 db/config/reload-exclude.txt 를 뺀 전체)">
                  <Select mode="tags" tokenSeparators={[',', ' ']} placeholder="TB_SETTLE, TB_CODE" />
                </Form.Item>
              </>
            )}
            <Form.Item name="repo" hidden><Input /></Form.Item>
            <Form.Item name="baseBranch" label="PR 기준 브랜치"><Input style={{ fontFamily: gh.mono }} /></Form.Item>
            <Form.Item name="reason" label="사유" rules={[{ required: true, message: '사유를 적으세요' }]}>
              <Input placeholder="예: 원본 코드표 갱신 반영, 시험 데이터 초기화" />
            </Form.Item>
          </Form>
        )}
      </Modal>
    </Box>
  );
}
