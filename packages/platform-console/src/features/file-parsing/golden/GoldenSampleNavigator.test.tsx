import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenSampleNavigator } from './GoldenSampleNavigator';

const api = vi.hoisted(() => ({
  listFileParseDebugCases: vi.fn(),
  listFileParseDebugRevisions: vi.fn()
}));
vi.mock('../../../shared/api/fileParsingApi', () => api);

function renderNavigator() {
  renderWithDesign(<GoldenSampleNavigator onSelecting={vi.fn()} onSelect={vi.fn()} onForbidden={vi.fn()} />);
}

beforeEach(() => {
  api.listFileParseDebugCases.mockReset().mockResolvedValue([
    { caseId: '11', code: 'Alpha', description: '样本甲' },
    { caseId: '12', code: 'Beta', description: '样本乙' }
  ]);
  api.listFileParseDebugRevisions.mockReset().mockResolvedValue([]);
});

it('shows one error and retries the current sample page without losing the filter', async () => {
  api.listFileParseDebugCases.mockRejectedValueOnce(new Error('样本读取失败'));
  renderNavigator();
  await waitFor(() => expect(screen.getAllByText('样本读取失败')).toHaveLength(1));
  fireEvent.change(screen.getByLabelText('筛选本页样本'), { target: { value: 'alpha' } });
  fireEvent.click(screen.getByRole('button', { name: '重试读取' }));
  await screen.findByRole('button', { name: '打开样例 Alpha' });
  expect(screen.queryByRole('button', { name: '打开样例 Beta' })).toBeNull();
});

it('keeps the selected sample request alive across a mobile chooser close and reopen', async () => {
  let finish!: (rows: unknown[]) => void;
  api.listFileParseDebugRevisions.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  renderNavigator();
  const open = screen.getByRole('button', { name: '切换样本与版本' });
  fireEvent.click(open);
  const chooser = within(await screen.findByRole('dialog'));
  fireEvent.click(await chooser.findByRole('button', { name: '打开样例 Alpha' }));
  await waitFor(() => expect(api.listFileParseDebugRevisions).toHaveBeenCalledOnce());
  fireEvent.click(chooser.getAllByRole('button', { name: '关闭' }).at(-1)!);
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  await act(async () => finish([]));
  fireEvent.click(open);
  const current = within(await screen.findByRole('dialog'));
  await current.findByText(/此样本尚无版本/);
  expect(api.listFileParseDebugRevisions).toHaveBeenCalledOnce();
});

it('does not offer revisions from the previous page or apply a late result after paging', async () => {
  let finish!: (rows: unknown[]) => void;
  api.listFileParseDebugRevisions.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  renderNavigator();
  fireEvent.click(await screen.findByRole('button', { name: '打开样例 Alpha' }));
  api.listFileParseDebugCases.mockResolvedValue([]);
  fireEvent.click(screen.getByRole('button', { name: '下一页样本' }));
  await screen.findByText('本页没有可见样例');
  await act(async () => finish([]));
  expect(screen.queryByLabelText('工作区 Golden 版本')).toBeNull();
  expect(screen.queryByText(/此样本尚无版本/)).toBeNull();
});
