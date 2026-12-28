import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, Button, Card, Col, Form, Input, Result, Row, Select, Space, Table, Typography } from 'antd';
import { Link } from 'react-router-dom';
import { api, post } from '../../../api/client';
import { Page } from '../../../util/format';

interface PlanItem { table: string; where: string; sql: string; rows?: number; error?: string }
interface Plan { items: PlanItem[]; countedWith: string | null }
interface Created { repo: string; pullNumber: number; branch: string; plan: Plan }
interface LoadForm { repo: string; schema: string; text: string; baseBranch: string; reason: string }

const EXAMPLE = `@load TB_SETTLE WHERE SETTLE_YM = '202612' AND CUST_ID = 'C001'
@load TB_SETTLE_DTL WHERE SETTLE_NO IN (SELECT SETTLE_NO FROM ICAM.TB_SETTLE WHERE SETTLE_YM = '202612' AND CUST_ID = 'C001')`;

/**
 * 시험 데이터 적재 요청(개발 DB → 공용 작업 스키마, 조건에 맞는 행만).
 * 추출 조건은 개발자가 Claude Code(/test-data)로 만들어 붙여 넣는다 → 건수 미리보기 → PR(추출 SQL·건수) → dba 확인·승인 → 병합 → db-admin 적재.
 */
export default function DataLoadCard({ org }: { org: string }) {
  const [form] = Form.useForm<LoadForm>();
  const repos = useQuery({ queryKey: ['repos', 'org', org], queryFn: () => api<Page<{ name: string }>>(`/repos?org=${org}&limit=50`), enabled: !!org });
  const path = (repo: string) => `/repos/${encodeURIComponent(org)}/${encodeURIComponent(repo)}/db/data-load`;
  const preview = useMutation({ mutationFn: (v: LoadForm) => post<Plan>(`${path(v.repo)}/preview`, v) });
  const req = useMutation({ mutationFn: (v: LoadForm) => post<Created>(path(v.repo), v) });
  const plan = req.data?.plan ?? preview.data;

  const runPreview = async () => {
    const v = await form.validateFields(['repo', 'schema', 'text']);
    preview.mutate({ ...form.getFieldsValue(), ...v });
  };

  return (
    <Card size="small" title="Test data load request (dev DB → shared work schema)">
      {req.data ? (
        <Result status="success" title={`Created pull request #${req.data.pullNumber}`}
          subTitle="The extraction SQL and row counts are in the pull request. After dba approval and merge, db-admin loads the rows into the shared work schema and you get a notice."
          extra={[<Link key="o" to={`/repos/${req.data.repo}/pulls/${req.data.pullNumber}`}>Open pull request</Link>, <Button key="n" onClick={() => { req.reset(); preview.reset(); }}>New request</Button>]} />
      ) : (
        <>
          <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
            When the shared work schema lacks the rows your change needs, copy just those rows from the dev DB. Generate the lines in VS Code with
            Claude Code <Typography.Text code>/test-data</Typography.Text> (or write them), paste them here, check the row counts and request.
            Shared rows with the same primary key are overwritten; other rows are not touched. List parent tables first.
          </Typography.Paragraph>
          {(req.isError || preview.isError) && <Alert type="error" message={((req.error ?? preview.error) as Error).message} style={{ marginBottom: 12 }} />}
          <Form form={form} layout="vertical" requiredMark={false} onFinish={(v) => req.mutate(v)} initialValues={{ schema: org.toUpperCase(), baseBranch: 'dev' }}>
            <Row gutter={12}>
              <Col span={8}>
                <Form.Item name="repo" label="Repository (with a db/ folder)" rules={[{ required: true, message: 'Choose a repository' }]}>
                  <Select loading={repos.isLoading} showSearch options={(repos.data?.items ?? []).map((r) => ({ value: r.name, label: r.name }))} />
                </Form.Item>
              </Col>
              <Col span={4}><Form.Item name="schema" label="Schema (original name)" normalize={(v: string) => v?.toUpperCase()}><Input /></Form.Item></Col>
              <Col span={4}><Form.Item name="baseBranch" label="Base branch"><Input /></Form.Item></Col>
            </Row>
            <Form.Item name="text" label="Extraction conditions (one table per line: @load TABLE WHERE condition)" rules={[{ required: true, message: 'Paste the @load lines' }]}>
              <Input.TextArea rows={6} placeholder={EXAMPLE} style={{ fontFamily: 'ui-monospace, SFMono-Regular, Consolas, monospace', fontSize: 12 }} onChange={() => preview.reset()} />
            </Form.Item>
            <Form.Item name="reason" label="Reason (what you will test)" rules={[{ required: true, message: 'Enter a reason' }]}>
              <Input placeholder="e.g. #123 settlement round-off: customer C001, December 2026" />
            </Form.Item>
            {plan && (
              <>
                <Table<PlanItem> size="small" rowKey="table" pagination={false} dataSource={plan.items} style={{ marginBottom: 12 }}
                  columns={[
                    { title: '#', width: 40, render: (_, __, i) => i + 1 },
                    { title: 'Extraction SQL', render: (_, it) => <Typography.Text code style={{ fontSize: 12 }}>{it.sql}</Typography.Text> },
                    { title: 'Rows (dev DB)', width: 160, render: (_, it) => (it.rows != null ? it.rows.toLocaleString() : it.error ? <Typography.Text type="danger">{it.error}</Typography.Text> : '–') },
                  ]} />
                {!plan.countedWith && <Alert type="info" showIcon style={{ marginBottom: 12 }} message="Row counts not available: no READONLY or DEV connection is registered for this system. The run log will show them." />}
              </>
            )}
            <Space>
              <Button onClick={runPreview} loading={preview.isPending}>Check row counts</Button>
              <Button type="primary" htmlType="submit" loading={req.isPending}>Create pull request</Button>
            </Space>
          </Form>
        </>
      )}
    </Card>
  );
}
