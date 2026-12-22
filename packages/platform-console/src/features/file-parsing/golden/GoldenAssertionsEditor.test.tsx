import { cleanup, fireEvent, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenAssertionsEditor, emptyGoldenAssertions } from './GoldenAssertionsEditor';
afterEach(cleanup);
it('keeps explicit decimal tokens and invalid drafts; no implicit tolerance or array sorting', () => {
  const change = vi.fn(), validity = vi.fn();
  renderWithDesign(<GoldenAssertionsEditor initial={emptyGoldenAssertions()} onChange={change} onValidityChange={validity} />);
  fireEvent.click(screen.getByRole('button', { name: '添加数值容差' }));
  fireEvent.change(screen.getByLabelText('容差路径 1'), { target: { value: '/amount' } });
  fireEvent.change(screen.getByLabelText('容差数值 1'), { target: { value: '0.00000000000000000123' } });
  expect(change).toHaveBeenLastCalledWith(expect.objectContaining({ decimalTolerances: { '/amount': '0.00000000000000000123' }, arrayKeys: {} }));
  fireEvent.change(screen.getByLabelText('容差数值 1'), { target: { value: '1e-' } });
  expect(validity).toHaveBeenLastCalledWith(false); expect(screen.getByLabelText('容差数值 1')).toHaveValue('1e-');
  expect(screen.getByRole('alert')).toHaveTextContent('数值容差');
});
it('supports root pointers, required/absent/date paths, explicit keys and expected failure/counts', () => {
  const change = vi.fn();
  renderWithDesign(<GoldenAssertionsEditor initial={emptyGoldenAssertions()} onChange={change} onValidityChange={() => undefined} />);
  fireEvent.click(screen.getByRole('button', { name: '添加必需路径' }));
  fireEvent.change(screen.getByLabelText('预期错误码'), { target: { value: 'CONTENT_INVALID' } });
  fireEvent.change(screen.getByLabelText('预期页数'), { target: { value: '0' } });
  expect(change).toHaveBeenLastCalledWith(expect.objectContaining({ requiredPaths: [''], expectedErrorCode: 'CONTENT_INVALID', expectedPageCount: 0, expectedCandidateCount: null }));
});
