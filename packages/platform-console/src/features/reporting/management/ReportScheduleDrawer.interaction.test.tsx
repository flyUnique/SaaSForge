import { act, fireEvent, screen, waitFor, cleanup } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { afterEach, it, expect, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { ReportScheduleDrawer } from './ReportScheduleDrawer';
import { ReportScheduleTiming } from './ReportScheduleTiming';

afterEach(cleanup);

it('keeps the Cron editor focused when an intermediate expression matches a preset', async () => {
  function ExistingSchedule() {
    const [value, setValue] = useState('0 0 9 * * MON,WED');
    return <ReportScheduleTiming value={value} onChange={setValue} />;
  }

  const user = userEvent.setup();
  renderWithDesign(<ExistingSchedule />);
  const input = screen.getByRole('textbox', { name: 'Cron' });
  await user.click(input);
  fireEvent.change(input, { target: { value: '0 0 9 * * MON' } });
  expect(input).toHaveFocus();
  await user.type(input, ',FRI');
  expect(input).toHaveValue('0 0 9 * * MON,FRI');
});

it('locks the form and all three out-of-form JSON editors during the actual save', async () => {
  let finish!: () => void;
  const submit = vi.fn(() => new Promise<void>(resolve => { finish = resolve; }));
  renderWithDesign(<ReportScheduleDrawer open reportDefinitionId="101" onClose={vi.fn()} onSubmit={submit} />);
  fireEvent.change(screen.getByLabelText('计划名称'), { target: { value: 'Schedule' } });
  for (const prefix of ['调度参数', '通知策略', '分享策略']) {
    const addName = prefix === '调度参数' ? '新增参数' : prefix === '通知策略' ? '新增通知策略' : '新增分享策略';
    await userEvent.click(screen.getByRole('button', { name: new RegExp(addName) }));
    fireEvent.change(screen.getByLabelText(`${prefix}键 1`), { target: { value: 'fixture' } });
  }
  await userEvent.click(screen.getByRole('button', { name: /保\s*存/ }));
  await waitFor(() => expect(submit).toHaveBeenCalledOnce());
  expect(screen.getByLabelText('计划名称')).toBeDisabled();
  for (const button of screen.getAllByRole('button', { name: /新增/ })) expect(button).toBeDisabled();
  for (const prefix of ['调度参数', '通知策略', '分享策略']) expect(screen.getByLabelText(`${prefix}键 1`)).toBeDisabled();
  for (const button of screen.getAllByRole('button', { name: /删除/ })) expect(button).toBeDisabled();
  await act(async () => finish());
});

it.each([[1, 31], [15, 14]])('keeps rapid arrow navigation from day %i to day %i after deferred positioning', (before, after) => {
  vi.useFakeTimers();
  try {
    const change = vi.fn();
    renderWithDesign(<ReportScheduleTiming value={`0 5 16 ${before} * *`} onChange={change} />);
    const day = screen.getByRole('combobox', { name: '每月执行日' });
    act(() => day.focus());
    fireEvent.keyDown(day, { key: 'ArrowDown', which: 40, keyCode: 40 });
    fireEvent.keyDown(day, { key: 'ArrowUp', which: 38, keyCode: 38 });
    act(() => { vi.advanceTimersByTime(100); });
    expect(change).not.toHaveBeenCalled();
    fireEvent.keyDown(day, { key: 'Enter', which: 13, keyCode: 13 });
    expect(change).toHaveBeenCalledTimes(1);
    expect(change).toHaveBeenCalledWith(`0 5 16 ${after} * *`);
  } finally {
    vi.useRealTimers();
  }
});

it('confirms the selected day without jumping to the first option before positioning', () => {
  vi.useFakeTimers();
  try {
    const change = vi.fn();
    renderWithDesign(<ReportScheduleTiming value="0 5 16 15 * *" onChange={change} />);
    const day = screen.getByRole('combobox', { name: '每月执行日' });
    act(() => day.focus());
    fireEvent.keyDown(day, { key: 'ArrowDown', which: 40, keyCode: 40 });
    fireEvent.keyDown(day, { key: 'Enter', which: 13, keyCode: 13 });
    act(() => { vi.advanceTimersByTime(100); });
    expect(change).not.toHaveBeenCalled();
    expect(day).toHaveAttribute('aria-expanded', 'false');
  } finally {
    vi.useRealTimers();
  }
});
