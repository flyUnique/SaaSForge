import { Button } from 'antd';
import { useRef, type ReactNode } from 'react';

export function ImAttachmentPicker({ label, icon, disabled, onSelect }: {
  label: string;
  icon?: ReactNode;
  disabled?: boolean;
  onSelect: (file: File) => void;
}) {
  const fileInput = useRef<HTMLInputElement>(null);

  return <>
    <Button icon={icon} disabled={disabled} onClick={() => fileInput.current?.click()}>{label}</Button>
    <input ref={fileInput} hidden tabIndex={-1} type="file" aria-label={label} disabled={disabled} onChange={event => {
      const input = event.currentTarget;
      const file = input.files?.[0];
      input.value = '';
      if (file && !disabled) onSelect(file);
    }} />
  </>;
}
