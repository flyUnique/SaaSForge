import { useRequestEpoch } from '@saasforge/platform-console';
import { GlobalOutlined } from '@ant-design/icons';
import { Button, Divider, Flex, Typography } from 'antd';
import { useEffect, useId, useState } from 'react';

import { fetchLoginProviders } from '../../shared/api/authApi';

type State = 'initial' | 'hidden' | 'failed' | 'retrying' | 'password' | 'external';
type LoginProvider = { code: string; displayName: string; loginEntryCode?: string; tenantCode?: string };

interface ExternalLoginOptionsProps {
  disabled: boolean;
  starting: boolean;
  error?: string;
  onScan: (provider: LoginProvider) => void;
  onReturn: () => void;
}

export function ExternalLoginOptions({ disabled, starting, error, onScan, onReturn }: ExternalLoginOptionsProps) {
  const requests = useRequestEpoch();
  const feedbackId = useId();
  const [state, setState] = useState<State>('initial');
  const [provider, setProvider] = useState<LoginProvider>();

  useEffect(() => {
    if (state !== 'initial' && state !== 'retrying') return;
    const current = requests.begin('login-providers');
    void fetchLoginProviders().then(providers => {
      if (!current()) return;
      const first = providers[0];
      setProvider(first);
      setState(first ? 'external' : state === 'initial' ? 'hidden' : 'password');
    }).catch(() => {
      if (current()) setState('failed');
    });
  }, [requests, state]);

  if (state === 'initial' || state === 'hidden') return null;
  const busy = starting || state === 'retrying';
  const scan = state === 'external' && provider !== undefined;
  const password = state === 'password';
  const label = scan ? provider.displayName : password ? '返回账号登录' : '重新加载登录方式';
  const feedback = scan ? error : password ? '当前仅支持账号密码登录'
    : busy ? '正在重新加载登录方式' : '其他登录方式加载失败';

  function activate() {
    if (busy || disabled) return;
    if (scan) onScan(provider!);
    else if (password) onReturn();
    else setState('retrying');
  }

  return (
    <>
      <Divider plain>其他方式</Divider>
      <Flex vertical gap={feedback ? 8 : 0}>
        <Button
          block
          icon={scan ? <GlobalOutlined aria-hidden /> : undefined}
          loading={busy}
          aria-label={label}
          aria-busy={busy}
          aria-disabled={disabled || busy}
          aria-describedby={feedback ? feedbackId : undefined}
          disabled={disabled}
          onClick={activate}
        >
          {label}
        </Button>
        <div id={feedbackId} role="status">
          {feedback && <Typography.Text type={error || state === 'failed' ? 'danger' : 'secondary'}>{feedback}</Typography.Text>}
        </div>
      </Flex>
    </>
  );
}
