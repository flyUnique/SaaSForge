import { fireEvent, screen } from '@testing-library/react';
import dayjs from 'dayjs';
import { useState } from 'react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { chronologicalRange, DateTimeRangeInput, type DateTimeRange } from './DateTimeRangeInput';

afterEach(() => { vi.useRealTimers(); vi.restoreAllMocks(); });

function Range({ initial = null }: { initial?: DateTimeRange }) {
  const [value, setValue] = useState(initial);
  return <DateTimeRangeInput label="创建时间" value={value} onChange={setValue} />;
}

it('uses local calendar boundaries for mobile presets and clears both endpoints', () => {
  const native = window.matchMedia;
  vi.spyOn(window, 'matchMedia').mockImplementation(query =>
    query === '(max-width: 767px)' ? { ...native(query), matches: true } : native(query));
  vi.useFakeTimers({ toFake: ['Date'] });
  vi.setSystemTime(new Date(2026, 0, 3, 9, 12, 45));
  renderWithDesign(<Range />);
  const start = screen.getByLabelText('创建时间起点日期');
  const end = screen.getByLabelText('创建时间终点日期');
  const fromTime = screen.getByLabelText('创建时间起点时间');
  const toTime = screen.getByLabelText('创建时间终点时间');
  expect(toTime).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: '近 7 天' }));
  expect(start).toHaveValue('2025-12-28');
  expect(end).toHaveValue('2026-01-03');
  expect(fromTime).toHaveValue('00:00:00');
  expect(toTime).toHaveValue('23:59:59');
  fireEvent.click(screen.getByRole('button', { name: '近 24 小时' }));
  expect(start).toHaveValue('2026-01-02');
  expect(fromTime).toHaveValue('09:12:45');
  expect(toTime).toHaveValue('09:12:45');
  fireEvent.click(screen.getByRole('button', { name: '清除时间' }));
  expect(start).toHaveValue('');
  expect(end).toHaveValue('');
  expect(fromTime).toBeDisabled();
});

it('keeps the two desktop date fields distinctly labelled even without a form label', () => {
  renderWithDesign(<Range initial={[dayjs('2026-09-09T04:05:06'), null]} />);
  expect(screen.getByLabelText('创建时间起点')).toHaveValue('2026-09-09 04:05:06');
  expect(screen.getByLabelText('创建时间终点')).toHaveValue('');
});

it('confirms the time endpoint with Enter without submitting the current filters', () => {
  renderWithDesign(<Range initial={[dayjs('2026-09-09T04:05:06'), null]} />);
  const start = screen.getByLabelText('创建时间起点');
  const end = screen.getByLabelText('创建时间终点');
  expect(fireEvent.keyDown(start, { key: 'Enter' })).toBe(false);
  expect(fireEvent.keyDown(end, { key: 'Enter' })).toBe(false);
  expect(fireEvent.keyDown(end, { key: 'Tab' })).toBe(true);
});

it('reports an open-ended range as soon as the user confirms the first field', () => {
  const change = vi.fn();
  renderWithDesign(<DateTimeRangeInput label="创建时间" onChange={change} />);
  const start = screen.getByLabelText('创建时间起点');
  fireEvent.focus(start);
  fireEvent.change(start, { target: { value: '2026-09-09 04:05:06' } });
  expect(change).not.toHaveBeenCalled();
  fireEvent.keyDown(start, { key: 'Enter', code: 'Enter' });
  expect(change).toHaveBeenCalledWith([dayjs('2026-09-09T04:05:06'), null]);
});

it('accepts either open endpoint and equal boundaries and rejects reversed values', async () => {
  const now = dayjs();
  for (const bounds of [[now, null], [null, now], [now, now], null] as DateTimeRange[]) {
    await expect(chronologicalRange.validator({}, bounds)).resolves.toBeUndefined();
  }
  await expect(chronologicalRange.validator({}, [now, now.subtract(1, 'second')]))
    .rejects.toThrow('结束时间不能早于开始时间');
});
