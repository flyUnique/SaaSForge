import { Input, Select, TimePicker, Typography } from 'antd';
import dayjs from 'dayjs';
import { useState } from 'react';

import { parseTiming, scheduleFrequencies, timingCron, weekdayLabels, weekdays, type ScheduleTiming } from './reportScheduleTimingModel';

type Props = { value?: string; onChange?: (cron: string) => void; id?: string; disabled?: boolean };

export function ReportScheduleTiming({ value = '', onChange, id, disabled }: Props) {
  const [editingCron, setEditingCron] = useState(false);
  const timing = parseTiming(value);
  const frequency = editingCron ? 'custom' : timing.frequency;

  function update(patch: Partial<ScheduleTiming>) {
    onChange?.(timingCron({ ...timing, ...patch }));
  }

  return <div className="report-timing">
    <div className="report-timing__controls">
      <Select id={frequency === 'custom' ? undefined : id} aria-label="执行频率" disabled={disabled} value={frequency} style={{ width: 148 }}
        options={Object.entries(scheduleFrequencies).map(([value, label]) => ({ value, label }))}
        onChange={next => {
          setEditingCron(next === 'custom');
          if (next !== 'custom') update({ frequency: next });
        }} />
      {frequency === 'weekly' && <Select aria-label="每周执行日" disabled={disabled} value={timing.weekday} style={{ width: 96 }}
        options={weekdays.map((value, index) => ({ value, label: weekdayLabels[index] }))}
        onChange={weekday => update({ weekday })} />}
      {frequency === 'monthly' && <Select aria-label="每月执行日" disabled={disabled} value={timing.day} style={{ width: 96 }}
        options={Array.from({ length: 31 }, (_, index) => ({ value: index + 1, label: `${index + 1} 日` }))}
        onChange={day => update({ day })} />}
      {frequency === 'custom'
        ? <Input id={id} aria-label="Cron" disabled={disabled} style={{ width: 212 }} placeholder="秒 分 时 日 月 星期"
            value={value} onChange={event => {
              setEditingCron(true);
              onChange?.(event.target.value);
            }} />
        : <TimePicker aria-label="执行时间" disabled={disabled} style={{ width: 120 }} format="HH:mm" allowClear={false} needConfirm={false}
            value={dayjs().hour(timing.hour).minute(timing.minute).second(0)}
            onChange={time => { if (time) update({ hour: time.hour(), minute: time.minute() }); }} />}
    </div>
    {frequency === 'monthly' && timing.day > 28 && <Typography.Text type="warning">没有该日期的月份将跳过执行。</Typography.Text>}
    <Typography.Text type="secondary">{frequency === 'custom' ? '使用六段表达式，依次填写秒、分、时、日、月和星期。' : `Cron  ${value}`}</Typography.Text>
  </div>;
}
