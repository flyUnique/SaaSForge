import { Button, Select, Space, Tag, Typography } from 'antd';
import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import type {
  FileParseDebugRunState,
  FileParseDebugCaseState,
  FileParseDebugMode
} from '../../../entities/file-parsing/debugTypes';
import {
  StatusTag,
  type StatusTone
} from '../../../shared/ui/StatusTag/StatusTag';
export type GoldenFormState = { dirty: boolean; pending: boolean };
const labels: Record<FileParseDebugRunState | FileParseDebugCaseState, string> =
  {
    PENDING: '待执行',
    RUNNING: '运行中',
    WAITING_NODES: '等待处理节点',
    WAITING_RESOURCE: '等待资源',
    COMPLETED: '已完成',
    PASS: '通过',
    FAIL: '有差异',
    ERROR: '异常',
    CANCELLED: '已取消'
  };
export const goldenModeLabel = (mode: FileParseDebugMode) =>
  mode === 'RULE_REPLAY' ? '规则回放' : '解析对比';
export function GoldenCaseTags({ tags }: { tags: string[] }) {
  if (!tags.length) return <>—</>;
  return <div className="golden-case-tags">
    {tags.map((tag, index) => <Tag key={index}>{tag}</Tag>)}
  </div>;
}

export function GoldenStateTag({
  state
}: {
  state: FileParseDebugRunState | FileParseDebugCaseState;
}) {
  const tone: StatusTone =
    state === 'PASS' || state === 'COMPLETED'
      ? 'success'
      : state === 'ERROR'
        ? 'error'
        : state === 'FAIL'
          ? 'warning'
          : state === 'CANCELLED'
            ? 'default'
            : 'processing';
  return <StatusTag tone={tone}>{labels[state]}</StatusTag>;
}
/** The authorized offset lists deliberately have no total or inferable last page. */
export function GoldenListPagination({
  label,
  offset,
  limit,
  count,
  loading,
  onChange
}: {
  label: string;
  offset: number;
  limit: number;
  count: number;
  loading: boolean;
  onChange: (offset: number, limit: number) => void;
}) {
  const { pager, rememberSize } = usePageStepFocus(loading);
  return (
    <div
      role="region"
      aria-label={`${label}分页`}
      className="golden-management-pagination"
    >
      <Typography.Text type="secondary" role="status" aria-busy={loading}>
        第 {Math.floor(offset / limit) + 1} 页 · 本页 {count} 条
        {!loading && count === 0 && ' · 授权过滤可能产生空页'}
      </Typography.Text>
      <Space wrap {...pager}>
        <Select
          aria-label={`${label}每页条数`}
          style={{ width: 112 }}
          value={limit}
          disabled={loading}
          options={[20, 50, 100].map((value) => ({
            value,
            label: `${value} 条 / 页`
          }))}
          onChange={(size) => {
            rememberSize();
            onChange(0, size);
          }}
        />
        <Button
          disabled={loading || offset === 0}
          aria-label={`上一页${label === '样本库' ? '样本' : '运行'}`}
          onClick={() => onChange(Math.max(0, offset - limit), limit)}
        >
          上一页
        </Button>
        <Button
          disabled={loading}
          aria-label={`下一页${label === '样本库' ? '样本' : '运行'}`}
          onClick={() => onChange(offset + limit, limit)}
        >
          下一页
        </Button>
      </Space>
    </div>
  );
}
