import { Button, Select, Space, Typography } from 'antd';
import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import { QueryFeedback } from '../golden/GoldenFeedback';

export const initialDiagnosticPage = { offset: 0, limit: 100 };
type Page = typeof initialDiagnosticPage;

type Props = {
  label: '诊断' | '时间线';
  compact?: boolean;
  page: Page;
  query: {
    data?: { entries: readonly unknown[]; hasMore: boolean };
    loading: boolean;
    error?: string;
    reload: () => void;
  };
  onChange: (page: Page) => void;
};

// Offset reads can fail on any page. Keep the paging controls mounted so the
// previous window is reachable even when the current one cannot be read.
export function DiagnosticPager({
  label,
  compact,
  page: { offset, limit },
  query,
  onChange
}: Props) {
  const { loading, data } = query;
  const { pager, rememberSize } = usePageStepFocus(loading);
  const size = compact ? 'small' : 'middle';
  const next = offset + limit;
  return (
    <div
      role="region"
      aria-label={`${label}分页`}
      aria-busy={loading}
      {...pager}
    >
      {(query.error || loading) && <QueryFeedback query={query} />}
      <Space wrap>
        <Select
          aria-label={`${label}每页条数`}
          size={size}
          style={{ width: 112 }}
          disabled={loading}
          value={limit}
          options={[1, 10, 20, 50, 100].map((value) => ({
            value,
            label: `${value} 条 / 页`
          }))}
          onChange={(value) => {
            rememberSize();
            onChange({ offset: 0, limit: value });
          }}
        />
        <Button
          size={size}
          disabled={loading || !offset}
          onClick={() =>
            onChange({ offset: Math.max(0, offset - limit), limit })
          }
        >
          上一页{label}
        </Button>
        <Typography.Text type="secondary" role="status">
          {compact ? '诊断偏移' : '偏移'} {offset}
          {data &&
            !compact &&
            ` · ${label === '诊断' ? '本页 ' : ''}${data.entries.length} 条`}
        </Typography.Text>
        <Button
          size={size}
          disabled={loading || !data?.hasMore || next > 1000}
          onClick={() => onChange({ offset: next, limit })}
        >
          下一页{label}
        </Button>
      </Space>
    </div>
  );
}
