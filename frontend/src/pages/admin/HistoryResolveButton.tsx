import { useMutation } from '@tanstack/react-query';
import { Alert, Button, Form, Input, Modal, Radio, Result, Select, Typography } from 'antd';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { post } from '../../api/client';

interface Req { target: string; version: string; result: 'OK' | 'FAIL'; reason: string }
interface Created { repo: string; pullNumber: number; branch: string }

const TARGETS = [
  { value: 'WORK', label: '공용 작업 스키마 (DB_WORK)' },
  { value: 'DEV', label: '기준 스키마 = 개발 DB (DB_DEV)' },
  { value: 'CI', label: 'CI 스키마 (DB_CI)' },
  { value: 'ADMIN', label: '관리 계정 (DB_ADMIN)' },
  { value: 'PROD', label: '운영 DB (DB_PROD)' },
];

/**
 * 실행 결과 불명 확인 처리 요청. 파이프라인이 "지난 실행 결과를 알 수 없습니다"로 멈췄을 때,
 * DBA 가 대상 DB 를 확인한 결과를 db/admin 요청 파일(@history-resolve)로 남긴다(PR → dba 승인 → 병합).
 */
export default function HistoryResolveButton({ systemId, repo }: { systemId: string; repo?: string }) {
  const [open, setOpen] = useState(false);
  const [form] = Form.useForm<Req>();
  const target = Form.useWatch('target', form);
  const req = useMutation({ mutationFn: (v: Req) => post<Created>('/admin/db-history/resolve', { ...v, systemId, repo }) });
  const close = () => { setOpen(false); req.reset(); form.resetFields(); };

  return (
    <>
      <Button disabled={!repo} onClick={() => { setOpen(true); form.setFieldsValue({ target: 'WORK', result: 'OK' }); }}>실행 결과 확인 처리</Button>
      <Modal open={open} onCancel={close} destroyOnClose width={620} title="실행 결과 확인 처리 요청 (결과 불명)"
        footer={req.data ? [<Button key="c" onClick={close}>닫기</Button>]
          : [<Button key="c" onClick={close}>취소</Button>, <Button key="o" type="primary" loading={req.isPending} onClick={() => form.submit()}>PR 만들기</Button>]}>
        {req.data ? (
          <Result status="success" title={`PR #${req.data.pullNumber} 을 만들었습니다`}
            subTitle={target === 'PROD' ? 'dba 승인 → main 병합 → 릴리스 태그 때 db-deploy-prod 가 처리합니다.' : 'dba 승인 → 병합 → db-admin 이 처리합니다. 그 뒤 멈췄던 파이프라인을 다시 실행하세요.'}
            extra={<Link to={`/repos/${req.data.repo}/pulls/${req.data.pullNumber}`} onClick={close}>PR 열기</Link>} />
        ) : (
          <Form form={form} layout="vertical" requiredMark={false} onFinish={(v) => req.mutate(v)}>
            {req.isError && <Alert type="error" message={(req.error as Error).message} style={{ marginBottom: 12 }} />}
            <Alert type="warning" showIcon style={{ marginBottom: 12 }}
              message="파이프라인이 '지난 실행 결과를 알 수 없습니다'로 멈췄을 때만 씁니다."
              description={<>V·U·관리 스크립트 실행 중 접속이 끊기면 실제로 들어갔는지 알 수 없어, 겹쳐 실행하지 않도록 멈춥니다.
                대상 DB 에서 그 스크립트의 문장이 들어갔는지 <b>직접 확인한 뒤</b> 결과를 고르세요. 일부만 들어갔으면 먼저 손으로 맞추는 관리 요청을 따로 올립니다.</>} />
            <Form.Item name="target" label="대상"><Select options={TARGETS} /></Form.Item>
            <Form.Item name="version" label="변경 번호 (파일 이름의 14자리 시각)" rules={[{ required: true, pattern: /^\d{14}$/, message: '예: 20261228090000' }]}>
              <Input placeholder="20261228090000" style={{ fontFamily: 'monospace' }} />
            </Form.Item>
            <Form.Item name="result" label="확인 결과">
              <Radio.Group>
                <Radio value="OK">적용됨 — 다시 실행하지 않음</Radio>
                <Radio value="FAIL">적용 안 됨 — 다음 실행에서 다시 적용</Radio>
              </Radio.Group>
            </Form.Item>
            <Form.Item name="reason" label="확인한 것" rules={[{ required: true, message: '무엇을 확인했는지 적으세요' }]}>
              <Input placeholder="예: TB_SETTLE.FEE_RATE 열이 있고 주석까지 들어가 있음" />
            </Form.Item>
            {target === 'PROD' && (
              <Typography.Text type="secondary">운영은 <Typography.Text code>main</Typography.Text> 으로 PR 을 만들고, 병합 뒤 릴리스 태그를 만들 때 처리됩니다.</Typography.Text>
            )}
          </Form>
        )}
      </Modal>
    </>
  );
}
