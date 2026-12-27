import { act, fireEvent, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { CopyableText, CopyButton } from './CopyableText';

const original = Object.getOwnPropertyDescriptor(navigator, 'clipboard');
function clipboard(writeText: (text: string) => Promise<void>) {
  Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
}

afterEach(() => {
  if (original) Object.defineProperty(navigator, 'clipboard', original);
  else Reflect.deleteProperty(navigator, 'clipboard');
});

it('copies the exact raw version without the displayed prefix or triggering the parent row', async () => {
  const write = vi.fn().mockResolvedValue(undefined);
  const open = vi.fn();
  clipboard(write);
  const id = '90071992547409935';
  renderWithDesign(<div onClick={open}><CopyableText value={id} label="版本 ID">版本 ID {id}</CopyableText></div>);
  fireEvent.click(screen.getByRole('button', { name: '复制版本 ID' }));
  expect(await screen.findByRole('button', { name: '已复制' })).toBeInTheDocument();
  expect(write).toHaveBeenCalledWith(id);
  expect(open).not.toHaveBeenCalled();
});

it('offers the unmodified multiline content after denial and clears the fallback on retry', async () => {
  const write = vi.fn().mockRejectedValueOnce(new Error('denied')).mockResolvedValueOnce(undefined);
  clipboard(write);
  const json = '{\n  "items": [1, 2]\n}';
  renderWithDesign(<CopyButton label="配置文本" value={json} />);
  const copy = screen.getByRole('button', { name: '复制配置文本' });
  fireEvent.click(copy);
  const field = await screen.findByRole('textbox', { name: '配置文本' });
  expect(field).toHaveAttribute('readonly');
  expect(field).toHaveValue(json);
  expect(screen.queryByRole('button', { name: '已复制' })).toBeNull();
  fireEvent.click(copy);
  expect(await screen.findByRole('button', { name: '已复制' })).toBeInTheDocument();
  expect(write).toHaveBeenLastCalledWith(json);
  expect(screen.queryByRole('textbox')).toBeNull();
});

it('does not report a late clipboard result against a replaced row', async () => {
  let complete!: () => void;
  clipboard(() => new Promise<void>(resolve => { complete = resolve; }));
  const view = renderWithDesign(<CopyableText label="模板编码" value="first" />);
  fireEvent.click(screen.getByRole('button', { name: '复制模板编码' }));
  view.rerender(<CopyableText label="模板编码" value="second" />);
  await act(async () => { complete(); });
  expect(screen.getByText('second')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '复制模板编码' })).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '已复制' })).toBeNull();
});
