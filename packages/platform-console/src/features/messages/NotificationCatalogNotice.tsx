import { Alert, Button, Typography } from 'antd';
import { useState } from 'react';
import type { MouseEvent } from 'react';
import { restoreOverlayFocus } from '../../shared/utils/overlayFocus';
import type { CatalogProgress } from './notificationCompositionModel';

// If the action disappeared, keep a keyboard user in the editor without interrupting further typing.
function resumeAfterAction(node: HTMLSpanElement | null) {
  if (node && node.ownerDocument.activeElement === node.ownerDocument.body) {
    restoreOverlayFocus(() => node);
  }
}

export function NotificationCatalogNotice({ label, progress }: {
  label: '触发定义' | '已发布模板';
  progress?: CatalogProgress;
}) {
  const [keyboardAction, setKeyboardAction] = useState(false);
  if (!progress) return null;
  function request(event: MouseEvent, run: () => void) {
    setKeyboardAction(event.detail === 0);
    run();
  }
  const { loading, retry, loadMore } = progress;
  return (
    <>
      {retry && (
        <Alert
          type="warning"
          showIcon
          message={label === '已发布模板'
            ? '部分已发布模板加载失败。可继续选择已加载的模板，或直接输入模板编码。'
            : '触发定义加载失败，已保留输入。'}
          action={<Button loading={loading} onClick={event => request(event, retry)}>重试加载{label}</Button>}
        />
      )}
      {loadMore
        ? <Button loading={loading} onClick={event => request(event, loadMore)}>加载更多{label}</Button>
        : loading && !retry && <Typography.Text type="secondary" role="status">正在加载{label}…</Typography.Text>}
      {keyboardAction && !loading && !retry && !loadMore && (
        <span role="status" tabIndex={-1} ref={resumeAfterAction}>{label}已加载</span>
      )}
    </>
  );
}
