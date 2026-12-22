import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Checkbox, Divider, Form, Input, InputNumber, List, Menu, Modal, Popconfirm, Space, Switch, Typography } from 'antd';
import { useState } from 'react';
import { ApiError, api, del, post, put } from '../../api/client';
import { Box, GreenButton, Label, gh } from '../../theme';
import { AccessSettings, ActionsSecrets, DangerZone, DeployKeys, GeneralSettings, NotifySettings, TagProtections, Webhooks } from './RepoSettings';

/** Gitea 브랜치 보호 규칙(필요한 항목만). 이름은 Gitea API 그대로. */
interface Rule {
  rule_name: string;
  enable_push: boolean;
  enable_force_push: boolean;
  required_approvals: number;
  enable_approvals_whitelist: boolean;
  approvals_whitelist_teams: string[] | null;
  block_on_rejected_reviews: boolean;
  block_on_codeowner_reviews: boolean;
  block_on_outdated_branch: boolean;
  dismiss_stale_approvals: boolean;
  enable_status_check: boolean;
  status_check_contexts: string[] | null;
  protected_file_patterns: string;
  require_signed_commits: boolean;
}
interface Setup { empty: boolean; defaultBranch: string; hasMain: boolean; hasDev: boolean; protections: string[] }
interface Step { step: string; ok: boolean; message: string }

/**
 * 저장소 설정(GitHub Settings): 왼쪽 메뉴 + 오른쪽 내용.
 * 일반 · 협업자와 팀(관리자 지정) · 브랜치(초기 설정·보호 규칙) · 태그 보호 · 웹훅 · 배포 키 · Actions 비밀값 · 알림 메일 · 위험 영역.
 */
export default function SettingsTab({ owner, repo, isPortalAdmin, branches, archived }: { owner: string; repo: string; isPortalAdmin: boolean; branches: string[]; archived?: boolean }) {
  const [sec, setSec] = useState('general');
  const items = [
    { key: 'general', label: '일반' },
    { key: 'access', label: '협업자·팀(관리자)' },
    { key: 'branches', label: '브랜치' },
    { key: 'tags', label: '태그 보호' },
    { key: 'hooks', label: '웹훅' },
    { key: 'keys', label: '배포 키' },
    { key: 'actions', label: 'Actions 비밀값·변수' },
    { key: 'notify', label: '알림 메일' },
    { key: 'danger', label: '위험 영역' },
  ];
  const base = `/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}`;
  return (
    <div style={{ display: 'flex', gap: 24, alignItems: 'flex-start' }}>
      <Menu mode="inline" selectedKeys={[sec]} onClick={(e) => setSec(e.key)} items={items} style={{ width: 200, flex: 'none', borderInlineEnd: 'none' }} />
      <div style={{ flex: 1, minWidth: 0 }}>
        {sec === 'general' && <GeneralSettings owner={owner} repo={repo} branches={branches} />}
        {sec === 'access' && <AccessSettings owner={owner} repo={repo} />}
        {sec === 'branches' && (
          <Space direction="vertical" size="large" style={{ width: '100%', maxWidth: 960 }}>
            {isPortalAdmin && <InitialSetup owner={owner} repo={repo} />}
            <ProtectionRules owner={owner} repo={repo} />
          </Space>
        )}
        {sec === 'tags' && <TagProtections owner={owner} repo={repo} />}
        {sec === 'hooks' && <Webhooks base={base} />}
        {sec === 'keys' && <DeployKeys owner={owner} repo={repo} />}
        {sec === 'actions' && <ActionsSecrets base={base} />}
        {sec === 'notify' && <NotifySettings owner={owner} repo={repo} />}
        {sec === 'danger' && <DangerZone owner={owner} repo={repo} isPortalAdmin={isPortalAdmin} archived={archived} />}
      </div>
    </div>
  );
}

function InitialSetup({ owner, repo }: { owner: string; repo: string }) {
  const qc = useQueryClient();
  const key = ['admin', 'setup', owner, repo];
  const setup = useQuery({ queryKey: key, queryFn: () => api<Setup>(`/admin/projects/${owner}/${repo}/setup`) });
  const [opts, setOpts] = useState({ createDev: true, defaultDev: true, protect: true });
  const run = useMutation({
    mutationFn: () => post<Step[]>(`/admin/projects/${owner}/${repo}/finalize`, opts),
    onSettled: () => { qc.invalidateQueries({ queryKey: key }); qc.invalidateQueries({ queryKey: ['branches', owner, repo] }); qc.invalidateQueries({ queryKey: ['repo', owner, repo] }); qc.invalidateQueries({ queryKey: ['protections', owner, repo] }); },
  });
  const s = setup.data;
  const checks: [string, boolean | undefined][] = s ? [
    ['최초 원본을 올림', !s.empty],
    ['main 브랜치', s.hasMain],
    ['dev 브랜치', s.hasDev],
    ['기본 브랜치가 dev', s.defaultBranch === 'dev'],
    ['dev 보호 규칙', s.protections.includes('dev')],
    ['main 보호 규칙', s.protections.includes('main')],
  ] : [];
  const done = checks.length > 0 && checks.every(([, v]) => v);

  return (
    <Box title="초기 설정" extra={done ? <Label color={gh.success}>완료</Label> : <Label color={gh.attention}>할 일 있음</Label>}>
      {setup.isError && <Alert type="error" message={(setup.error as Error).message} />}
      <List size="small" loading={setup.isLoading} dataSource={checks}
        renderItem={([label, ok]) => (
          <List.Item style={{ paddingLeft: 0 }}>
            <Space><span style={{ color: ok ? gh.success : gh.muted, fontWeight: 700 }}>{ok ? '✓' : '○'}</span>{label}</Space>
          </List.Item>
        )} />
      {s && !done && (
        <>
          <Divider style={{ margin: '12px 0' }} />
          {s.empty ? (
            <Alert type="info" showIcon message="먼저 코드 탭의 빠른 설정으로 최초 원본을 main 에 올리세요." />
          ) : (
            <Space direction="vertical">
              <Checkbox checked={opts.createDev} onChange={(e) => setOpts({ ...opts, createDev: e.target.checked })}>main 에서 dev 만들기 (없을 때)</Checkbox>
              <Checkbox checked={opts.defaultDev} onChange={(e) => setOpts({ ...opts, defaultDev: e.target.checked })}>기본 브랜치를 dev 로</Checkbox>
              <Checkbox checked={opts.protect} onChange={(e) => setOpts({ ...opts, protect: e.target.checked })}>
                dev·main 보호 규칙 걸기 <Typography.Text type="secondary">(ops/payloads/protect-dev.json·protect-main.json 과 같은 값)</Typography.Text>
              </Checkbox>
              <GreenButton loading={run.isPending} onClick={() => run.mutate()}>초기 설정 마무리</GreenButton>
            </Space>
          )}
        </>
      )}
      {run.data && (
        <List size="small" style={{ marginTop: 12 }} bordered dataSource={run.data}
          renderItem={(st) => (
            <List.Item>
              <Space><span style={{ color: st.ok ? gh.success : gh.danger, fontWeight: 700 }}>{st.ok ? '✓' : '✕'}</span><b>{st.step}</b><Typography.Text type="secondary">{st.message}</Typography.Text></Space>
            </List.Item>
          )} />
      )}
      {run.isError && <Alert type="error" message={(run.error as Error).message} style={{ marginTop: 12 }} />}
    </Box>
  );
}

const summary = (r: Rule) => {
  const out: string[] = [];
  if (!r.enable_push) out.push('직접 push 금지');
  if (r.enable_force_push) out.push('강제 push 허용');
  if (r.required_approvals > 0) out.push(`승인 ${r.required_approvals}명`);
  if (r.block_on_codeowner_reviews) out.push('코드 소유자 승인');
  if (r.enable_approvals_whitelist && r.approvals_whitelist_teams?.length) out.push(`승인 팀: ${r.approvals_whitelist_teams.join(', ')}`);
  if (r.dismiss_stale_approvals) out.push('새 커밋 시 승인 무효');
  if (r.block_on_outdated_branch) out.push('최신 기준 필요');
  if (r.enable_status_check) out.push(`검사 통과: ${(r.status_check_contexts ?? []).join(', ') || '(지정 안 함)'}`);
  if (r.protected_file_patterns) out.push(`보호 파일: ${r.protected_file_patterns}`);
  return out;
};

function ProtectionRules({ owner, repo }: { owner: string; repo: string }) {
  const base = `/repos/${owner}/${repo}`;
  const qc = useQueryClient();
  const { message } = App.useApp();
  const rules = useQuery({ queryKey: ['protections', owner, repo], queryFn: () => api<Rule[]>(`${base}/branch-protections`) });
  const [editing, setEditing] = useState<Partial<Rule> | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ['protections', owner, repo] });
  const remove = useMutation({
    mutationFn: (rule: string) => del(`${base}/branch-protections?rule=${encodeURIComponent(rule)}`),
    onSuccess: () => { message.success('규칙을 지웠습니다.'); refresh(); },
    onError: (e: Error) => message.error(e.message),
  });
  const forbidden = rules.error instanceof ApiError && rules.error.status === 403;

  return (
    <Box title="브랜치 보호 규칙" extra={!forbidden && <Button size="small" onClick={() => setEditing({ rule_name: '', required_approvals: 1, enable_push: false, block_on_rejected_reviews: true, block_on_codeowner_reviews: true, dismiss_stale_approvals: true })}>규칙 추가</Button>}>
      <Typography.Paragraph type="secondary">
        보호 브랜치에는 직접 push 하지 못하고, PR 과 승인으로만 병합합니다. 규칙 이름은 브랜치 이름이나 <Typography.Text code>release/*</Typography.Text> 같은 패턴입니다.
      </Typography.Paragraph>
      {forbidden && <Alert type="warning" showIcon message="저장소 관리 권한이 있어야 보호 규칙을 보고 고칠 수 있습니다." />}
      {rules.isError && !forbidden && <Alert type="error" message={(rules.error as Error).message} />}
      {!forbidden && (
        <List loading={rules.isLoading} dataSource={rules.data ?? []} locale={{ emptyText: '보호 규칙이 없습니다. 이 저장소의 모든 브랜치에 직접 push 할 수 있습니다.' }}
          renderItem={(r) => (
            <List.Item actions={[
              <Button key="e" size="small" onClick={() => setEditing(r)}>고치기</Button>,
              r.rule_name !== 'dev' && r.rule_name !== 'main'
                ? <Popconfirm key="d" title={`${r.rule_name} 규칙을 지울까요?`} okButtonProps={{ danger: true }} okText="지우기" onConfirm={() => remove.mutate(r.rule_name)}><Button size="small" danger type="text">지우기</Button></Popconfirm>
                : <span key="d" />,
            ]}>
              <List.Item.Meta
                title={<Typography.Text style={{ fontFamily: gh.mono }}>{r.rule_name}</Typography.Text>}
                description={<Space size={[4, 4]} wrap>{summary(r).map((t) => <Label key={t}>{t}</Label>)}</Space>} />
            </List.Item>
          )} />
      )}
      <RuleModal base={base} rule={editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); refresh(); message.success('규칙을 저장했습니다.'); }} />
    </Box>
  );
}

type RuleForm = Omit<Rule, 'approvals_whitelist_teams' | 'status_check_contexts'> & { approvals_whitelist_teams: string; status_check_contexts: string };

function RuleModal({ base, rule, onClose, onSaved }: { base: string; rule: Partial<Rule> | null; onClose: () => void; onSaved: () => void }) {
  const [form] = Form.useForm<RuleForm>();
  const isNew = !rule?.rule_name;
  const save = useMutation({
    mutationFn: (v: RuleForm) => put(`${base}/branch-protections`, {
      ...v,
      approvals_whitelist_teams: splitList(v.approvals_whitelist_teams),
      status_check_contexts: splitList(v.status_check_contexts),
    }),
    onSuccess: onSaved,
  });
  return (
    <Modal title={isNew ? '보호 규칙 추가' : `보호 규칙: ${rule?.rule_name}`} open={!!rule} onCancel={onClose} width={640} destroyOnClose
      footer={[<Button key="c" onClick={onClose}>취소</Button>, <GreenButton key="s" loading={save.isPending} onClick={() => form.submit()}>저장</GreenButton>]}>
      {save.isError && <Alert type="error" message={(save.error as Error).message} style={{ marginBottom: 12 }} />}
      {rule && (
        <Form form={form} layout="vertical" requiredMark={false} onFinish={(v) => save.mutate(v)}
          initialValues={{
            enable_push: false, enable_force_push: false, required_approvals: 1, enable_approvals_whitelist: false,
            block_on_rejected_reviews: true, block_on_codeowner_reviews: true, block_on_outdated_branch: false,
            dismiss_stale_approvals: true, enable_status_check: false, protected_file_patterns: '', require_signed_commits: false,
            ...rule,
            approvals_whitelist_teams: (rule.approvals_whitelist_teams ?? []).join(', '),
            status_check_contexts: (rule.status_check_contexts ?? []).join(', '),
          }}>
          <Form.Item name="rule_name" label="규칙 이름 (브랜치 이름 또는 패턴)" rules={[{ required: true }, { pattern: /^[A-Za-z0-9._/*-]{1,100}$/, message: '영문·숫자·. _ / * - 만' }]}>
            <Input disabled={!isNew} placeholder="release/*" style={{ fontFamily: gh.mono }} />
          </Form.Item>
          <Typography.Text strong>병합 전에 PR 필요</Typography.Text>
          <Space wrap style={{ display: 'flex', margin: '8px 0 16px' }}>
            <Form.Item name="required_approvals" label="필요한 승인 수" style={{ marginBottom: 0 }}><InputNumber min={0} max={10} /></Form.Item>
            <Form.Item name="block_on_codeowner_reviews" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>코드 소유자 승인 필요(CODEOWNERS)</Checkbox></Form.Item>
            <Form.Item name="dismiss_stale_approvals" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>새 커밋이 오면 승인 무효</Checkbox></Form.Item>
            <Form.Item name="block_on_rejected_reviews" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>변경 요청이 있으면 막기</Checkbox></Form.Item>
            <Form.Item name="block_on_outdated_branch" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>기준 브랜치 최신 반영 필요</Checkbox></Form.Item>
          </Space>
          <Form.Item name="enable_approvals_whitelist" valuePropName="checked" style={{ marginBottom: 4 }}><Checkbox>정해진 팀의 승인만 셈</Checkbox></Form.Item>
          <Form.Item name="approvals_whitelist_teams" extra="팀 이름, 쉼표로 구분. 예: db-approvers"><Input /></Form.Item>
          <Typography.Text strong>병합 전에 검사 통과 필요</Typography.Text>
          <Form.Item name="enable_status_check" valuePropName="checked" style={{ margin: '8px 0 4px' }}><Switch size="small" /></Form.Item>
          <Form.Item name="status_check_contexts" extra="검사 이름(워크플로 작업), 쉼표로 구분. 예: db-pr / verify (pull_request)"><Input /></Form.Item>
          <Typography.Text strong>push</Typography.Text>
          <Space wrap style={{ display: 'flex', margin: '8px 0 16px' }}>
            <Form.Item name="enable_push" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>직접 push 허용</Checkbox></Form.Item>
            <Form.Item name="enable_force_push" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>강제 push 허용</Checkbox></Form.Item>
            <Form.Item name="require_signed_commits" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>서명된 커밋만</Checkbox></Form.Item>
          </Space>
          <Form.Item name="protected_file_patterns" label="보호 파일 (관리자 승인 없이는 못 바꿈)" extra="세미콜론으로 구분. 예: .gitea/workflows/**;.gitea/CODEOWNERS;db/tools/**;db/admin/**">
            <Input.TextArea rows={2} style={{ fontFamily: gh.mono, fontSize: 12 }} />
          </Form.Item>
        </Form>
      )}
    </Modal>
  );
}

const splitList = (s?: string) => (s ?? '').split(',').map((x) => x.trim()).filter(Boolean);
