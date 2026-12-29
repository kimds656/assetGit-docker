import { Alert, Button, Card, Form, Input } from 'antd';
import { useEffect, useState } from 'react';
import { ApiError, api, post } from '../../api/client';
import { CurrentUser, useSession } from '../../store/session';

/** SCM-001 로그인. 사내 AD 계정(개발 PC 는 가짜 계정). */
export default function LoginPage() {
  const setUser = useSession((s) => s.setUser);
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [form] = Form.useForm();

  // 개발 PC(가짜 계정 모드)면 서버가 주는 기본 아이디·비밀번호를 채운다. 운영은 빈 값.
  useEffect(() => {
    api<{ username?: string; password?: string }>('/auth/defaults')
      .then((d) => { if (d.username) form.setFieldsValue({ username: d.username, password: d.password }); })
      .catch(() => undefined);
  }, [form]);

  const submit = async (v: { username: string; password: string }) => {
    setBusy(true);
    setError(undefined);
    try {
      setUser(await post<CurrentUser>('/auth/login', v));
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'Sign-in failed.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div style={{ display: 'flex', justifyContent: 'center', paddingTop: 120 }}>
      <Card title="Sign in to assetGit" style={{ width: 360 }}>
        {error && <Alert type="error" message={error} style={{ marginBottom: 16 }} />}
        <Form form={form} layout="vertical" onFinish={submit}>
          <Form.Item name="username" label="Username or email" rules={[{ required: true }]}>
            <Input autoComplete="username" autoFocus />
          </Form.Item>
          <Form.Item name="password" label="Password" rules={[{ required: true }]}>
            <Input.Password autoComplete="current-password" />
          </Form.Item>
          <Button type="primary" htmlType="submit" block loading={busy}>Sign in</Button>
          <div style={{ marginTop: 12, fontSize: 12, color: '#59636e' }}>
            Forgot your password? Ask an assetGit admin to set a new one (Administration → Users → Edit). AD accounts change it in AD.
          </div>
        </Form>
      </Card>
    </div>
  );
}
