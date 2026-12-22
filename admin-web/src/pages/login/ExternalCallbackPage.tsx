import { Alert, Button, Card, Typography } from 'antd';
import { useEffect, useState } from 'react';
import { useLoaderData, useNavigate, useParams } from 'react-router-dom';
import { useAuth } from '../../features/auth/AuthProvider';
import type { externalLoginCallbackLoader } from '../../features/auth/externalCallbackLoader';
import { resolvePostLoginPath } from '../../features/auth/tenantSwitchLanding';
import { useDocumentTitle } from '../../shared/hooks/useDocumentTitle';
import './LoginPage.css';

export function ExternalCallbackPage() {
  useDocumentTitle('外部登录');
  const data = useLoaderData() as Awaited<ReturnType<typeof externalLoginCallbackLoader>>;
  const { provider } = useParams();
  const { acceptExternalLogin } = useAuth();
  const navigate = useNavigate();
  const [error, setError] = useState(data.error);
  useEffect(() => {
    let current = true;
    const login = data.login;
    if (login) void Promise.resolve().then(() => login.accept(acceptExternalLogin)).then(result => {
      if (!current) return;
      if (result.status === 'AUTHENTICATED') navigate(resolvePostLoginPath(result.me, login.returnPath), { replace: true });
      else navigate('/login', { replace: true, state: { from: login.returnPath } });
    }).catch(() => { if (current) setError('登录尝试已失效，请重新登录'); });
    return () => { current = false; };
  }, [data, acceptExternalLogin, navigate]);
  return <main className="login-page"><Card className="login-page__card" style={{ width: 'min(420px, 100%)', margin: 'auto' }}>
    <Typography.Title level={1}>外部登录</Typography.Title>
    <Alert showIcon type={error ? 'error' : 'info'} message={error ?? `正在完成${provider ?? ''}登录`} />
    {error && <Button type="primary" block style={{ marginTop: 16, minHeight: 44 }} onClick={() => navigate('/login', { replace: true })}>返回登录</Button>}
  </Card></main>;
}
