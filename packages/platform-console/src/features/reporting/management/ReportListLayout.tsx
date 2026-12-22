import { ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { Button, Form, Space } from 'antd';
import { useEffect, useId, useRef, useState, type ReactNode } from 'react';

import { FilterPanel } from '../../../shared/design/FilterPanel';
import { useMediaQuery } from '../../../shared/hooks/useMediaQuery';
import { DataTableShell, type DataTableShellProps } from '../../../shared/ui/DataTableShell/DataTableShell';
import { isReversed, type ReportTimeRange } from './TimeRangeFilter';
import './reportManagement.css';

type FilterProps = {
  active: boolean;
  loading: boolean;
  onApply: () => void;
  onReset: () => void;
  onRefresh: () => void;
  children: ReactNode;
  compact?: boolean;
  primary?: ReactNode;
  timeRange?: ReportTimeRange;
  submitText?: '查询' | '筛选';
};

export function ReportFilters({
  active, loading, children, onApply, onReset, onRefresh, compact, primary, timeRange, submitText = '筛选'
}: FilterProps) {
  const invalid = isReversed(timeRange);
  const mobile = useMediaQuery('(max-width: 767px)');
  const [submitted, setSubmitted] = useState(0);
  const container = useRef<HTMLDivElement>(null);
  const label = submitText === '查询' ? '筛选条件' : '查询条件';

  function submit() {
    if (invalid) return;
    onApply();
    if (mobile) setSubmitted(previous => previous + 1);
  }

  useEffect(() => {
    if (!submitted) return;
    container.current?.querySelector<HTMLElement>('[aria-expanded="false"]')?.focus();
  }, [submitted]);

  return <div className="report-filter-row" ref={container}>
    <FilterPanel key={submitted} label={active ? label + ' · 已应用' : label}>
      <Form className={'report-filters' + (compact ? ' report-filters--compact' : '')}
        layout="vertical" onFinish={submit}>
        {children}
        <div className="report-filter-actions">
          <Button type="primary" htmlType="submit" disabled={invalid} icon={<SearchOutlined aria-hidden />}>{submitText}</Button>
          <Button onClick={onReset}>重置</Button>
          <Button icon={<ReloadOutlined aria-hidden />} aria-label="刷新" loading={loading} onClick={onRefresh}>刷新</Button>
        </div>
      </Form>
    </FilterPanel>
    {primary}
  </div>;
}

export function ReportTable<T extends object>({ mobileRow, ...props }: DataTableShellProps<T> & {
  mobileRow: (item: T) => ReactNode;
}) {
  return <div className="report-table">
    <DataTableShell {...props} recordLayout={mobileRow} />
  </div>;
}

export function ReportRow({ title, status, children, actions }: {
  title: ReactNode; status: ReactNode; children: ReactNode; actions: ReactNode;
}) {
  const titleId = useId();
  return <article className="report-record" aria-labelledby={titleId}>
    <header><strong id={titleId}>{title}</strong><div>{status}</div></header>
    <div className="report-record__info">{children}</div>
    {actions}
  </article>;
}

export function RowActions({ children }: { children: ReactNode }) {
  return <Space className="report-row-actions" wrap size={4}>{children}</Space>;
}
