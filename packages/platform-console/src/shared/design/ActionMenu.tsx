import { Button, Dropdown, type ButtonProps } from 'antd';
import { useEffect, useId, useRef, useState, type ReactNode } from 'react';

export type ActionMenuItem = {
  key: string;
  label: string;
  icon?: ReactNode;
  disabled?: boolean;
  danger?: boolean;
  onClick: (trigger: HTMLButtonElement) => void;
};

type Props = Omit<ButtonProps, 'onClick' | 'onKeyDown'> & {
  'aria-label': string;
  items: (ActionMenuItem | { type: 'divider'; key: string })[];
};

export function ActionMenu({ items, disabled, 'aria-label': label, ...button }: Props) {
  const trigger = useRef<HTMLButtonElement>(null);
  const menuId = useId();
  const [open, setOpen] = useState(false);

  // Dropdown's delayed autoFocus can take focus back from an already opened dialog.
  useEffect(() => {
    if (!open) return;
    const frame = requestAnimationFrame(() => {
      if (document.activeElement !== trigger.current && document.activeElement !== document.body) return;
      document.getElementById(menuId)?.querySelector<HTMLElement>('[role="menuitem"]:not([aria-disabled="true"])')?.focus();
    });
    return () => cancelAnimationFrame(frame);
  }, [open, menuId]);

  return <Dropdown trigger={['click']} destroyOnHidden placement="bottomRight"
    open={open} onOpenChange={setOpen}
    menu={{ id: menuId, items: items.map(entry => {
      if ('type' in entry) return entry;
      const { onClick, ...item } = entry;
      return {
        ...item,
        'aria-label': item.label,
        disabled: disabled || item.disabled,
        onClick: ({ domEvent }) => {
          if (domEvent.type === 'keydown') domEvent.preventDefault();
          setOpen(false);
          // An overlay must capture the row button, not a menu item about to unmount.
          if (trigger.current) {
            trigger.current.focus({ preventScroll: true });
            onClick(trigger.current);
          }
        }
      };
    }) }}>
    <Button {...button} ref={trigger} aria-label={label} aria-haspopup="menu" aria-expanded={open} aria-controls={open ? menuId : undefined}
      disabled={disabled || items.every(item => 'type' in item || item.disabled)}
      onKeyDown={event => {
        if (event.key === 'ArrowDown') {
          event.preventDefault();
          setOpen(true);
        }
      }} />
  </Dropdown>;
}
