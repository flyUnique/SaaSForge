import type { ReactNode } from 'react';
import { Button, Select, Space, Typography } from 'antd';
import {
  MAX_PAGE_SIZE,
  type PageQuery,
  type PageResult
} from '../../../shared/api/pageTypes';
import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import { QueryFeedback } from '../golden/GoldenFeedback';

export const initialFlowPage: PageQuery = {
  pageNo: 1,
  pageSize: MAX_PAGE_SIZE
};

type Props = {
  label: string;
  page: PageQuery;
  query: {
    data?: Pick<PageResult<unknown>, 'total' | 'hasNext'>;
    loading: boolean;
    error?: string;
    reload: () => void;
  };
  onChange: (page: PageQuery) => void;
  refreshing?: boolean;
  children?: ReactNode;
};

export function FileParseFlowPager({
  label,
  page: { pageNo, pageSize },
  query,
  onChange,
  refreshing,
  children
}: Props) {
  const { data, error } = query;
  const loading = query.loading || !!refreshing;
  const { pager, rememberSize } = usePageStepFocus(loading);
  return (
    <div
      {...pager}
      role="region"
      aria-label={`${label}分页`}
      aria-busy={loading}
    >
      {(query.loading || error) && <QueryFeedback query={query} />}
      <Space wrap>
        <Typography.Text role="status">
          {label}第 {pageNo} 页{data && ` · 共 ${data.total} 条`}
        </Typography.Text>
        {(!data || data.total > 1 || pageNo > 1) && (
          <Select
            aria-label={`${label}每页条数`}
            size="small"
            style={{ width: 112 }}
            value={pageSize}
            disabled={loading}
            options={[1, 10, 20, 50, 100].map((value) => ({
              value,
              label: `${value} 条 / 页`
            }))}
            onChange={(size) => {
              rememberSize();
              onChange({ pageNo: 1, pageSize: size });
            }}
          />
        )}
        <Button
          disabled={loading || pageNo <= 1}
          onClick={() => onChange({ pageNo: pageNo - 1, pageSize })}
        >
          上一页{label}
        </Button>
        <Button
          disabled={loading || !data?.hasNext}
          onClick={() => onChange({ pageNo: pageNo + 1, pageSize })}
        >
          下一页{label}
        </Button>
        {children}
      </Space>
    </div>
  );
}
