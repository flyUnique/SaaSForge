import { Form } from 'antd';
import dayjs from 'dayjs';
import { useId } from 'react';

import { DateTimeRangeInput } from '../../../shared/design/DateTimeRangeInput';

export type ReportTimeRange = { createdFrom?: string; createdTo?: string };

export function isReversed(range?: ReportTimeRange) {
  return !!range?.createdFrom && !!range.createdTo && Date.parse(range.createdFrom) > Date.parse(range.createdTo);
}

type Props = {
  label: string;
  range: ReportTimeRange;
  onChange: (next: ReportTimeRange) => void;
};

export function TimeRangeFilter({ label, range, onChange }: Props) {
  const id = useId();
  const start = range.createdFrom ? dayjs(range.createdFrom) : null;
  const end = range.createdTo ? dayjs(range.createdTo) : null;
  const invalid = isReversed(range);
  return <Form.Item className="report-range" label={label} htmlFor={id}
    validateStatus={invalid ? 'error' : undefined} help={invalid && '结束时间不能早于开始时间'}>
    <DateTimeRangeInput id={id} label={label} labelled value={[start, end]}
      onChange={next => onChange({ createdFrom: next?.[0]?.toISOString(), createdTo: next?.[1]?.toISOString() })} />
  </Form.Item>;
}
