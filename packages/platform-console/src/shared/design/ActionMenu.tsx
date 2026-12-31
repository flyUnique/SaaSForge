import type { ButtonProps } from 'antd';
import { useRef, type ReactNode } from 'react';
import { MenuButton } from './MenuButton';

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
  return <MenuButton {...button} buttonRef={trigger} aria-label={label} placement="bottomRight"
    disabled={disabled || items.every(item => 'type' in item || item.disabled)}
    menu={{
      items: items.map(entry => 'type' in entry ? entry : {
        key: entry.key, label: entry.label, 'aria-label': entry.label, icon: entry.icon,
        danger: entry.danger, disabled: disabled || entry.disabled
      }),
      onClick: ({ key }) => {
        const item = items.find(entry => entry.key === key);
        if (item && 'onClick' in item && trigger.current) item.onClick(trigger.current);
      }
    }} />;
}
