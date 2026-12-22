import { focusDialogButton } from '../utils/overlayFocus';

/** Give Escape and Enter a safe target immediately, before the dialog animation finishes. */
export function confirmCancelProps(label = '取消') {
  return {
    // A zooming dialog can move the pressed button out from under the pointer before mouseup.
    transitionName: '',
    autoFocusButton: null,
    cancelText: <span ref={focusDialogButton}>{label}</span>
  };
}
