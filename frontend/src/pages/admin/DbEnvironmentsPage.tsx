import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Checkbox, Col, Form, Input, Modal, Result, Row, Select, Space, Steps, Typography } from 'antd';
import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, post } from '../../api/client';
import { useSession } from '../../store/session';
import { Box, GreenButton, Label, gh } from '../../theme';
import { Page, ago } from '../../util/format';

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
  { code: 'WORK', title: '공용 작업 스키마', who: '개발자 db apply · db diff', creatable: true },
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

      {list.isError && <Alert type="error" message={(list.error as Error).message} />}
      <Row gutter={[16, 16]}>
        {ENVS.map((e) => (
          <Col key={e.code} xs={24} md={12}>
            <EnvCard env={e} conn={byEnv(e.code)} loading={list.isLoading} onRequest={() => setRequesting(e.code)} />
          </Col>
        ))}
      </Row>

      {sys && (
        <SchemaRequestModal open={!!requesting} env={requesting ?? 'WORK'} system={sys} devConn={byEnv('DEV')} existing={requesting ? byEnv(requesting) : undefined}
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

interface ReqForm { envCode: string; schemaName: string; repo: string; baseBranch: string; tablespace?: string; password: string; password2: string; register: boolean; jdbcUrl?: string }

/** 10~30자, 영문으로 시작, 영문·숫자·_ (서버 규칙과 같음). */
function genPassword() {
  const a = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz';
  const all = a + '23456789_';
  const buf = new Uint32Array(20);
  crypto.getRandomValues(buf);
  return a[buf[0] % a.length] + Array.from(buf.slice(1), (n) => all[n % all.length]).join('');
}

function SchemaRequestModal(props: { open: boolean; env: string; system: SystemView; devConn?: DbConn; existing?: DbConn; onClose: () => void }) {
  const [form] = Form.useForm<ReqForm>();
  const qc = useQueryClient();
  const env = Form.useWatch('envCode', form) ?? props.env;
  const register = Form.useWatch('register', form);
  const repos = useQuery({ queryKey: ['repos', 'org', props.system.giteaOrg], queryFn: () => api<Page<{ name: string }>>(`/repos?org=${props.system.giteaOrg}&limit=50`), enabled: props.open });
  const req = useMutation({
    mutationFn: (v: ReqForm) => post<RequestResult>('/admin/db-schemas/request', {
      systemId: props.system.systemId, envCode: v.envCode, schemaName: v.schemaName, repo: v.repo, baseBranch: v.baseBranch,
      tablespace: v.tablespace, password: v.password, jdbcUrl: v.register ? v.jdbcUrl : null, dbType: props.devConn?.dbType ?? 'TIBERO',
    }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin', 'db-connections'] }),
  });
  const org = props.system.giteaOrg.toUpperCase();
  const close = () => { req.reset(); form.resetFields(); props.onClose(); };

  return (
    <Modal title="스키마 만들기 요청" open={props.open} onCancel={close} width={680} destroyOnClose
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
            initialValues={{ envCode: props.env, schemaName: `${org}_${props.env}`, baseBranch: 'dev', register: true, jdbcUrl: props.devConn?.jdbcUrl, password: '', password2: '' }}>
            <Row gutter={12}>
              <Col span={8}>
                <Form.Item name="envCode" label="용도">
                  <Select options={[{ value: 'WORK', label: 'WORK 공용 작업' }, { value: 'CI', label: 'CI 스키마' }]}
                    onChange={(v) => form.setFieldValue('schemaName', `${org}_${v}`)} />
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
            <Form.Item name="register" valuePropName="checked" style={{ marginBottom: 4 }}>
              <Checkbox>asset-cms 에 {env} 접속 정보도 등록 (계정 = 스키마 이름)</Checkbox>
            </Form.Item>
            {register && (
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
