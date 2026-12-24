import { Button, Card, Result, Space, Typography } from 'antd';
import { useState } from 'react';
import { createRoot } from 'react-dom/client';
import { DesignProvider } from '@saasforge/platform-console';
import { adminTheme } from '../src/app/providers/theme';
import '../src/shared/styles/global.css';

function Consent() {
  const [decision, setDecision] = useState('');
  function finish(action: string) {
    const channel = new BroadcastChannel(location.hash.slice(1));
    channel.postMessage(action);
    channel.close();
    setDecision(action);
  }
  return (
    <main style={{ maxWidth: 480, margin: '12vh auto', padding: 16 }}>
      <Card>
        {decision ? (
          <Result
            status={decision === 'approve' ? 'success' : 'info'}
            title={decision === 'approve' ? '已同意演示授权' : '已拒绝演示授权'}
            extra={<Button onClick={() => window.close()}>返回控制台</Button>}
          />
        ) : (
          <>
            <Typography.Text type="secondary">SaaSForge · 本地演示</Typography.Text>
            <Typography.Title level={2}>允许连接使用演示账号？</Typography.Title>
            <Typography.Paragraph>授权结果仅回传到发起请求的原型窗口。此操作不会连接外部账号。</Typography.Paragraph>
            <Space>
              <Button onClick={() => finish('deny')}>拒绝</Button>
              <Button type="primary" onClick={() => finish('approve')}>
                同意授权
              </Button>
            </Space>
          </>
        )}
      </Card>
    </main>
  );
}
createRoot(document.getElementById('root')!).render(
  <DesignProvider theme={adminTheme}>
    <Consent />
  </DesignProvider>
);
