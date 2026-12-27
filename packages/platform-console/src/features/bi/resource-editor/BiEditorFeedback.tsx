import { Alert } from 'antd';

// The sticky action bar can be on screen while the response is several screens away.
export function focusBiFeedback(target: HTMLElement | null) {
  if (!target || target.closest('[hidden], [inert], [aria-hidden="true"]')) return;
  const doc = target.ownerDocument;
  const active = doc.activeElement;
  if (active !== doc.body && !target.closest('.analytics-editor-shell')?.contains(active)) return;
  target.focus({ preventScroll: true });
  target.scrollIntoView?.({ block: 'center' });
}

export function BiEditorError({ message }: { message: string | undefined }) {
  if (!message) return null;
  return (
    <Alert type="error" showIcon message={
      <span key={message} tabIndex={-1} ref={focusBiFeedback}>{message}</span>
    } />
  );
}

export function BiPreviewHeading() {
  return <span role="heading" aria-level={3} tabIndex={-1} ref={focusBiFeedback}>预览结果</span>;
}
