/** An action that becomes unavailable during use should not drop the current keyboard focus. */
export function focusableButton(unavailable: boolean, onClick: () => void) {
  return {
    'aria-disabled': unavailable,
    className: unavailable ? 'ant-btn-disabled' : undefined,
    onClick: unavailable ? undefined : onClick
  };
}
