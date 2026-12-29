import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import { Alert, Button, Space, Table, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';

import type { ReportScalar } from '../../../entities/reporting/formulaTypes';
import type { ReportTablePageRow } from '../../../entities/reporting/snapshotTypes';
import { scrollTableWithArrows } from '../../../shared/ui/DataTableShell/scrollTableWithArrows';
import { humanizeKey, scalarClassName, scalarText, tableRowValues } from './reportTableValues';
import './reportDetailTable.css';

type DetailRow = { rowKey: number; values: Record<string, ReportScalar> };

export function ReportDetailTable({ rows, schema, label, compact = true }: {
  rows: ReportTablePageRow[];
  schema: string[];
  label: string;
  compact?: boolean;
}) {
  const items = rows.map((row, index) => ({ rowKey: row.rowIndex ?? index, values: tableRowValues(row) }));
  const keys = schema.length ? schema : [...new Set(items.flatMap(row => Object.keys(row.values)))];
  const columns: ColumnsType<DetailRow> = keys.map(key => ({
    title: <span>{humanizeKey(key)}</span>,
    key,
    align: items.some(row => row.values[key]?.type === 'NUMBER') ? 'right' : 'left',
    render: (_, row) => {
      const value = row.values[key];
      return <Typography.Text className={scalarClassName(value)}>{scalarText(value)}</Typography.Text>;
    }
  }));
  if (!columns.length) columns.push({ title: '结果', render: () => '' });
  return <div className="report-detail-scroll" role="region" aria-label={label} tabIndex={0}
    onKeyDown={scrollTableWithArrows} style={{ maxWidth: '100%', overflowX: 'auto' }}>
    <Table size={compact ? 'small' : 'middle'} pagination={false} dataSource={items} rowKey="rowKey"
      columns={columns} />
  </div>;
}

export function ReportDetailPager({ page, onChange, loading = false, error, retryLabel = '重试', onRetry }: {
  loading?: boolean;
  page: { pageNo: number; totalPages: number; hasNext?: boolean };
  onChange: (next: number) => void;
  error?: string;
  retryLabel?: string;
  onRetry?: () => void;
}) {
  const { pager } = usePageStepFocus(loading);
  const multiple = page.totalPages > 1;
  if (!multiple && !error) return null;
  return <Space wrap {...pager} size={6} className="report-detail-pager">
    {error && <Alert type="error" message={error} action={
      <Button disabled={loading} aria-label={retryLabel} onClick={event => {
        // A successful single-page retry removes the entire pager.
        if (!multiple) event.currentTarget.closest<HTMLElement>('section[tabindex], [role="group"][tabindex]')?.focus();
        if (onRetry) onRetry();
        else onChange(page.pageNo);
      }}>{retryLabel}</Button>
    } />}
    {multiple && <>
      <Button disabled={loading || page.pageNo <= 1} onClick={() => onChange(page.pageNo - 1)}>上一页</Button>
      <Typography.Text aria-live="polite">{page.pageNo} / {page.totalPages}</Typography.Text>
      <Button disabled={loading || !!error || page.hasNext === false || page.pageNo >= page.totalPages}
        onClick={() => onChange(page.pageNo + 1)}>下一页</Button>
    </>}
  </Space>;
}
