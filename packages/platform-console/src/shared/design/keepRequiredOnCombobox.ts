import type { RefSelectProps } from 'antd';

// Ant Design 5 also mirrors Form.Item's aria-required on a generic div.
// Only remove the duplicate if the actual combobox carries the same state.
export function keepRequiredOnCombobox(select: RefSelectProps | null) {
  const root = select?.nativeElement;
  if (root?.matches('div:not([role])[aria-required="true"]')
    && root.querySelector('input[role="combobox"][aria-required="true"]')) {
    root.removeAttribute('aria-required');
  }
}
