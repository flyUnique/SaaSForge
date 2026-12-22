import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { Button, Input, Space } from 'antd';
import { useRef, useState } from 'react';
import type { SandboxInstance } from '../../entities/sandbox/types';
import { sandboxLifecycleAction } from '../../shared/api/sandboxApi';
import type { SandboxLifecycleRequest } from '../../shared/api/sandboxApi';

export function SandboxLifecycleControls({
  sandbox,
  onUpdated,
  refresh
}: {
  sandbox: SandboxInstance;
  onUpdated: (value: SandboxInstance) => void;
  refresh: () => Promise<void>;
}) {
  const { message, feedbackError } = usePageFeedback();
  const [ttlSeconds, setTtlSeconds] = useState('3600');
  const [busy, setBusy] = useState(false);
  const lock = useRef(false);
  const stable = ['RUNNING', 'PAUSED'].includes(sandbox.status);
  async function execute(action: SandboxLifecycleRequest['action']) {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    try {
      onUpdated(
        await sandboxLifecycleAction(sandbox.sandboxId, {
          action,
          expectedVersionNo: sandbox.versionNo,
          idempotencyKey: `sandbox-console-${action}-${sandbox.sandboxId}-${sandbox.versionNo}-${ttlSeconds}`,
          ...(action === 'RENEW' ? { ttlSeconds } : {})
        })
      );
      message.success('已提交生命周期操作，状态将自动更新');
    } catch (error) {
      message.error(
        error instanceof Error ? error.message : '请求失败，请刷新后确认状态'
      );
      await refresh();
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }
  return <>{feedbackError}{(
    <Space wrap>
      <Button
        disabled={busy || sandbox.status !== 'RUNNING'}
        onClick={() => void execute('PAUSE')}
      >
        暂停沙箱
      </Button>
      <Button
        disabled={busy || sandbox.status !== 'PAUSED'}
        onClick={() => void execute('RESUME')}
      >
        恢复沙箱
      </Button>
      <Input
        aria-label="续期秒数"
        value={ttlSeconds}
        onChange={(event) => setTtlSeconds(event.target.value)}
        disabled={busy}
        style={{ width: 150 }}
        addonAfter="秒"
      />
      <Button
        disabled={busy || !stable || !/^[1-9]\d*$/.test(ttlSeconds)}
        onClick={() => void execute('RENEW')}
      >
        续期
      </Button>
    </Space>
  )}</>;
}
