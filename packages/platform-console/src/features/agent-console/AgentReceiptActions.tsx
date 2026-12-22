import { Button, Space, Typography } from 'antd';
import type { Ref } from 'react';

type AgentReceiptActionsProps = {
  checkLabel: string;
  actionsRef: Ref<HTMLDivElement>;
  activity?: 'send' | 'check' | 'retry';
  disabled: boolean;
  onCheck: () => void;
  onRetry?: () => void;
};

/** Keep the active button focusable and its name stable through the loading animation. */
export function AgentReceiptActions({ checkLabel, actionsRef, activity, disabled, onCheck, onRetry }: AgentReceiptActionsProps) {
  const busy = disabled || !!activity;
  return <Space ref={actionsRef} wrap>
    <Button type="primary" aria-label={checkLabel} loading={activity === 'check'} aria-busy={activity === 'check'}
      aria-disabled={busy} disabled={busy && activity !== 'check'} onClick={onCheck}>{checkLabel}</Button>
    {onRetry ? <Button aria-label="重试原消息" loading={activity === 'retry'} aria-busy={activity === 'retry'}
      aria-disabled={busy} disabled={busy && activity !== 'retry'} onClick={onRetry}>重试原消息</Button>
      : <Typography.Text type="secondary">不会重新发送</Typography.Text>}
  </Space>;
}
