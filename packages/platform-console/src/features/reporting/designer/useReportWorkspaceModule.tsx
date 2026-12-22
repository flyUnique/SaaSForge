import { Alert, Button, Space, Spin } from 'antd';
import { useEffect, useState } from 'react';

type Result<T> = { owner: string; value: T } | { owner: string; failed: true };

// Vite remembers failed CSS preloads for this page. Never mount an unstyled workbook after retry.
const missingStyles = new WeakSet<() => Promise<unknown>>();

export function useReportWorkspaceModule<T>(
  load: () => Promise<T>, label: string, owner: string | undefined, visible = true
) {
  const [result, setResult] = useState<Result<T>>();
  const current = result?.owner === owner ? result : undefined;
  const needsReload = missingStyles.has(load);
  useEffect(() => {
    if (!owner) {
      setResult(undefined);
      return;
    }
    if (!visible || current || needsReload) return;
    let active = true;
    void load().then(value => {
      if (active) setResult({ owner, value });
    }, error => {
      if (error instanceof Error && error.message.startsWith('Unable to preload CSS for ')) missingStyles.add(load);
      if (active) setResult({ owner, failed: true });
    });
    return () => { active = false; };
  }, [load, owner, visible, current, needsReload]);

  const value = current && 'value' in current ? current.value : undefined;
  const failure = needsReload || (current && 'failed' in current);
  const fallback = failure ? <Alert type="error" showIcon message={label + '加载失败'}
    description={needsReload ? '样式未能加载。请先保存草稿，再重新加载页面。' : '请检查网络后重试。当前报表内容已保留。'}
    action={needsReload ? <Button onClick={() => window.location.reload()}>重新加载页面</Button>
      : <Button onClick={() => setResult(undefined)}>{'重试加载' + label}</Button>} />
    : <Space role="status" aria-live="polite"><Spin />{'正在加载' + label + '…'}</Space>;
  return {
    value,
    fallback,
    onMountFailure: () => { if (owner) setResult({ owner, failed: true }); }
  };
}
