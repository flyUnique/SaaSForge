import { fireEvent, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { FlowFieldLocator } from './FlowFieldLocator';

it('locates escaped paths and the document root but never submits IME confirmation or malformed input', () => {
  const locate = vi.fn();
  renderWithDesign(<FlowFieldLocator onLocate={locate} />);
  const input = screen.getByRole('textbox', { name: '结果字段 JSON Pointer' });
  const go = screen.getByRole('button', { name: '定位结果字段' });
  const type = (value: string) =>
    fireEvent.change(input, { target: { value } });
  const enter = (isComposing = false) => {
    fireEvent.keyDown(input, { key: 'Enter', isComposing });
    fireEvent.keyUp(input, { key: 'Enter' });
  };
  type('/fields/amount~2');
  enter();
  expect(go).toBeDisabled();
  expect(input).toHaveAccessibleDescription(/~0 或 ~1/);
  fireEvent.compositionStart(input);
  type('/fields/地区~1部门~0');
  enter(true);
  fireEvent.compositionEnd(input);
  expect(locate).not.toHaveBeenCalled();
  expect(input).not.toHaveAccessibleDescription();
  enter();
  expect(locate).toHaveBeenCalledTimes(1);
  expect(locate).toHaveBeenCalledWith('/fields/地区~1部门~0');
  type('');
  fireEvent.click(go);
  expect(locate).toHaveBeenLastCalledWith('');
});
