import { Button, Result } from 'antd';
import { useNavigate } from 'react-router-dom';

import { useConsoleExit } from '../../features/auth/useConsoleExit';
import { useDocumentTitle } from '../../shared/hooks/useDocumentTitle';

export function NotFoundPage() {
  useDocumentTitle('页面不存在');
  const navigate = useNavigate();
  const exit = useConsoleExit();

  return (
    <main>
      <Result
        status="404"
        title={<h1 style={{ font: 'inherit', margin: 0 }}>页面不存在</h1>}
        subTitle="请检查访问地址。"
        extra={
          <Button type="primary" loading={exit.pending} onClick={() => navigate(exit.path, { replace: true })}>
            {exit.label}
          </Button>
        }
      />
    </main>
  );
}
