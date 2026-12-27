import { useState } from 'react';
import { InputNumber, Select, Space } from 'antd';

import {
  parseTimeoutParts,
  timeoutUnitOptions,
  type TimeoutUnit
} from './timeoutDuration';

type TimeoutDurationInputProps = {
  value?: string;
  onChange?: (value: string) => void;
  disabled?: boolean;
  id?: string;
};

export function TimeoutDurationInput({
  value,
  onChange,
  disabled,
  ...inputProps
}: TimeoutDurationInputProps) {
  const [emptyUnit, setEmptyUnit] = useState<TimeoutUnit>('s');
  const parts = parseTimeoutParts(value);
  const selectedUnit = value ? parts.unit : emptyUnit;

  function emit(amount: number | null, unit: TimeoutUnit) {
    if (amount == null) setEmptyUnit(unit);
    onChange?.(amount == null ? '' : `${amount}${unit}`);
  }

  return (
    <Space.Compact style={{ width: '100%' }}>
      <InputNumber
        {...inputProps}
        aria-label="超时数值"
        value={parts.amount}
        disabled={disabled}
        style={{ width: '60%' }}
        onChange={(next) => emit(next, selectedUnit)}
      />
      <Select
        aria-label="超时单位"
        value={selectedUnit}
        disabled={disabled}
        options={timeoutUnitOptions}
        style={{ width: '40%' }}
        onChange={(unit: TimeoutUnit) => emit(parts.amount, unit)}
      />
    </Space.Compact>
  );
}
