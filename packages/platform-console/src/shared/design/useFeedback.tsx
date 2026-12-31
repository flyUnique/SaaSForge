import { Alert, App, type AlertProps } from 'antd';
import { useCallback, useEffect, useLayoutEffect, useRef } from 'react';
import type { ReactNode } from 'react';
import { confirmCancelProps } from './confirmCancelProps';
import { captureOverlayOpener } from '../hooks/useOverlayFocusRestore';
import type { OverlayFocusReturnTarget } from '../utils/overlayFocus';

export function useFeedback() {
  const feedback = App.useApp();
  if (typeof feedback.message?.success !== 'function' || typeof feedback.modal?.confirm !== 'function' || typeof feedback.notification?.open !== 'function') {
    throw new Error('useFeedback requires an Ant Design App inside ConfigProvider (or DesignProvider).');
  }
  return feedback;
}

type FeedbackProps = Pick<AlertProps, 'message' | 'description' | 'action' | 'showIcon'>;

export function ConfirmationError(props: FeedbackProps) {
  return <DialogFeedback type="error" showIcon {...props} />;
}

// A drawer's Popconfirm is mounted under body. Only its own trigger may hand
// focus to the result before the popup restores focus to the originating row.
function ownsConfirmation(dialog: Element, popup: Element) {
  const id = popup.querySelector('[role="tooltip"]')?.id;
  return !!id && Array.from(dialog.querySelectorAll('[aria-describedby]')).some(trigger =>
    trigger.getAttribute('aria-describedby')?.split(/\s+/).includes(id));
}

export function DialogFeedback({ type, message, ...props }: FeedbackProps & { type: 'info' | 'error' }) {
  const ref = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const node = ref.current;
    if (!node) return;
    const doc = node.ownerDocument;
    const active = doc.activeElement;
    const dialog = node.closest('[role="dialog"]');
    if (!dialog || node.closest('[hidden], [inert], [aria-hidden="true"]')) return;
    const popup = active?.closest('.ant-popconfirm');
    const inside = active?.closest('[role="dialog"]') === dialog;
    if (!inside && active !== doc.body && !(popup && ownsConfirmation(dialog, popup))) return;
    if (active?.matches('[aria-invalid="true"], input, textarea, [contenteditable="true"]')) return;
    // An inline confirmation still owns the return to its dialog's footer.
    // A portaled confirmation can instead hand off to a result with a retry action.
    // A disabled action can leave focus on the drawer title or the document.
    if (popup ? !inside : active === doc.body || active?.matches(':disabled, button.ant-btn-primary, [role="heading"][tabindex="-1"]')) {
      node.focus({ preventScroll: true });
    }
    node.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
  }, [message]);
  return <div role={type === 'error' ? 'alert' : 'status'} tabIndex={-1} ref={ref}>
    <Alert role="presentation" type={type} message={message} {...props} />
  </div>;
}

export type ConfirmActionOptions = {
  title: ReactNode;
  content?: ReactNode;
  okText?: string;
  cancelText?: string;
  returnFocusTo?: OverlayFocusReturnTarget;
  danger?: boolean;
  onConfirm?: () => Promise<void>;
  getErrorMessage?: (error: unknown) => string;
  /** Controls whether the same confirmation can submit again after a failure. */
  canRetry?: (error: unknown) => boolean;
  /** Cancels an unanswered confirmation; it never aborts an already submitted business action. */
  signal?: AbortSignal;
};

/** Resolves true only after the action succeeds; rejected actions keep the dialog open. */
export function useConfirmAction() {
  const { modal } = useFeedback();
  const pending = useRef<Promise<boolean> | null>(null);
  const confirmations = useRef(new Set<{ dispose: () => void }>());
  useEffect(() => () => {
    confirmations.current.forEach(confirmation => confirmation.dispose());
    confirmations.current.clear();
    pending.current = null;
  }, []);
  return useCallback((options: ConfirmActionOptions): Promise<boolean> => {
    if (options.signal?.aborted) return Promise.resolve(false);
    if (pending.current) return pending.current;
    const opener = captureOverlayOpener(undefined, options.returnFocusTo);
    const confirmation = new Promise<boolean>(resolve => {
      let submitting = false;
      let retryAllowed = true;
      let settled = false;
      let disposed = false;
      // A successful refresh can invalidate the selection while the dialog is closing.
      // Only an unanswered confirmation may be aborted before afterClose returns focus.
      const abort = () => { if (!settled && !submitting) ownedConfirmation.dispose(); };
      const settle = (result: boolean) => {
        if (settled) return;
        settled = true;
        resolve(result);
      };
      const ownedConfirmation = {
        dispose: () => {
          if (disposed) return;
          disposed = true;
          // Provider unmount can remove HookModal before its animation callbacks run.
          settle(false);
          confirmations.current.delete(ownedConfirmation);
          options.signal?.removeEventListener('abort', abort);
          dialog.destroy();
        }
      };
      const dialog = modal.confirm({
        title: options.title,
        content: options.content,
        okText: options.okText ?? '确定',
        ...confirmCancelProps(options.cancelText),
        okButtonProps: { danger: options.danger },
        maskClosable: false,
        onCancel: () => { if (!submitting) settle(false); },
        afterClose: () => {
          if (!disposed) opener?.();
          disposed = true;
          confirmations.current.delete(ownedConfirmation);
          options.signal?.removeEventListener('abort', abort);
          settle(false);
        },
        onOk: async () => {
          if (submitting || disposed || !retryAllowed) return;
          submitting = true;
          dialog.update({ keyboard: false, cancelButtonProps: { disabled: true } });
          try {
            await options.onConfirm?.();
            if (!disposed) settle(true);
          } catch (error) {
            if (disposed) return;
            retryAllowed = options.canRetry?.(error) ?? true;
            dialog.update({
              content: <>{options.content}<ConfirmationError message={options.getErrorMessage?.(error) || '操作失败，请重试'} /></>,
              okButtonProps: { danger: options.danger, disabled: !retryAllowed }
            });
            return Promise.reject(error);
          } finally {
            submitting = false;
            if (!disposed) dialog.update({ keyboard: true, cancelButtonProps: { disabled: false } });
          }
        }
      });
      confirmations.current.add(ownedConfirmation);
      options.signal?.addEventListener('abort', abort, { once: true });
      if (options.signal?.aborted) abort();
      // Enable the hook modal await mode so a handled failure does not become an unhandled rejection.
      void dialog.then(settle, () => settle(false));
    });
    pending.current = confirmation;
    void confirmation.finally(() => { if (pending.current === confirmation) pending.current = null; });
    return confirmation;
  }, [modal]);
}
