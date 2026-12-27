import { useMutation } from '@tanstack/react-query';
import { Alert, Button, Form, Input, Modal, Radio, Result, Select, Typography } from 'antd';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { post } from '../../api/client';

interface Req { target: string; version: string; result: 'OK' | 'FAIL'; reason: string }
interface Created { repo: string; pullNumber: number; branch: string }

const TARGETS = [
  { value: 'WORK', label: 'Shared work schema (DB_WORK)' },
  { value: 'DEV', label: 'Base schema = development DB (DB_DEV)' },
  { value: 'CI', label: 'CI schema (DB_CI)' },
  { value: 'ADMIN', label: 'Admin account (DB_ADMIN)' },
  { value: 'PROD', label: 'Production DB (DB_PROD)' },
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
      <Button disabled={!repo} onClick={() => { setOpen(true); form.setFieldsValue({ target: 'WORK', result: 'OK' }); }}>Resolve unknown run result</Button>
      <Modal open={open} onCancel={close} destroyOnHidden width={620} title="Request resolution of unknown run result"
        footer={req.data ? [<Button key="c" onClick={close}>Close</Button>]
          : [<Button key="c" onClick={close}>Cancel</Button>, <Button key="o" type="primary" loading={req.isPending} onClick={() => form.submit()}>Create PR</Button>]}>
        {req.data ? (
          <Result status="success" title={`Created PR #${req.data.pullNumber}`}
            subTitle={target === 'PROD' ? 'dba approves → merge to main → db-deploy-prod applies it on the release tag.' : 'dba approves → merge → db-admin applies it. Then re-run the stopped pipeline.'}
            extra={<Link to={`/repos/${req.data.repo}/pulls/${req.data.pullNumber}`} onClick={close}>Open PR</Link>} />
        ) : (
          <Form form={form} layout="vertical" requiredMark={false} onFinish={(v) => req.mutate(v)}>
            {req.isError && <Alert type="error" message={(req.error as Error).message} style={{ marginBottom: 12 }} />}
            <Alert type="warning" showIcon style={{ marginBottom: 12 }}
              message="Use only when a pipeline stopped with 'The result of the previous run is unknown'."
              description={<>If the connection drops while running a V, U or admin script, it is unknown whether it was applied, so the pipeline stops to avoid running it twice.
                <b>Check the target DB yourself</b> to see whether the script's statements were applied, then choose the result. If only part was applied, first submit a separate admin request to fix it.</>} />
            <Form.Item name="target" label="Target"><Select options={TARGETS} /></Form.Item>
            <Form.Item name="version" label="Change version (14-digit timestamp in the file name)" rules={[{ required: true, pattern: /^\d{14}$/, message: 'e.g. 20261228090000' }]}>
              <Input placeholder="20261228090000" style={{ fontFamily: 'monospace' }} />
            </Form.Item>
            <Form.Item name="result" label="Result">
              <Radio.Group>
                <Radio value="OK">Applied — do not run again</Radio>
                <Radio value="FAIL">Not applied — apply again on the next run</Radio>
              </Radio.Group>
            </Form.Item>
            <Form.Item name="reason" label="What you checked" rules={[{ required: true, message: 'Describe what you checked' }]}>
              <Input placeholder="e.g. column TB_ORDER.STATUS exists and its comment is set" />
            </Form.Item>
            {target === 'PROD' && (
              <Typography.Text type="secondary">For production, the PR targets <Typography.Text code>main</Typography.Text> and is applied when a release tag is created after merging.</Typography.Text>
            )}
          </Form>
        )}
      </Modal>
    </>
  );
}
