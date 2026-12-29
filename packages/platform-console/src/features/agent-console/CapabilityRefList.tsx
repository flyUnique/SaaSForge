import { Button, Select, Space } from 'antd';

import type { AgentCapability } from '../../entities/agent/types';
import { useFormListFocus } from '../../shared/hooks/useFormListFocus';

export type CapabilityRefValue = {
  capabilityCode: string;
  capabilityVersion: number;
};

export function CapabilityRefList({
  value,
  onChange,
  capabilities,
  disabled = false
}: {
  value: CapabilityRefValue[];
  onChange: (value: CapabilityRefValue[]) => void;
  capabilities: AgentCapability[];
  disabled?: boolean;
}) {
  const focus = useFormListFocus();
  const options = capabilities.map((capability) => ({
    value: capabilityKey(capability.capabilityCode, capability.capabilityVersion),
    label: `${capability.capabilityCode} / v${capability.capabilityVersion}`
  }));

  return (
    <Space direction="vertical" size={8} style={{ width: '100%' }}>
      {value.map((item, index) => (
        <div key={index} ref={focus.bind(index)} style={{ display: 'flex', gap: 8, alignItems: 'start' }}>
          <Select
            aria-label={`能力 ${index + 1}`}
            value={item.capabilityCode ? capabilityKey(item.capabilityCode, item.capabilityVersion) : undefined}
            options={options}
            placeholder="选择能力版本"
            style={{ flex: 1, minWidth: 0 }}
            disabled={disabled}
            showSearch
            onChange={(selected) => {
              const next = [...value];
              next[index] = parseCapabilityKey(selected);
              onChange(next);
            }}
          />
          <Button
            aria-label={`移除能力 ${index + 1}`}
            disabled={disabled}
            onClick={() => {
              focus.removing(index, value.length);
              onChange(value.filter((_, itemIndex) => itemIndex !== index));
            }}
          >
            移除
          </Button>
        </div>
      ))}
      <Button key="add" ref={focus.bind('add')} disabled={disabled} onClick={() => {
        focus.adding(value.length);
        onChange([...value, { capabilityCode: '', capabilityVersion: 0 }]);
      }}>
        添加能力
      </Button>
    </Space>
  );
}

function capabilityKey(capabilityCode: string, capabilityVersion: number) {
  return `${capabilityCode}::${capabilityVersion}`;
}

function parseCapabilityKey(value: string): CapabilityRefValue {
  const separator = value.lastIndexOf('::');
  return {
    capabilityCode: value.slice(0, separator),
    capabilityVersion: Number(value.slice(separator + 2))
  };
}
