import { ReloadOutlined } from '@ant-design/icons';
import { Button, Empty, Space, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { ReactNode } from 'react';
import { useCallback, useEffect, useRef, useState } from 'react';
import type {
  FileParseDebugRun,
  FileParseDebugSide
} from '../../../entities/file-parsing/debugTypes';
import { listFileParseDebugRuns } from '../../../shared/api/fileParsingApi';
import { useDrawerFocusReturn } from '../../../shared/hooks/useDrawerFocusReturn';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { formatDateTime } from '../../../shared/utils/dateTime';
import {
  GoldenListPagination,
  GoldenStateTag,
  goldenModeLabel
} from './GoldenManagementPresentation';
import { GoldenRunDetailDrawer } from './GoldenRunDetailDrawer';
import { useGoldenQuery } from './useGoldenQuery';

export type GoldenDiagnosticSelection = {
  runId: string;
  runCaseId: string;
  side: FileParseDebugSide;
};
export type GoldenDiagnosticRenderer = (
  selection: GoldenDiagnosticSelection,
  controls: { onForbidden?: () => void }
) => ReactNode;
export type GoldenRunsProps = {
  runId?: string;
  submittedRunId?: string;
  onSelectRun: (id: string | undefined) => void;
  canExecute: boolean;
  onForbidden?: () => void;
  renderDiagnostics?: GoldenDiagnosticRenderer;
  onOpenResult?: (selection: GoldenDiagnosticSelection) => void;
};
export function GoldenRuns(props: GoldenRunsProps) {
  const { runId, submittedRunId, onSelectRun, onForbidden } = props;
  const [pagination, setPagination] = useState({ offset: 0, limit: 20 });
  const { offset, limit } = pagination;
  const load = useCallback(
    (signal: AbortSignal) => listFileParseDebugRuns({ offset, limit }, signal),
    [offset, limit]
  );
  const query = useGoldenQuery(`runs:${offset}:${limit}`, load, onForbidden);
  // Closing suspends reads while retaining the original uncertain resume command key.
  const lastRunId = useRef(runId);
  if (runId) lastRunId.current = runId;
  const { reload } = query;
  const showNewest = useCallback(() => {
    setPagination(current => ({ ...current, offset: 0 }));
    reload();
  }, [reload]);
  const lastSubmission = useRef(submittedRunId);
  useEffect(() => {
    if (submittedRunId && lastSubmission.current !== submittedRunId) {
      lastSubmission.current = submittedRunId;
      showNewest();
    }
  }, [submittedRunId, showNewest]);

  // Details can open from the workspace or switch to a new run after resuming.
  const buttons = useRef(new Map<string, HTMLButtonElement>());
  const refreshButton = useRef<HTMLButtonElement>(null);
  const returnTarget = useCallback(() => buttons.current.get(lastRunId.current ?? '') ?? refreshButton.current, []);
  const { captureOpener, returnFocusTo } = useDrawerFocusReturn(Boolean(runId), returnTarget);
  const closeDetail = () => {
    const target = returnTarget();
    if (target) captureOpener(target);
    onSelectRun(undefined);
  };
  const columns: ColumnsType<FileParseDebugRun> = [
    { title: '运行编号', dataIndex: 'runId', width: 190 },
    { title: '模式', dataIndex: 'mode', width: 110, render: goldenModeLabel },
    {
      title: '状态',
      dataIndex: 'state',
      width: 140,
      render: (state) => <GoldenStateTag state={state} />
    },
    { title: '样本数', dataIndex: 'caseCount', width: 90 },
    {
      title: '评估结果', key: 'result',
      width: 270,
      render: (_, run) => (
        <Typography.Text>
          通过 {run.passCount} / 差异 {run.failCount} / 异常 {run.errorCount} /
          取消 {run.cancelledCount}
        </Typography.Text>
      )
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 180,
      render: formatDateTime
    },
    {
      title: '完成时间',
      dataIndex: 'completedAt',
      width: 180,
      render: formatDateTime
    },
    {
      title: '操作', key: 'actions',
      width: 90,
      fixed: 'right',
      render: (_, run) => (
        <Button
          type="link"
          size="small"
          aria-label={`查看运行 ${run.runId}`}
          ref={(button) => {
            if (button) buttons.current.set(run.runId, button);
            else buttons.current.delete(run.runId);
          }}
          onClick={() => onSelectRun(run.runId)}
        >
          查看
        </Button>
      )
    }
  ];
  return (
    <Space direction="vertical" size={16} className="golden-management-stack">
      <DataTableShell
        recordLayout={{ title: 'runId', showTitleLabel: true, status: 'state', fields: ['mode', 'caseCount', 'result'] }}
        title="运行记录"
        ariaLabel="Golden 运行记录"
        columns={columns}
        dataSource={(query.data ?? []).map((run) => ({
          ...run,
          id: run.runId
        }))}
        toolbar={
          <Button
            icon={<ReloadOutlined />}
            ref={refreshButton}
            aria-label="刷新运行列表"
            onClick={query.reload}
            loading={query.loading}
          >
            刷新
          </Button>
        }
        loading={query.loading}
        error={query.error}
        onRetry={query.reload}
        emptyText={<Empty description="本页没有可见运行" />}
      />
      <GoldenListPagination
        label="运行记录"
        offset={offset}
        limit={limit}
        count={query.data?.length ?? 0}
        loading={query.loading}
        onChange={(nextOffset, nextLimit) =>
          setPagination({ offset: nextOffset, limit: nextLimit })
        }
      />
      {lastRunId.current && (
        <GoldenRunDetailDrawer
          key={lastRunId.current}
          {...props}
          returnFocusTo={returnFocusTo}
          onCancelled={reload}
          onSelectRun={(id) => {
            showNewest();
            onSelectRun(id);
          }}
          runId={lastRunId.current}
          open={Boolean(runId)}
          onClose={closeDetail}
        />
      )}
    </Space>
  );
}
