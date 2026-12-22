import { Button, Result, Space } from 'antd';
import { useLocation, useNavigate } from 'react-router-dom';

import { useAuth } from '../../features/auth/AuthProvider';
import { useConsoleExit } from '../../features/auth/useConsoleExit';
import { useDocumentTitle } from '../../shared/hooks/useDocumentTitle';

export function ForbiddenPage() {
  const navigate = useNavigate();
  const { isAuthenticated, logout } = useAuth();
  const exit = useConsoleExit();
  const { state } = useLocation();
  const reason = state?.reason === 'tenant-type'
    ? '当前租户类型不支持访问该页面。'
    : '当前账号没有访问该页面的权限。';
  useDocumentTitle('无权访问');

  return (
    <main>
      <Result
        status="403"
        title={<h1 style={{ font: 'inherit', margin: 0 }}>无权访问</h1>}
        subTitle={reason}
        extra={
          <Space wrap>
            <Button type="primary" loading={exit.pending} onClick={() => navigate(exit.path, { replace: true })}>
              {exit.label}
            </Button>
            {isAuthenticated && <Button onClick={() => { logout(); navigate('/login', { replace: true }); }}>
              退出登录
            </Button>}
          </Space>
        }
      />
    </main>
  );
}
