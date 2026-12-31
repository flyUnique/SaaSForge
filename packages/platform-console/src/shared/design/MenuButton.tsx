import { Button, Dropdown, type ButtonProps, type DropdownProps, type MenuProps } from 'antd';
import { useId, useLayoutEffect, useRef, useState, type KeyboardEvent, type RefObject } from 'react';

type MenuButtonProps = Omit<ButtonProps, 'href' | 'onClick' | 'onKeyDown'> & {
  menu: Omit<MenuProps, 'id' | 'onKeyDown'>;
  buttonRef?: RefObject<HTMLButtonElement>;
  placement?: DropdownProps['placement'];
  overlayClassName?: string;
};

/** A button and a single-level action menu, optionally split into groups. */
export function MenuButton({ menu, buttonRef, placement, overlayClassName, ...button }: MenuButtonProps) {
  const internal = useRef<HTMLButtonElement>(null);
  const trigger = buttonRef ?? internal;
  const id = useId();
  const [open, setOpen] = useState(false);
  const fromEnd = useRef(false);

  // Dropdown's delayed autoFocus can run during exit or after a dialog has opened.
  // Only move focus while this opening still owns it.
  useLayoutEffect(() => {
    if (!open) return;
    const frame = requestAnimationFrame(() => {
      if (document.activeElement !== trigger.current && document.activeElement !== document.body) return;
      const items = document.getElementById(id)?.querySelectorAll<HTMLElement>('[role="menuitem"]:not([aria-disabled="true"])');
      if (items?.length) items[fromEnd.current ? items.length - 1 : 0].focus();
    });
    return () => cancelAnimationFrame(frame);
  }, [open, id, trigger]);

  function close() {
    setOpen(false);
    trigger.current?.focus({ preventScroll: true });
  }

  function dismiss(event: KeyboardEvent) {
    if (event.key !== 'Escape' && event.key !== 'Tab') return;
    // Tab continues in the document from the button, outside the portal.
    if (event.key === 'Escape') event.preventDefault();
    event.stopPropagation();
    close();
  }

  return <Dropdown trigger={['click']} destroyOnHidden placement={placement} overlayClassName={overlayClassName}
    disabled={button.disabled} open={open} onOpenChange={next => {
      fromEnd.current = false;
      setOpen(next);
    }}
    menu={{ ...menu, id, onKeyDown: dismiss, onClick: info => {
      // Enter must not activate the newly focused button a second time.
      if (info.domEvent.type === 'keydown') info.domEvent.preventDefault();
      close();
      menu.onClick?.(info);
    } }}>
    <Button {...button} ref={trigger} aria-haspopup="menu" aria-expanded={open} aria-controls={open ? id : undefined}
      onKeyDown={event => {
        if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
          event.preventDefault();
          fromEnd.current = event.key === 'ArrowUp';
          setOpen(true);
        } else if (open) dismiss(event);
      }} />
  </Dropdown>;
}
