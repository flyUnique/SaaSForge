import { expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { FileParseFlowAcceptanceEditor } from './FileParseFlowAcceptanceEditor';
import { defaultFlowCondition } from './fileParseToolFlowModel';

it('shows omitted paths as empty without mutating the server rule, then emits explicit edits', () => {
  const expression = defaultFlowCondition();
  const onChange = vi.fn();
  render(<FileParseFlowAcceptanceEditor label="备用验收" value={{ expression }} onChange={onChange} providers={[]} />);
  const input = screen.getByLabelText('备用验收 必需路径');
  expect(input).toHaveValue('');
  expect(onChange).not.toHaveBeenCalled();
  fireEvent.change(input, { target: { value: '/text\n/sourceReferences' } });
  expect(onChange).toHaveBeenCalledWith({ expression, requiredPaths: ['/text', '/sourceReferences'] });
});
