import { Button, DatePicker, Space, TimePicker } from 'antd';
import dayjs, { type Dayjs } from 'dayjs';
import { useId, useRef, type AriaAttributes, type KeyboardEvent } from 'react';

import { useMediaQuery } from '../hooks/useMediaQuery';
import './DateTimeRangeInput.css';

export type DateTimeRange = [Dayjs | null, Dayjs | null] | null;

export const chronologicalRange = {
  validator: (_rule: unknown, range?: DateTimeRange) => range?.[0] && range[1] && range[0].isAfter(range[1])
    ? Promise.reject(new Error('结束时间不能早于开始时间')) : Promise.resolve()
};

type RangePreset = { label: string; value: () => [Dayjs, Dayjs] };
const presets: RangePreset[] = [
  { label: '今天', value: () => { const now = dayjs(); return [now.startOf('day'), now.endOf('day')]; } },
  { label: '近 24 小时', value: () => { const now = dayjs(); return [now.subtract(24, 'hour'), now]; } },
  { label: '近 7 天', value: () => { const now = dayjs(); return [now.subtract(6, 'day').startOf('day'), now.endOf('day')]; } }
];

type Props = Pick<AriaAttributes, 'aria-describedby' | 'aria-invalid' | 'aria-required'> & {
  id?: string; label: string; placeholder?: [string, string]; labelled?: boolean; disabled?: boolean;
  value?: DateTimeRange; onChange?: (next: DateTimeRange) => void;
};

// Enter confirms a picker value. An implicit form submit would discard the unfinished range.
function preventRangeSubmit(event: KeyboardEvent<HTMLDivElement>) {
  if (event.key === 'Enter' && event.target instanceof HTMLInputElement) event.preventDefault();
}

/** Controlled endpoints survive form collapse, a breakpoint change and a partially entered range. */
export function DateTimeRangeInput({
  id, label, placeholder = ['开始时间', '结束时间'], labelled = false, value, onChange, disabled, ...aria
}: Props) {
  const generatedId = useId();
  const startId = id ?? generatedId;
  const endId = startId + '-end';
  const mobile = useMediaQuery('(max-width: 767px)');
  const [start, end] = value ?? [null, null];
  const pending = useRef<DateTimeRange>(null);
  const cancelled = useRef(false);
  // RangePicker defers onChange for a single endpoint until after blur. A query
  // immediately after confirmation must already see that open-ended range.
  function confirmEndpoint() {
    const next = pending.current;
    pending.current = null;
    if (next && Boolean(next[0]) !== Boolean(next[1])) onChange?.(next);
  }
  if (mobile) return <div className="console-date-range" onKeyDown={preventRangeSubmit} role="group" aria-label={label} {...aria}>
    <Space wrap size={4}>
      {presets.map(preset => <Button key={preset.label} size="small" disabled={disabled}
        onClick={() => onChange?.(preset.value())}>{preset.label}</Button>)}
      {(start || end) && <Button type="text" size="small" disabled={disabled}
        onClick={() => onChange?.(null)}>清除时间</Button>}
    </Space>
    <TimeEndpoint id={startId} label={label + '起点'} value={start} disabled={disabled}
      onChange={next => onChange?.([next, end])} />
    <TimeEndpoint id={endId} label={label + '终点'} value={end} disabled={disabled} end
      onChange={next => onChange?.([start, next])} />
  </div>;
  return <div className="console-date-range" onKeyDown={preventRangeSubmit}>
    {!labelled && <label className="console-visually-hidden" htmlFor={startId}>{label}起点</label>}
    <label className="console-visually-hidden" htmlFor={endId}>{label}终点</label>
    <DatePicker.RangePicker id={{ start: startId, end: endId }} allowEmpty={[true, true]} disabled={disabled}
      showTime={{ defaultOpenValue: [dayjs().startOf('day'), dayjs().endOf('day')] }}
      presets={presets} placeholder={placeholder} value={value ?? null}
      popupAlign={{ overflow: { adjustX: true, adjustY: true, shiftX: true } }}
      onCalendarChange={next => { pending.current = next; }}
      onOpenChange={open => {
        if (open) cancelled.current = false;
        else pending.current = null;
      }}
      onOk={confirmEndpoint}
      onKeyDown={event => {
        if (event.key === 'Escape') cancelled.current = true;
        if (event.key === 'Enter' || event.key === 'Tab') confirmEndpoint();
      }}
      onChange={next => {
        // Escape closes the panel, but RangePicker can still emit the abandoned input on blur.
        if (!cancelled.current || !next) onChange?.(next ? [next[0] ?? null, next[1] ?? null] : null);
      }} {...aria} />
  </div>;
}

function TimeEndpoint({ id, label, value, end, onChange, disabled }: {
  id: string; label: string; value: Dayjs | null; end?: boolean; disabled?: boolean; onChange: (value: Dayjs | null) => void;
}) {
  return <div className="console-date-range__endpoint">
    <DatePicker id={id} disabled={disabled} aria-label={label + '日期'} value={value} placeholder={end ? '结束日期' : '开始日期'}
      onChange={next => {
        if (!next) onChange(null);
        else if (value) onChange(next.hour(value.hour()).minute(value.minute()).second(value.second()).millisecond(value.millisecond()));
        else onChange(end ? next.endOf('day') : next.startOf('day'));
      }} />
    <TimePicker aria-label={label + '时间'} value={value} disabled={disabled || !value} allowClear={false}
      placeholder="时间" format="HH:mm:ss" onChange={next => { if (next && value) onChange(value.hour(next.hour()).minute(next.minute()).second(next.second()).millisecond(0)); }} />
  </div>;
}
