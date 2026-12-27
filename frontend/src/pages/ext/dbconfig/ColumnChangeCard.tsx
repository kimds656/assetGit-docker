import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, Button, Card, Checkbox, Col, Form, Input, Radio, Result, Row, Select, Typography } from 'antd';
import { Link } from 'react-router-dom';
import { api, post } from '../../../api/client';
import { Page } from '../../../util/format';

interface Created { repo: string; pullNumber: number; branch: string; files: string[] }
interface ColForm { repo: string; schema: string; table: string; action: 'ADD' | 'DROP'; column: string; type: string; notNull: boolean; defaultValue?: string; comment?: string; baseBranch: string; reason?: string }

/**
 * 열 추가·삭제 요청: V/U 스크립트 짝을 만들어 PR 을 연다(서버 DbWorkRequestController).
 * 호환 안 되는 변경(삭제, 기본값 없는 NOT NULL 추가)은 PR 제목·체크리스트로 공지를 요구한다.
 */
export default function ColumnChangeCard({ org }: { org: string }) {
  const [form] = Form.useForm<ColForm>();
  const repos = useQuery({ queryKey: ['repos', 'org', org], queryFn: () => api<Page<{ name: string }>>(`/repos?org=${org}&limit=50`), enabled: !!org });
  const action = Form.useWatch('action', form) ?? 'ADD';
  const notNull = Form.useWatch('notNull', form);
  const def = Form.useWatch('defaultValue', form);
  const breaking = action === 'DROP' || (notNull && !def);
  const req = useMutation({
    mutationFn: (v: ColForm) => post<Created>(`/repos/${encodeURIComponent(org)}/${encodeURIComponent(v.repo)}/db/column-change`, v),
  });

  return (
    <Card size="small" title="Column change request (add / drop)">
      {req.data ? (
        <Result status="success" title={`Created pull request #${req.data.pullNumber}`}
          subTitle={<>Once db-pr validation passes and the pull request is approved and merged, the change goes into the baseline schema and the shared work schema. To try it in the shared work schema before merging, run Pipelines → db-me on <Typography.Text code>{req.data.branch}</Typography.Text> (action=apply).</>}
          extra={[<Link key="o" to={`/repos/${req.data.repo}/pulls/${req.data.pullNumber}`}>Open pull request</Link>, <Button key="n" onClick={() => req.reset()}>New request</Button>]} />
      ) : (
        <>
          <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
            Generates V (apply) and U (undo) scripts and opens a pull request. Adding a column (nullable or with a default) is a compatible change and proceeds right away;
            dropping a column or adding a NOT NULL column without a default affects everyone using the shared work schema, so announce it in advance.
          </Typography.Paragraph>
          {req.isError && <Alert type="error" message={(req.error as Error).message} style={{ marginBottom: 12 }} />}
          <Form form={form} layout="vertical" requiredMark={false} onFinish={(v) => req.mutate(v)}
            initialValues={{ schema: org.toUpperCase(), action: 'ADD', notNull: false, baseBranch: 'dev' }}>
            <Row gutter={12}>
              <Col span={6}>
                <Form.Item name="repo" label="Repository (with a db/ folder)" rules={[{ required: true, message: 'Choose a repository' }]}>
                  <Select loading={repos.isLoading} showSearch options={(repos.data?.items ?? []).map((r) => ({ value: r.name, label: r.name }))} />
                </Form.Item>
              </Col>
              <Col span={4}><Form.Item name="schema" label="Schema (original name)" normalize={(v: string) => v?.toUpperCase()}><Input /></Form.Item></Col>
              <Col span={7}><Form.Item name="table" label="Table" rules={[{ required: true, message: 'Enter a table name' }]} normalize={(v: string) => v?.toUpperCase()}><Input placeholder="TB_SETTLE" /></Form.Item></Col>
              <Col span={7}>
                <Form.Item name="action" label="Change">
                  <Radio.Group optionType="button" options={[{ value: 'ADD', label: 'Add column' }, { value: 'DROP', label: 'Drop column' }]} />
                </Form.Item>
              </Col>
            </Row>
            <Row gutter={12}>
              <Col span={6}><Form.Item name="column" label="Column" rules={[{ required: true, message: 'Enter a column name' }]} normalize={(v: string) => v?.toUpperCase()}><Input placeholder="REMARK" /></Form.Item></Col>
              <Col span={6}>
                <Form.Item name="type" label={action === 'DROP' ? 'Current type (for undo)' : 'Type'} rules={[{ required: true, message: 'Enter a type' }]}>
                  <Input placeholder="VARCHAR2(200 CHAR)" />
                </Form.Item>
              </Col>
              {action === 'ADD' && (
                <>
                  <Col span={4}><Form.Item name="defaultValue" label="Default (optional)"><Input placeholder="0, 'N', SYSDATE" /></Form.Item></Col>
                  <Col span={3}><Form.Item name="notNull" label=" " valuePropName="checked"><Checkbox>NOT NULL</Checkbox></Form.Item></Col>
                  <Col span={5}><Form.Item name="comment" label="Column comment (COMMENT)"><Input /></Form.Item></Col>
                </>
              )}
            </Row>
            <Row gutter={12}>
              <Col span={4}><Form.Item name="baseBranch" label="Base branch"><Input /></Form.Item></Col>
              <Col span={14}><Form.Item name="reason" label="Reason"><Input placeholder="e.g. Settlement remarks requested (#123)" /></Form.Item></Col>
              <Col span={6} style={{ display: 'flex', alignItems: 'flex-end', paddingBottom: 24 }}>
                <Button type="primary" htmlType="submit" loading={req.isPending} danger={breaking}>{breaking ? 'Create pull request (breaking)' : 'Create pull request'}</Button>
              </Col>
            </Row>
            {breaking && (
              <Alert type="warning" showIcon message="This is a breaking change"
                description={action === 'DROP'
                  ? 'Dropping a column immediately breaks procedures and mappers that use it in the shared work schema. Fix them in the same pull request and announce the change before merging. Dropped data is not restored by the undo (U) script.'
                  : 'A NOT NULL column without a default breaks INSERT statements that do not list their columns. Give it a default, or add it as nullable, fill in the data, and make it NOT NULL in a later pull request.'} />
            )}
          </Form>
        </>
      )}
    </Card>
  );
}
