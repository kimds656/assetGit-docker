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
    <Card size="small" title="열 추가·삭제 요청">
      {req.data ? (
        <Result status="success" title={`PR #${req.data.pullNumber} 을 만들었습니다`}
          subTitle={<>db-pr 검증 → 승인 → 병합되면 기준 스키마와 공용 작업 스키마에 들어갑니다. 병합 전에 시험하려면 <Typography.Text code>{req.data.branch}</Typography.Text> 를 받아 <Typography.Text code>db apply</Typography.Text>.</>}
          extra={[<Link key="o" to={`/repos/${req.data.repo}/pulls/${req.data.pullNumber}`}>PR 열기</Link>, <Button key="n" onClick={() => req.reset()}>새 요청</Button>]} />
      ) : (
        <>
          <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
            V(적용)·U(되돌리기) 스크립트를 만들어 PR 을 엽니다. 열 추가(NULL 허용 또는 기본값 있음)는 호환되는 변경이라 바로 진행하고,
            삭제·기본값 없는 NOT NULL 추가는 공용 작업 스키마를 쓰는 모두에게 영향이 있어 미리 알려야 합니다.
          </Typography.Paragraph>
          {req.isError && <Alert type="error" message={(req.error as Error).message} style={{ marginBottom: 12 }} />}
          <Form form={form} layout="vertical" requiredMark={false} onFinish={(v) => req.mutate(v)}
            initialValues={{ schema: org.toUpperCase(), action: 'ADD', notNull: false, baseBranch: 'dev' }}>
            <Row gutter={12}>
              <Col span={6}>
                <Form.Item name="repo" label="저장소 (db/ 가 있는 곳)" rules={[{ required: true, message: '저장소' }]}>
                  <Select loading={repos.isLoading} showSearch options={(repos.data?.items ?? []).map((r) => ({ value: r.name, label: r.name }))} />
                </Form.Item>
              </Col>
              <Col span={4}><Form.Item name="schema" label="스키마(원문 이름)" normalize={(v: string) => v?.toUpperCase()}><Input /></Form.Item></Col>
              <Col span={7}><Form.Item name="table" label="표" rules={[{ required: true, message: '표 이름' }]} normalize={(v: string) => v?.toUpperCase()}><Input placeholder="TB_SETTLE" /></Form.Item></Col>
              <Col span={7}>
                <Form.Item name="action" label="변경">
                  <Radio.Group optionType="button" options={[{ value: 'ADD', label: '열 추가' }, { value: 'DROP', label: '열 삭제' }]} />
                </Form.Item>
              </Col>
            </Row>
            <Row gutter={12}>
              <Col span={6}><Form.Item name="column" label="열" rules={[{ required: true, message: '열 이름' }]} normalize={(v: string) => v?.toUpperCase()}><Input placeholder="REMARK" /></Form.Item></Col>
              <Col span={6}>
                <Form.Item name="type" label={action === 'DROP' ? '지금 형식 (되돌리기용)' : '형식'} rules={[{ required: true, message: '형식' }]}>
                  <Input placeholder="VARCHAR2(200 CHAR)" />
                </Form.Item>
              </Col>
              {action === 'ADD' && (
                <>
                  <Col span={4}><Form.Item name="defaultValue" label="기본값 (선택)"><Input placeholder="0, 'N', SYSDATE" /></Form.Item></Col>
                  <Col span={3}><Form.Item name="notNull" label=" " valuePropName="checked"><Checkbox>NOT NULL</Checkbox></Form.Item></Col>
                  <Col span={5}><Form.Item name="comment" label="열 설명 (COMMENT)"><Input /></Form.Item></Col>
                </>
              )}
            </Row>
            <Row gutter={12}>
              <Col span={4}><Form.Item name="baseBranch" label="PR 기준 브랜치"><Input /></Form.Item></Col>
              <Col span={14}><Form.Item name="reason" label="사유"><Input placeholder="예: 정산 비고 입력 요구(#123)" /></Form.Item></Col>
              <Col span={6} style={{ display: 'flex', alignItems: 'flex-end', paddingBottom: 24 }}>
                <Button type="primary" htmlType="submit" loading={req.isPending} danger={breaking}>{breaking ? 'PR 만들기 (호환 안 됨)' : 'PR 만들기'}</Button>
              </Col>
            </Row>
            {breaking && (
              <Alert type="warning" showIcon message="호환 안 되는 변경입니다"
                description={action === 'DROP'
                  ? '열을 지우면 그 열을 쓰는 프로시저·매퍼가 공용 작업 스키마에서 바로 깨집니다. 같은 PR 에서 함께 고치고, 병합 전에 알리세요. 지운 데이터는 되돌리기(U)로 돌아오지 않습니다.'
                  : '기본값 없는 NOT NULL 열은 열을 적지 않는 INSERT 를 깨뜨립니다. 기본값을 주거나, NULL 허용으로 추가한 뒤 데이터를 채우고 다음 PR 에서 NOT NULL 로 바꾸세요.'} />
            )}
          </Form>
        </>
      )}
    </Card>
  );
}
