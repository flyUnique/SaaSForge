import { Alert, Button, Card, Flex, Typography } from 'antd';
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useDocumentTitle } from '../src/shared/hooks/useDocumentTitle';
import { cancelScan, canConfirmScan, confirmScan, scanRoute } from './mocks/externalLogin';

export function DemoScan() {
  useDocumentTitle('钉钉登录');
  const navigate = useNavigate();
  const [valid, setValid] = useState(canConfirmScan);

  useEffect(
    () => () => {
      if (location.hash !== '#' + scanRoute && canConfirmScan()) cancelScan();
    },
    []
  );

  function back() {
    const from = cancelScan();
    navigate('/login', { replace: true, state: { from } });
  }
  function confirm() {
    const target = confirmScan();
    if (target) navigate(target, { replace: true });
    else setValid(false);
  }

  return (
    <main style={{ maxWidth: 448, margin: '12vh auto', padding: 16 }}>
      <Card>
        <Flex vertical gap={16}>
          <Typography.Title level={3} style={{ margin: 0 }}>
            钉钉登录
          </Typography.Title>
          {valid ? (
            <>
              <Typography.Text>已模拟扫码，是否以常飞的身份登录 SaaSForge？</Typography.Text>
              <Typography.Text type="secondary">此演示仅在当前页面内完成，不会访问钉钉。</Typography.Text>
              <Button type="primary" block onClick={confirm}>
                确认登录
              </Button>
              <Button block onClick={back}>
                取消登录
              </Button>
            </>
          ) : (
            <>
              <Alert type="warning" showIcon message="本次登录已失效，请返回登录页重试。" />
              <Button block onClick={back}>
                返回登录
              </Button>
            </>
          )}
        </Flex>
      </Card>
    </main>
  );
}
