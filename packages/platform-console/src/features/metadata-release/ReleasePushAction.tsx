import { Alert, Button } from 'antd';
import { useLayoutEffect, useRef } from 'react';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import type { useBundlePush } from './useBundlePush';

export function ReleasePushAction({ submission, disabled, history }: {
  submission: ReturnType<typeof useBundlePush>;
  disabled?: boolean;
  history?: boolean;
}) {
  const { receipt, pending, error, canSubmit, push, issue, restore, recovered } = submission;
  const trigger = useRef<{ button: HTMLElement; keyboard: boolean; focus: Element | null }>();
  const result = useRef<HTMLDivElement>(null);
  const reviewButton = useRef<HTMLButtonElement>(null);
  const submitButton = useRef<HTMLButtonElement>(null);
  const returning = useRef(false);
  useLayoutEffect(() => {
    if (!returning.current) return;
    returning.current = false;
    if (!issue) submitButton.current?.focus();
  }, [issue]);
  useLayoutEffect(() => {
    const action = trigger.current;
    if (pending || (!receipt && !error) || !action || !result.current) return;
    trigger.current = undefined;
    const { button, keyboard, focus } = action;
    const { activeElement, body } = button.ownerDocument;
    // A delayed response must not take the user back from another field or section.
    // Disabling this trigger can temporarily park focus on its own drawer title.
    const onTitle = button.matches(':disabled') && activeElement?.id
      && activeElement.id === button.closest('[role="dialog"]')?.getAttribute('aria-labelledby');
    if (!onTitle && activeElement !== button && activeElement !== body && activeElement !== focus) return;
    const panel = button.closest('.ant-drawer-body');
    const frame = panel?.getBoundingClientRect();
    const bounds = button.getBoundingClientRect();
    if (frame && (bounds.bottom < frame.top || bounds.top > frame.bottom)) return;
    if (keyboard && receipt) result.current.focus({ preventScroll: true });
    if (keyboard && issue) reviewButton.current?.focus({ preventScroll: true });
    return revealFeedback(result.current, panel);
  }, [receipt, error, issue, pending]);

  const message = receipt && `目标已接收，安装 ID：${receipt.installationId}`;
  return <>
    {recovered && !issue && <Alert type="warning" showIcon message="上次推送尚未确认。再次推送将沿用原请求。" />}
    <Button ref={submitButton} type={history ? 'primary' : 'default'} disabled={disabled || !canSubmit}
      loading={pending} aria-busy={pending} onClick={event => {
        const button = event.currentTarget;
        trigger.current = { button, keyboard: event.detail === 0, focus: button.ownerDocument.activeElement };
        push();
      }}>{history ? '推送已保存发布包' : '推送到目标'}</Button>
    {(message || error || issue) && <div ref={result} style={{ marginTop: 12, scrollMarginBlock: 8 }}
      role={message ? 'status' : undefined} aria-label={message} tabIndex={message ? -1 : undefined}>
      {issue && <SessionRecoveryWarning triggerRef={reviewButton} cause={issue.cause} disabled={pending} onRetry={() => {
        returning.current = true;
        restore();
      }} />}
      {message ? <Alert type="success" role="presentation" showIcon message={message}
        description={error ?? '请在目标环境完成环境绑定、预检和安装。'} /> : error && <Alert type="error" showIcon message={error} />}
    </div>}
  </>;
}

/** Follow a resize until the reader chooses another location. */
function revealFeedback(result: HTMLElement, panel: Element | null) {
  const reveal = () => result.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
  reveal();
  if (!panel || typeof ResizeObserver === 'undefined') return;
  const resize = new ResizeObserver(reveal);
  const controller = new AbortController();
  const stop = () => {
    resize.disconnect();
    controller.abort();
  };
  resize.observe(panel);
  for (const event of ['focusin', 'keydown', 'pointerdown', 'wheel', 'touchstart']) {
    panel.addEventListener(event, stop, { signal: controller.signal, passive: true, capture: true });
  }
  return stop;
}
