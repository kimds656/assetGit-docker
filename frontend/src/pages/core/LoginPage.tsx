import { Alert, Button, Card, Form, Input } from 'antd';
import { useState } from 'react';
import { ApiError, post } from '../../api/client';
import { CurrentUser, useSession } from '../../store/session';

/** SCM-001 로그인. 사내 AD 계정(개발 PC 는 가짜 계정). */
export default function LoginPage() {
  const setUser = useSession((s) => s.setUser);
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);

  const submit = async (v: { username: string; password: string }) => {
    setBusy(true);
    setError(undefined);
    try {
      setUser(await post<CurrentUser>('/auth/login', v));
    } catch (e) {
      setError(e instanceof ApiError ? e.message : '로그인하지 못했습니다.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div style={{ display: 'flex', justifyContent: 'center', paddingTop: 120 }}>
      <Card title="asset-cms 로그인" style={{ width: 360 }}>
        {error && <Alert type="error" message={error} style={{ marginBottom: 16 }} />}
        <Form layout="vertical" onFinish={submit}>
          <Form.Item name="username" label="아이디" rules={[{ required: true }]}>
            <Input autoComplete="username" autoFocus />
          </Form.Item>
          <Form.Item name="password" label="비밀번호" rules={[{ required: true }]}>
            <Input.Password autoComplete="current-password" />
          </Form.Item>
          <Button type="primary" htmlType="submit" block loading={busy}>로그인</Button>
        </Form>
      </Card>
    </div>
  );
}
