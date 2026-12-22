import { Input, Space, Typography } from 'antd';

import type { BiDashboardFilter, BiFilterValue } from '../../../entities/bi/dashboardTypes';

type DashboardFiltersProps = {
  filters: BiDashboardFilter[];
  values: Record<string, BiFilterValue>;
  onChange: (filterKey: string, value: BiFilterValue | undefined) => void;
};

export function DashboardFilters({ filters, values, onChange }: DashboardFiltersProps) {
  if (filters.length === 0) {
    return null;
  }

  return (
    <Space className="bi-dashboard-filters" wrap>
      {filters.map((filter) => (
        <label key={filter.filterKey} className="bi-dashboard-filter">
          <Typography.Text>{filter.label}</Typography.Text>
          <Input
            aria-label={filter.label}
            value={String(values[filter.filterKey]?.value ?? '')}
            placeholder={filter.required ? '必填' : '可选'}
            onChange={(event) => {
              const next = event.target.value.trim();
              onChange(filter.filterKey, next ? { value: next } : undefined);
            }}
          />
        </label>
      ))}
    </Space>
  );
}
