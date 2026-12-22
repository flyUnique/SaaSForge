import { Select } from 'antd';
import { useLayoutEffect, useRef, type AriaAttributes, type ReactNode } from 'react';

export type ResourceFieldProps = Pick<AriaAttributes, 'aria-required' | 'aria-invalid' | 'aria-describedby'> & {
  value?: string;
  onChange?: (value?: string) => void;
  id?: string;
  autoFocus?: boolean;
  allowClear?: boolean;
  'aria-label'?: string;
};

type Props = ResourceFieldProps & {
  unavailable?: string;
  disabled?: boolean;
  placeholder: string;
  children: ReactNode;
};

/** Only mount the data-reading child while access is granted. */
export function ResourceSelectField({ unavailable, disabled, placeholder, children, value, ...field }: Props) {
  const container = useRef<HTMLDivElement>(null);
  const focused = useRef(false);

  useLayoutEffect(() => {
    const node = container.current;
    // If a permission change removed the active input, keep the keyboard at its explanation.
    if (!node || !unavailable || !focused.current) return;
    focused.current = false;
    if (node.ownerDocument.activeElement === node.ownerDocument.body) node.focus({ preventScroll: true });
  }, [unavailable]);

  return <div ref={container} style={{ width: '100%', minWidth: 0 }}
    role={unavailable ? 'group' : undefined} aria-label={unavailable} tabIndex={unavailable ? -1 : undefined}
    onFocusCapture={event => { focused.current = event.target !== event.currentTarget; }}
    onBlurCapture={() => { focused.current = false; }}>
    {unavailable || disabled
      ? <Select {...field} disabled value={unavailable ? undefined : value} style={{ width: '100%' }}
          placeholder={unavailable ?? placeholder} />
      : children}
  </div>;
}
