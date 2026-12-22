import { Button, Select, Space } from 'antd';

import type { AgentCapability } from '../../entities/agent/types';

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
  const options = capabilities.map((capability) => ({
    value: capabilityKey(capability.capabilityCode, capability.capabilityVersion),
    label: `${capability.capabilityCode} / v${capability.capabilityVersion}`
  }));

  return (
    <Space direction="vertical" size={8} style={{ width: '100%' }}>
      {value.map((item, index) => (
        <Space key={`${item.capabilityCode}:${item.capabilityVersion}:${index}`} align="start" style={{ width: '100%' }}>
          <Select
            aria-label={`能力 ${index + 1}`}
            value={item.capabilityCode ? capabilityKey(item.capabilityCode, item.capabilityVersion) : undefined}
            options={options}
            placeholder="选择能力版本"
            style={{ minWidth: 360 }}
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
            onClick={() => onChange(value.filter((_, itemIndex) => itemIndex !== index))}
          >
            移除
          </Button>
        </Space>
      ))}
      <Button disabled={disabled} onClick={() => onChange([...value, { capabilityCode: '', capabilityVersion: 0 }])}>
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
