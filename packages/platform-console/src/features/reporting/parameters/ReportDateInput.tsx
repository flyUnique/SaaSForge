import { DatePicker } from 'antd';
import dayjs from 'dayjs';
import { forwardRef, type AriaAttributes, type ComponentRef } from 'react';
import { useDatePickerText } from '../../../shared/hooks/useDatePickerText';
import { parseReportDateTime } from './reportParameters';
import './reportParameters.css';

type Props = AriaAttributes & {
  id?: string;
  disabled?: boolean;
  value: string;
  dateTime: boolean;
  separator?: 'T' | ' ';
  onChange: (value: string) => void;
};

export const ReportDateInput = forwardRef<ComponentRef<typeof DatePicker>, Props>(function ReportDateInput(
  { value, dateTime, separator = ' ', onChange, ...input }, ref
) {
  const draft = useDatePickerText();
  const format = dateTime ? `YYYY-MM-DD${separator}HH:mm:ss.SSS` : 'YYYY-MM-DD';
  const parsed = dateTime ? parseReportDateTime(value) : value;
  const date = parsed ? dayjs(parsed) : null;
  return <div onInputCapture={draft.capture}>
    <DatePicker {...input} ref={ref} style={{ width: '100%' }}
      placeholder={dateTime ? '请选择日期时间' : '请选择日期'}
      value={date?.isValid() && (dateTime || date.format(format) === value) ? date : null}
      classNames={{ popup: { root: 'report-date-time-popup' } }} showTime={dateTime ? { millisecondStep: 1 } : false} format={format}
      preserveInvalidOnBlur onBlur={() => {
        const text = draft.take();
        if (text === undefined || text === (date?.isValid() ? date.format(format) : value)) return;
        onChange(dateTime ? text.replace(' ', 'T') : text);
      }}
      onChange={selected => {
        draft.take();
        onChange(selected?.format(dateTime ? 'YYYY-MM-DDTHH:mm:ss.SSS' : format) ?? '');
      }} />
  </div>;
});
