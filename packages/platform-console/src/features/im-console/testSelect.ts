import { fireEvent, screen, waitFor } from '@testing-library/react';

/** Open the real Ant Design popup and return a visible option, type only to search, then click the visible option to select. */
export async function openSelectOptions(name: string, text: string | RegExp) {
  const input = await screen.findByRole('combobox', { name });
  fireEvent.change(input, { target: { value: typeof text === 'string' ? text : text.source } });
  if (input.getAttribute('aria-expanded') !== 'true') fireEvent.mouseDown(input);
  return waitFor(() => {
    const option = screen.getAllByText(text).find(node => node.classList.contains('ant-select-item-option-content')
      && node.closest('.ant-select-dropdown:not(.ant-select-dropdown-hidden)'));
    if (!option) throw new Error(`Option is not visible for ${name}: ${String(text)}`);
    return option;
  });
}
export async function selectOption(name: string, text: string | RegExp) {
  fireEvent.click(await openSelectOptions(name, text));
}
