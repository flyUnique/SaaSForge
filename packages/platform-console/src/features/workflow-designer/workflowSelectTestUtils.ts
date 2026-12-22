import { expect } from 'vitest';
import userEvent from '@testing-library/user-event';
import { waitFor } from '@testing-library/react';

/** Use the real dropdown and its visible option; never synthesize an HTML select change. */
export async function selectWorkflowOption(input: HTMLElement, option: string | RegExp) {
  await userEvent.click(input);
  await waitFor(() => expect(input).toHaveAttribute('aria-expanded', 'true'));
  const item = await waitFor(() => {
    const matches = [...document.querySelectorAll<HTMLElement>('.ant-select-dropdown:not(.ant-select-dropdown-hidden) .ant-select-item-option-content')];
    const found = matches.find(item => typeof option === 'string' ? item.textContent === option : option.test(item.textContent ?? ''));
    expect(found).toBeDefined();
    return found!;
  });
  await waitFor(() => expect(item).toBeVisible());
  await userEvent.click(item);
}
