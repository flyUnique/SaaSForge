import { fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';

import { LifecycleImpactPanel } from './LifecycleImpactPanel';

const item = { resourceType: 'DEFINITION', metadataScope: 'APP', resourceId: '71', code: 'summary',
  name: '摘要', status: 'ACTIVE', versionNo: '3' } as const;
const choice = { action: 'RETIRE', version: { versionId: '72', version: 2, status: 'ACTIVE',
  versionNo: '9', contentHash: 'a'.repeat(64) } } as const;

function result(pageNo: number, total = 50000) {
  const first = (pageNo - 1) * 20 + 1;
  const items = Array.from({ length: Math.min(20, total - first + 1) }, (_, i) => ({
    type: 'AGENT_RUN', id: String(100000 + first + i), status: 'SUCCEEDED', direct: true, blocking: false, inFlight: false
  }));
  const data = { ...item, ...choice.version, action: choice.action, allowed: true, hasOtherImpact: false,
    total: String(total), pageNo, pageSize: 20, items, hasNext: pageNo * 20 < total, totalPages: String(Math.ceil(total / 20)),
    blockingTotal: '0', inFlightTotal: '0' };
  return { ok: true, json: async () => ({ success: true, data }) };
}

afterEach(() => { vi.unstubAllGlobals(); });

it('keeps the submit button as the return target when the drawer opens a confirmation by mouse', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(result(1, 1)));
  const onSubmit = vi.fn().mockResolvedValue(false);
  render(<LifecycleImpactPanel item={item} choice={choice} reason="等待复核" busy={false} onReason={vi.fn()} onSubmit={onSubmit} />);
  await screen.findByText(/ID 100001/);
  const reason = screen.getByDisplayValue('等待复核');
  const submit = screen.getByRole('button', { name: '提交退役' });
  reason.focus();
  expect(fireEvent.mouseDown(submit, { button: 2 })).toBe(true);
  expect(reason).toHaveFocus();
  expect(fireEvent.mouseDown(submit, { button: 0 })).toBe(false);
  expect(submit).toHaveFocus();
  expect(onSubmit).not.toHaveBeenCalled();
  fireEvent.click(submit);
  expect(onSubmit).toHaveBeenCalledTimes(1);
});

it('goes straight to the last or requested page without rounding page numbers or replaying a write', async () => {
  const fetch = vi.fn().mockResolvedValueOnce(result(1)).mockResolvedValueOnce(result(2500))
    .mockResolvedValueOnce(result(123)).mockResolvedValueOnce(result(1));
  vi.stubGlobal('fetch', fetch);
  render(<LifecycleImpactPanel item={item} choice={choice} reason="保留输入" busy={false} onReason={vi.fn()} onSubmit={vi.fn()} />);
  await screen.findByText(/ID 100001/);
  fireEvent.click(screen.getByRole('button', { name: '末页' }));
  expect(await screen.findByText(/ID 150000/)).toBeVisible();
  expect(screen.getByRole('button', { name: '末页' })).toBeDisabled();
  const page = screen.getByRole('textbox', { name: '跳转页码' });
  const user = userEvent.setup();
  await user.click(page);
  for (const input of ['0', '2501', '1e2', '1.2', '99999999999999999999']) {
    fireEvent.change(page, { target: { value: input } });
    await user.keyboard('{Enter}');
    expect(screen.getByRole('button', { name: '跳转' })).toBeDisabled();
    expect(page).toHaveAttribute('aria-invalid', 'true');
  }
  fireEvent.change(page, { target: { value: '123' } });
  expect(fireEvent.keyDown(page, { key: 'Enter', keyCode: 13, isComposing: true })).toBe(true);
  fireEvent.keyUp(page, { key: 'Enter', keyCode: 13 });
  expect(fetch).toHaveBeenCalledTimes(2);
  await user.keyboard('{Enter}');
  expect(await screen.findByText(/ID 102441/)).toBeVisible();
  expect(screen.getByRole('group', { name: '引用检查' })).toHaveFocus();
  fireEvent.click(screen.getByRole('button', { name: '首页' }));
  await screen.findByText(/ID 100001/);
  expect(screen.getByDisplayValue('保留输入')).toBeEnabled();
  expect(fetch.mock.calls.map(([url]) => new URL(url, 'http://localhost').searchParams.get('pageNo')))
    .toEqual(['1', '2500', '123', '1']);
  for (const [, init] of fetch.mock.calls) expect(init.method ?? 'GET').toBe('GET');
});

it('disables retirement and keeps the reason when the page disappears until the impacts are checked again', async () => {
  const fetch = vi.fn().mockResolvedValueOnce(result(1, 21)).mockResolvedValueOnce(result(2, 20))
    .mockResolvedValueOnce(result(1, 20));
  vi.stubGlobal('fetch', fetch);
  render(<LifecycleImpactPanel item={item} choice={choice} reason="等待复核" busy={false} onReason={vi.fn()} onSubmit={vi.fn()} />);
  fireEvent.click(await screen.findByRole('button', { name: /下一页/ }));
  expect(await screen.findByText(/引用.*重新检查/)).toBeVisible();
  expect(screen.getByRole('group', { name: '引用检查' })).toHaveFocus();
  expect(screen.getByRole('button', { name: '提交退役' })).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: '重新检查影响' }));
  await screen.findByText(/ID 100020/);
  expect(screen.getByDisplayValue('等待复核')).toBeEnabled();
  expect(screen.getByRole('button', { name: '提交退役' })).toBeEnabled();
});
