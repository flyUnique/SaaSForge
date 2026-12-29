import { Popconfirm, type ButtonProps, type PopconfirmProps } from 'antd';
import { useRef, useState, type ComponentRef } from 'react';
import { useOverlayFocusRestore } from '../hooks/useOverlayFocusRestore';
import { getConfirmationContainer } from '../utils/popupContainer';
import { focusDialogButton, type OverlayFocusReturnTarget } from '../utils/overlayFocus';

type Props = Omit<PopconfirmProps, 'open' | 'defaultOpen' | 'onOpenChange' | 'destroyOnHidden'> & {
  returnFocusTo?: OverlayFocusReturnTarget;
};

/** A keyboard-accessible confirmation that can survive refresh or removal of its triggering row. */
export function ActionPopconfirm({ returnFocusTo, cancelButtonProps, okButtonProps, ...props }: Props) {
  const trigger = useRef<ComponentRef<typeof Popconfirm>>(null);
  const [open, setOpen] = useState(false);
  useOverlayFocusRestore(open, trigger.current?.nativeElement, returnFocusTo);

  function withEscape(button?: ButtonProps): ButtonProps {
    return {
      ...button,
      onKeyDown(event) {
        button?.onKeyDown?.(event);
        if (event.key !== 'Escape' || event.defaultPrevented) return;
        // The popup can be inside a drawer or dialog. Escape belongs to the innermost surface.
        event.stopPropagation();
        event.preventDefault();
        if (cancelButtonProps?.disabled) return;
        setOpen(false);
        props.onCancel?.();
      }
    };
  }

  const cancel = { ...withEscape(cancelButtonProps), ref: focusDialogButton };
  return <Popconfirm
    getPopupContainer={getConfirmationContainer}
    {...props}
    styles={{
      root: { maxWidth: 'min(420px, calc(100vw - 24px))', ...props.styles?.root },
      body: { overflowWrap: 'anywhere', ...props.styles?.body }
    }}
    ref={trigger}
    open={open}
    onOpenChange={setOpen}
    destroyOnHidden
    cancelButtonProps={cancel}
    okButtonProps={withEscape(okButtonProps)}
  />;
}
