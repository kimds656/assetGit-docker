import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiOutlined, BranchesOutlined, KeyOutlined, LockOutlined, MailOutlined, SettingOutlined, TagOutlined, TeamOutlined, WarningOutlined } from '@ant-design/icons';
import { SideItem, SideNav } from '../../layout/GhNav';
import { Alert, App, Button, Checkbox, Divider, Form, Input, InputNumber, List, Modal, Popconfirm, Space, Switch, Typography } from 'antd';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';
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
  const [sp] = useSearchParams();
  const [sec, setSec] = useState(sp.get('sec') ?? 'general');
  // GitHub 저장소 Settings 왼쪽 메뉴 순서·묶음.
  const items: SideItem[] = [
    { key: 'general', label: 'General', icon: <SettingOutlined /> },
    { group: 'Access' },
    { key: 'access', label: 'Collaborators and teams', icon: <TeamOutlined /> },
    { group: 'Code and automation' },
    { key: 'branches', label: 'Branches', icon: <BranchesOutlined /> },
    { key: 'tags', label: 'Tags', icon: <TagOutlined /> },
    { key: 'hooks', label: 'Webhooks', icon: <ApiOutlined /> },
    { key: 'notify', label: 'Notification mail', icon: <MailOutlined /> },
    { group: 'Security' },
    { key: 'keys', label: 'Deploy keys', icon: <KeyOutlined /> },
    { key: 'actions', label: 'Secrets and variables', icon: <LockOutlined /> },
    { divider: true },
    { key: 'danger', label: <span style={{ color: '#d1242f' }}>Danger zone</span>, icon: <WarningOutlined /> },
  ];
  const base = `/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}`;
  return (
    <div style={{ display: 'flex', gap: 32, alignItems: 'flex-start', flexWrap: 'wrap' }}>
      <div style={{ width: 240, flex: 'none' }}><SideNav items={items} active={sec} onSelect={setSec} /></div>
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
    ['Initial source pushed', !s.empty],
    ['main branch', s.hasMain],
    ['dev branch', s.hasDev],
    ['Default branch is dev', s.defaultBranch === 'dev'],
    ['dev protection rule', s.protections.includes('dev')],
    ['main protection rule', s.protections.includes('main')],
  ] : [];
  const done = checks.length > 0 && checks.every(([, v]) => v);

  return (
    <Box title="Initial setup" extra={done ? <Label color={gh.success}>Done</Label> : <Label color={gh.attention}>To do</Label>}>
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
            <Alert type="info" showIcon message="First push the initial source to main using Quick setup on the Code tab." />
          ) : (
            <Space direction="vertical">
              <Checkbox checked={opts.createDev} onChange={(e) => setOpts({ ...opts, createDev: e.target.checked })}>Create dev from main (if missing)</Checkbox>
              <Checkbox checked={opts.defaultDev} onChange={(e) => setOpts({ ...opts, defaultDev: e.target.checked })}>Set default branch to dev</Checkbox>
              <Checkbox checked={opts.protect} onChange={(e) => setOpts({ ...opts, protect: e.target.checked })}>
                Add dev and main protection rules <Typography.Text type="secondary">(same values as ops/payloads/protect-dev.json and protect-main.json)</Typography.Text>
              </Checkbox>
              <GreenButton loading={run.isPending} onClick={() => run.mutate()}>Finish initial setup</GreenButton>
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
  if (!r.enable_push) out.push('No direct push');
  if (r.enable_force_push) out.push('Force push allowed');
  if (r.required_approvals > 0) out.push(`${r.required_approvals} approval(s) required`);
  if (r.block_on_codeowner_reviews) out.push('Code owner review');
  if (r.enable_approvals_whitelist && r.approvals_whitelist_teams?.length) out.push(`Approving teams: ${r.approvals_whitelist_teams.join(', ')}`);
  if (r.dismiss_stale_approvals) out.push('Dismiss stale approvals');
  if (r.block_on_outdated_branch) out.push('Branch must be up to date');
  if (r.enable_status_check) out.push(`Status checks: ${(r.status_check_contexts ?? []).join(', ') || '(none specified)'}`);
  if (r.protected_file_patterns) out.push(`Protected files: ${r.protected_file_patterns}`);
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
    onSuccess: () => { message.success('Rule deleted.'); refresh(); },
    onError: (e: Error) => message.error(e.message),
  });
  const forbidden = rules.error instanceof ApiError && rules.error.status === 403;

  return (
    <Box title="Branch protection rules" extra={!forbidden && <Button size="small" onClick={() => setEditing({ rule_name: '', required_approvals: 1, enable_push: false, block_on_rejected_reviews: true, block_on_codeowner_reviews: true, dismiss_stale_approvals: true })}>Add rule</Button>}>
      <Typography.Paragraph type="secondary">
        Protected branches cannot be pushed to directly; changes are merged only through approved pull requests. A rule name is a branch name or a pattern such as <Typography.Text code>release/*</Typography.Text>.
      </Typography.Paragraph>
      {forbidden && <Alert type="warning" showIcon message="You need admin access to this repository to view and edit protection rules." />}
      {rules.isError && !forbidden && <Alert type="error" message={(rules.error as Error).message} />}
      {!forbidden && (
        <List loading={rules.isLoading} dataSource={rules.data ?? []} locale={{ emptyText: 'No branch protection rules. Every branch in this repository can be pushed to directly.' }}
          renderItem={(r) => (
            <List.Item actions={[
              <Button key="e" size="small" onClick={() => setEditing(r)}>Edit</Button>,
              r.rule_name !== 'dev' && r.rule_name !== 'main'
                ? <Popconfirm key="d" title={`Delete the ${r.rule_name} rule?`} okButtonProps={{ danger: true }} okText="Delete" onConfirm={() => remove.mutate(r.rule_name)}><Button size="small" danger type="text">Delete</Button></Popconfirm>
                : <span key="d" />,
            ]}>
              <List.Item.Meta
                title={<Typography.Text style={{ fontFamily: gh.mono }}>{r.rule_name}</Typography.Text>}
                description={<Space size={[4, 4]} wrap>{summary(r).map((t) => <Label key={t}>{t}</Label>)}</Space>} />
            </List.Item>
          )} />
      )}
      <RuleModal base={base} rule={editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); refresh(); message.success('Rule saved.'); }} />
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
    <Modal title={isNew ? 'Add branch protection rule' : `Branch protection rule: ${rule?.rule_name}`} open={!!rule} onCancel={onClose} width={640} destroyOnHidden
      footer={[<Button key="c" onClick={onClose}>Cancel</Button>, <GreenButton key="s" loading={save.isPending} onClick={() => form.submit()}>Save changes</GreenButton>]}>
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
          <Form.Item name="rule_name" label="Branch name pattern" rules={[{ required: true }, { pattern: /^[A-Za-z0-9._/*-]{1,100}$/, message: 'Letters, digits and . _ / * - only' }]}>
            <Input disabled={!isNew} placeholder="release/*" style={{ fontFamily: gh.mono }} />
          </Form.Item>
          <Typography.Text strong>Require a pull request before merging</Typography.Text>
          <Space wrap style={{ display: 'flex', margin: '8px 0 16px' }}>
            <Form.Item name="required_approvals" label="Required number of approvals" style={{ marginBottom: 0 }}><InputNumber min={0} max={10} /></Form.Item>
            <Form.Item name="block_on_codeowner_reviews" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>Require review from Code Owners (CODEOWNERS)</Checkbox></Form.Item>
            <Form.Item name="dismiss_stale_approvals" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>Dismiss stale approvals when new commits are pushed</Checkbox></Form.Item>
            <Form.Item name="block_on_rejected_reviews" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>Block merge on requested changes</Checkbox></Form.Item>
            <Form.Item name="block_on_outdated_branch" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>Require branches to be up to date before merging</Checkbox></Form.Item>
          </Space>
          <Form.Item name="enable_approvals_whitelist" valuePropName="checked" style={{ marginBottom: 4 }}><Checkbox>Count approvals only from specified teams</Checkbox></Form.Item>
          <Form.Item name="approvals_whitelist_teams" extra="Team names, comma-separated. e.g. db-approvers"><Input /></Form.Item>
          <Typography.Text strong>Require status checks to pass before merging</Typography.Text>
          <Form.Item name="enable_status_check" valuePropName="checked" style={{ margin: '8px 0 4px' }}><Switch size="small" /></Form.Item>
          <Form.Item name="status_check_contexts" extra="Status check names (workflow jobs), comma-separated. e.g. db-pr / verify (pull_request)"><Input /></Form.Item>
          <Typography.Text strong>push</Typography.Text>
          <Space wrap style={{ display: 'flex', margin: '8px 0 16px' }}>
            <Form.Item name="enable_push" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>Allow direct pushes</Checkbox></Form.Item>
            <Form.Item name="enable_force_push" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>Allow force pushes</Checkbox></Form.Item>
            <Form.Item name="require_signed_commits" valuePropName="checked" style={{ marginBottom: 0 }}><Checkbox>Require signed commits</Checkbox></Form.Item>
          </Space>
          <Form.Item name="protected_file_patterns" label="Protected file patterns (cannot be changed without admin approval)" extra="Semicolon-separated. e.g. .gitea/workflows/**;.gitea/CODEOWNERS;db/tools/**;db/admin/**">
            <Input.TextArea rows={2} style={{ fontFamily: gh.mono, fontSize: 12 }} />
          </Form.Item>
        </Form>
      )}
    </Modal>
  );
}

const splitList = (s?: string) => (s ?? '').split(',').map((x) => x.trim()).filter(Boolean);
