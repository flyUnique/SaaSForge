import { InputNumber, Select, Space } from 'antd';

import {
  formatTimeout,
  parseTimeoutParts,
  timeoutUnitOptions,
  type TimeoutUnit
} from './timeoutDuration';

type TimeoutDurationInputProps = {
  value?: string;
  onChange?: (value: string) => void;
  disabled?: boolean;
};

export function TimeoutDurationInput({
  value,
  onChange,
  disabled
}: TimeoutDurationInputProps) {
  const parts = parseTimeoutParts(value);

  function emit(amount: number | null, unit: TimeoutUnit) {
    if (amount == null || amount <= 0) {
      onChange?.(formatTimeout(1, unit));
      return;
    }
    onChange?.(formatTimeout(amount, unit));
  }

  return (
    <Space.Compact style={{ width: '100%' }}>
      <InputNumber
        aria-label="超时数值"
        min={1}
        precision={0}
        value={parts.amount}
        disabled={disabled}
        style={{ width: '60%' }}
        onChange={(next) => emit(typeof next === 'number' ? next : null, parts.unit)}
      />
      <Select
        aria-label="超时单位"
        value={parts.unit}
        disabled={disabled}
        options={timeoutUnitOptions}
        style={{ width: '40%' }}
        onChange={(unit: TimeoutUnit) => emit(parts.amount, unit)}
      />
    </Space.Compact>
  );
}
