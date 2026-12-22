import { act, fireEvent, screen } from '@testing-library/react';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { parseDelivery } from '../../entities/im/messages';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import { ApiError } from '../../shared/api/httpClient';
import { imApi } from '../../shared/api/im/imApi';
import { ImDeliveryControls } from './ImDeliveryControls';
import { rememberImControl } from './imControlRecovery';

const delivery = parseDelivery({ ...fixtures.delivery, state: 'RETRYABLE', receipt: 'diagnostic-receipt' });
const ordinary = { ...delivery, id: '35', failureCode: null, receipt: null, attempts: 2 };
const click = (name: string) => fireEvent.click(screen.getByRole('button', { name }));
const open = () => act(async () => { click('投递状态'); });

beforeEach(() => {
  replaceAuthSession({
    accessToken: 'delivery-fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001'
  });
  sessionStorage.clear();
});
afterEach(() => { vi.restoreAllMocks(); });

it('requires explicit repair for a delivery record containing a different target, without replay', async () => {
  rememberImControl(`retry-delivery:21:${delivery.id}`, '77');
  const reads = vi.spyOn(imApi, 'deliveryDiagnostics').mockResolvedValue([delivery]);
  const retry = vi.spyOn(imApi, 'retryDelivery').mockResolvedValue(null);
  render(<ImDeliveryControls id="21" canManage />);
  await open();
  expect(screen.queryByRole('button', { name: '重试投递' })).toBeNull();
  click('检查核对记录');
  click('仅清除损坏记录');
  expect(await screen.findByRole('button', { name: '重试投递' })).toBeEnabled();
  expect(retry).not.toHaveBeenCalled();
  expect(reads).toHaveBeenCalledTimes(1);
});

it('drops privileged data on a permission change and ignores late diagnostic pages', async () => {
  let release!: (rows: typeof delivery[]) => void;
  const diagnostics = vi.spyOn(imApi, 'deliveryDiagnostics').mockResolvedValueOnce([delivery])
    .mockImplementationOnce(() => new Promise<typeof delivery[]>(resolve => { release = resolve; }));
  vi.spyOn(imApi, 'deliveries').mockResolvedValue([ordinary]);
  const ui = render(<ImDeliveryControls id="21" canManage />);
  await open();
  await screen.findByText(/diagnostic-receipt/);
  click('加载更多投递');
  ui.rerender(<ImDeliveryControls id="21" canManage={false} />);
  expect(screen.queryByText(/diagnostic-receipt/)).toBeNull();
  expect(diagnostics.mock.calls[1][2]?.aborted).toBe(true);
  await act(async () => { release([delivery]); });
  expect(screen.getByText('尝试 2 次')).toBeTruthy();
  expect(screen.queryByText(/diagnostic-receipt/)).toBeNull();
  expect(screen.queryByRole('button', { name: '重试投递' })).toBeNull();
});

it('aborts a closed list and allows a fresh check after a denial', async () => {
  const diagnostics = vi.spyOn(imApi, 'deliveryDiagnostics')
    .mockImplementationOnce(() => new Promise<never>(() => {}))
    .mockRejectedValueOnce(new ApiError('permission', '不可查看诊断', 403))
    .mockResolvedValue([delivery]);
  render(<ImDeliveryControls id="21" canManage />);
  await open();
  click('关闭投递记录');
  expect(diagnostics.mock.calls[0][2]?.aborted).toBe(true);
  await open();
  await screen.findByText('不可查看诊断');
  expect(screen.queryByText('暂无可见投递')).toBeNull();
  expect(screen.queryByRole('button', { name: '加载更多投递' })).toBeNull();
  click('关闭投递记录');
  await open();
  await screen.findByText(/diagnostic-receipt/);
});

it('keeps the pending operation reachable and respects focus moved during the request', async () => {
  let reject!: (error: Error) => void;
  vi.spyOn(imApi, 'deliveryDiagnostics').mockResolvedValue([delivery]);
  vi.spyOn(imApi, 'retryDelivery').mockImplementation(() => new Promise<never>((_, fail) => { reject = fail; }));
  render(<ImDeliveryControls id="21" canManage />);
  await open();
  screen.getByRole('button', { name: '重试投递' }).focus();
  click('重试投递');
  expect(screen.getByText('正在处理这条投递')).toHaveFocus();
  const close = screen.getByRole('button', { name: '关闭投递记录' });
  close.focus();
  await act(async () => { reject(new TypeError('连接中断')); });
  expect(screen.getByRole('button', { name: '核对本条投递' })).toBeEnabled();
  expect(close).toHaveFocus();
});

it('persists an uncertain retry, checks only that delivery and never replays the write', async () => {
  const diagnostics = vi.spyOn(imApi, 'deliveryDiagnostics').mockResolvedValue([delivery]);
  const retry = vi.spyOn(imApi, 'retryDelivery').mockRejectedValue(new TypeError('连接中断'));
  const ui = render(<ImDeliveryControls id="21" canManage />);
  await open();
  await act(async () => { click('重试投递'); });
  expect(retry.mock.calls[0][0]).toBe('9007199254740993');
  const saved = Array.from({ length: sessionStorage.length }, (_, i) => sessionStorage.getItem(sessionStorage.key(i)!));
  expect(saved).toContain(JSON.stringify(delivery.id));
  expect(JSON.stringify(saved)).not.toContain('diagnostic-receipt');
  ui.unmount();
  render(<ImDeliveryControls id="21" canManage />);
  await open();
  expect(screen.queryByRole('button', { name: '重试投递' })).toBeNull();
  await act(async () => { click('刷新投递状态'); });
  expect(screen.queryByRole('button', { name: '重试投递' })).toBeNull();
  diagnostics.mockResolvedValueOnce([{ ...delivery, id: '9007199254740994' }]);
  await act(async () => { click('核对本条投递'); });
  expect(diagnostics.mock.calls.at(-1)?.slice(0, 2)).toEqual(['21', { after: '9007199254740992', limit: 1 }]);
  expect(screen.queryByRole('button', { name: '已核对，使用当前状态' })).toBeNull();
  expect(screen.queryByRole('button', { name: '重试投递' })).toBeNull();
  await act(async () => { click('核对本条投递'); });
  click('已核对，使用当前状态');
  expect(screen.getByRole('button', { name: '重试投递' })).toBeEnabled();
  expect(retry).toHaveBeenCalledTimes(1);
});

it('replaces only the retried row and keeps earlier pages after confirmation', async () => {
  const diagnostics = vi.spyOn(imApi, 'deliveryDiagnostics')
    .mockResolvedValueOnce([{ ...ordinary, state: 'ACCEPTED' }])
    .mockResolvedValueOnce([delivery])
    .mockResolvedValueOnce([{ ...delivery, state: 'PENDING', receipt: null }]);
  vi.spyOn(imApi, 'retryDelivery').mockResolvedValue(null);
  render(<ImDeliveryControls id="21" canManage />);
  await open();
  await act(async () => { click('加载更多投递'); });
  await act(async () => { click('重试投递'); });
  expect(diagnostics.mock.calls[2][1]).toEqual({ after: '9007199254740992', limit: 1 });
  expect(screen.getByText('尝试 2 次')).toBeTruthy();
  expect(screen.queryByText(/diagnostic-receipt/)).toBeNull();
  expect(screen.queryByRole('button', { name: '核对本条投递' })).toBeNull();
});

it('distinguishes an explicit rejection from an unknown outcome', async () => {
  vi.spyOn(imApi, 'deliveryDiagnostics').mockResolvedValue([delivery]);
  vi.spyOn(imApi, 'retryDelivery').mockRejectedValue(new ApiError('validation', '当前投递状态不可重试', 400));
  render(<ImDeliveryControls id="21" canManage />);
  await open();
  await act(async () => { click('重试投递'); });
  expect(screen.getByText('当前投递状态不可重试')).toBeTruthy();
  expect(screen.queryByText(/重试请求结果未确认/)).toBeNull();
  expect(screen.getByRole('button', { name: '重试投递' })).toBeEnabled();
});
