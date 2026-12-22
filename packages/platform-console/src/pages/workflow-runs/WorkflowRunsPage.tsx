import { optionalInternalIdRule } from '../../shared/utils/internalId';
import { DateTimeRangeInput, chronologicalRange, type DateTimeRange } from '../../shared/design/DateTimeRangeInput';
import { formatDateRange, formatDateTime } from '../../shared/utils/dateTime';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { Alert, Button, Card, Descriptions, Form, Input, Select, Space, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import dayjs from 'dayjs';
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { useLocation } from 'react-router-dom';

import type {
  WorkflowInstanceStatus,
  WorkflowNodeRun,
  WorkflowRun,
  WorkflowRunRuntime
} from '../../entities/workflow/types';
import { useAuth } from '../../features/auth/AuthProvider';
import { hasAllDataScopes } from '../../features/permissions/dataScopeUtils';
import { usePermission } from '../../features/permissions/usePermission';
import { nodeStatusLabel } from '../../features/workflow-runtime/workflowRuntimePresentation';
import { WorkflowStartButton } from '../../features/workflow-start/WorkflowStartButton';
import { WorkflowRunListActions } from '../../features/workflow-lists/WorkflowRunListActions';
import { readWorkflowListOption, readWorkflowListPage, useWorkflowListLocation } from '../../features/workflow-lists/workflowListQuery';
import {
  dispatchWorkflowRun,
  getWorkflowRun,
  getWorkflowRunRuntime,
  listWorkflowRuns
} from '../../shared/api/workflowRunApi';
import type { ListWorkflowRunsQuery } from '../../shared/api/workflowRunApi';
import { useWorkflowTemplateOptions } from '../../features/workflow-lists/useWorkflowTemplateOptions';
import { resourceSelectMenu } from '../../shared/ui/resourceSelectMenu';
import type { PageResult } from '../../shared/api/pageTypes';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';

type RunFilters = {
  runId?: string;
  flowCode?: string;
  status?: WorkflowInstanceStatus;
  createdRange?: DateTimeRange;
};

type RunSearchCriteria = Omit<ListWorkflowRunsQuery, 'pageNo' | 'pageSize'> & {
  runId?: string;
};


type WorkflowRunRow = WorkflowRun & {
  id: string;
};

type WorkflowNodeRunRow = WorkflowNodeRun & {
  id: string;
};

type RuntimePanel = { runId: string } & (
  | { status: 'loading' | 'error' }
  | { status: 'ready'; runtime: WorkflowRunRuntime }
);


const emptyPage: PageResult<WorkflowRun> = {
  items: [],
  total: 0,
  pageNo: 1,
  pageSize: 20,
  totalPages: 0,
  hasNext: false
};

const runStatusLabels: Record<WorkflowInstanceStatus, string> = {
  ACTIVE: '运行中',
  COMPLETED: '已完成',
  CANCELLED: '已取消'
};

const runStatusTones: Record<WorkflowInstanceStatus, 'success' | 'processing' | 'default'> = {
  ACTIVE: 'processing',
  COMPLETED: 'success',
  CANCELLED: 'default'
};

export function WorkflowRunsPage() {
  const { me, rolesSet, sessionVersion } = useAuth();
  const allRuns = hasAllDataScopes(['workflow:run'], me?.dataScopes ?? [], rolesSet);
  const canRead = usePermission(['workflow:run:runtime-read']) && allRuns;
  const byId = usePermission(['workflow:run:read']) && allRuns;
  const templates = usePermission(['workflow:template:edit'])
    && hasAllDataScopes(['workflow:template'], me?.dataScopes ?? [], rolesSet);
  if (!canRead) return (
    <ConsolePageHeader
      title="运行记录"
      primaryAction={<WorkflowStartButton />}
      status={<Alert type="info" showIcon message="当前账号没有查看运行列表的权限" />}
    />
  );
  return <RunDirectory key={[sessionVersion, byId, templates].join(':')} byId={byId} withTemplates={templates} />;
}

function RunDirectory({ byId, withTemplates }: { byId: boolean; withTemplates: boolean }) {
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const location = useLocation();
  const searchParams = new URLSearchParams(location.search);
  const [form] = Form.useForm<RunFilters>();
  const exactRun = Boolean(Form.useWatch('runId', form)?.trim());
  const templates = useWorkflowTemplateOptions(withTemplates);
  const [filters, setFilters] = useState<RunSearchCriteria>(() => ({
    runId: byId ? searchParams.get('runId')?.trim() || undefined : undefined,
    flowCode: searchParams.get('flowCode')?.trim() || undefined,
    status: readWorkflowListOption(searchParams, 'status', ['ACTIVE', 'COMPLETED', 'CANCELLED'] as const),
    createdFrom: readDateFilter(searchParams.get('createdFrom')),
    createdTo: readDateFilter(searchParams.get('createdTo'))
  }));
  const [page, setPage] = useState<PageResult<WorkflowRun>>(emptyPage);
  const [runsLoading, setRunsLoading] = useState(false);
  const [listError, setListError] = useState<string>();
  const currentRunId = useRef<string>();
  const [runtimePanel, setRuntimePanel] = useState<RuntimePanel>();
  const [dispatchingRunIds, setDispatchingRunIds] = useState<ReadonlySet<string>>(() => new Set());
  const runtime = runtimePanel?.status === 'ready' ? runtimePanel.runtime : undefined;
  const pagination = usePaginationState(readWorkflowListPage(searchParams));
  const returnTo = useWorkflowListLocation('/platform/workflow-runs', filters, pagination.pageQuery);

  const loadRuns = useCallback(async () => {
    const isCurrent = requests.begin('loadRuns');
    setRunsLoading(true);
    setListError(undefined);
    try {
      if (filters.runId) {
        const run = await getWorkflowRun(filters.runId);
      if (!isCurrent()) return;
        setPage({
          items: [run],
          total: 1,
          pageNo: 1,
          pageSize: pagination.pageQuery.pageSize,
          totalPages: 1,
          hasNext: false
        });
        return;
      }
      const response = await listWorkflowRuns({
        ...pagination.pageQuery,
        flowCode: filters.flowCode,
        status: filters.status,
        createdFrom: filters.createdFrom,
        createdTo: filters.createdTo
      });
      if (!isCurrent()) return;
      setPage(response);
    } catch {
      if (!isCurrent()) return;
      setPage({
        ...emptyPage,
        pageNo: pagination.pageQuery.pageNo,
        pageSize: pagination.pageQuery.pageSize
      });
      setListError('工作流运行列表加载失败');
    } finally {
      if (isCurrent()) {
      setRunsLoading(false);

      }
    }
  }, [requests, filters, pagination.pageQuery]);

  const latestRunsLoader = useRef(loadRuns);
  useLayoutEffect(() => {
    latestRunsLoader.current = loadRuns;
  }, [loadRuns]);

  useEffect(() => {
    void loadRuns();
  }, [loadRuns]);

  async function openRuntime(runId: string) {
    const isCurrent = requests.begin('openRuntime');
    currentRunId.current = runId;
    setRuntimePanel({ runId, status: 'loading' });
    try {
      const runtime = await getWorkflowRunRuntime(runId);
      if (isCurrent()) setRuntimePanel({ runId, status: 'ready', runtime });
    } catch {
      if (isCurrent()) setRuntimePanel({ runId, status: 'error' });
    }
  }

  function closeRuntime() {
    requests.invalidate('openRuntime');
    currentRunId.current = undefined;
    setRuntimePanel(undefined);
  }

  async function handleDispatch(runId: string, idempotencyKey: string) {
    if (page.items.find((run) => run.runId === runId)?.status !== 'ACTIVE') return;
    const isCurrent = requests.begin(`dispatch:${runId}`);
    setDispatchingRunIds((previous) => new Set(previous).add(runId));
    try {
      await dispatchWorkflowRun(runId, idempotencyKey);
      if (!isCurrent()) return;
      message.success('工作流已提交重新调度');
      await latestRunsLoader.current();
      if (isCurrent() && currentRunId.current === runId) {
        await openRuntime(runId);
      }
    } finally {
      if (isCurrent()) {
        setDispatchingRunIds((previous) => {
          const next = new Set(previous);
          next.delete(runId);
          return next;
        });
      }
    }
  }

  function handleSearch(values: RunFilters) {
    setFilters(normalizeFilters(values));
    pagination.setPage(1);
  }

  function handleReset() {
    form.resetFields();
    form.setFieldsValue({ runId: '', flowCode: undefined, status: undefined, createdRange: undefined });
    setFilters({});
    pagination.setPage(1);
  }

  const runColumns: ColumnsType<WorkflowRunRow> = [
    {
      title: '运行 ID',
      dataIndex: 'runId',
      width: 190,
      fixed: 'left',
      ellipsis: true
    },
    {
      title: '模板',
      key: 'flow',
      width: 260,
      render: (_, run) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{templates.names.get(run.flowCode) || run.flowCode}</Typography.Text>
          <Typography.Text type="secondary">{run.flowCode} · v{run.flowVersion}</Typography.Text>
        </Space>
      )
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 120,
      render: (status: WorkflowInstanceStatus) => (
        <StatusTag tone={runStatusTones[status]}>{runStatusLabels[status]}</StatusTag>
      )
    },
    {
      title: '开始时间',
      dataIndex: 'startedAt',
      width: 190,
      render: (value?: string) => formatDateTime(value)
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 190,
      render: (value?: string) => formatDateTime(value)
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 180,
      render: (_, run) => (
        <WorkflowRunListActions
          run={run}
          returnTo={returnTo}
          busy={dispatchingRunIds.has(run.runId) || (runtimePanel?.runId === run.runId && runtimePanel.status === 'loading')}
          onOpenFacts={() => openRuntime(run.runId)}
          onDispatch={idempotencyKey => handleDispatch(run.runId, idempotencyKey)}
        />
      )
    }
  ];

  const nodeColumns: ColumnsType<WorkflowNodeRunRow> = [
    {
      title: '节点',
      key: 'node',
      width: 220,
      render: (_, nodeRun) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{nodeRun.nodeKey}</Typography.Text>
          <Typography.Text type="secondary">{nodeRun.nodeType}</Typography.Text>
        </Space>
      )
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 160,
      render: (status: WorkflowNodeRun['status']) => (
        <StatusTag tone={nodeRunStatusTone(status)}>{nodeStatusLabel(status) ?? status}</StatusTag>
      )
    },
    {
      title: '选中端口',
      dataIndex: 'selectedPorts',
      width: 180,
      render: (ports: string[]) => ports.length ? ports.join(' / ') : '-'
    },
    {
      title: '迭代范围',
      key: 'iterationPath',
      width: 220,
      render: (_, nodeRun) => (
        <Space direction="vertical" size={2}>
          <Typography.Text code>{nodeRun.iterationPath}</Typography.Text>
          <Typography.Text type="secondary">迭代序号 {nodeRun.iterationNo}</Typography.Text>
        </Space>
      )
    },
    {
      title: '就绪时间',
      dataIndex: 'readyAt',
      width: 190,
      render: (value?: string) => formatDateTime(value)
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 190,
      render: (value?: string) => formatDateTime(value)
    }
  ];

  const toolbar = (
    <FilterPanel applied={filters.runId ? { '运行 ID': filters.runId } : {
      工作流模板: filters.flowCode && (templates.names.get(filters.flowCode) ?? filters.flowCode),
      状态: filters.status && runStatusLabels[filters.status],
      创建时间: formatDateRange(filters.createdFrom, filters.createdTo)
    }} onClear={handleReset}>
      <Form<RunFilters>
      scrollToFirstError={{ focus: true }} form={form}
      layout="inline"
      onFinish={handleSearch}
      initialValues={{
        ...filters,
        createdRange: filters.createdFrom || filters.createdTo
          ? [filters.createdFrom ? dayjs(filters.createdFrom) : null, filters.createdTo ? dayjs(filters.createdTo) : null]
          : undefined
      }}
    >
      {byId && <Form.Item name="runId" label="运行 ID" rules={[optionalInternalIdRule('运行 ID')]}
        extra={exactRun ? '仅按运行 ID 查询，清空后可组合筛选。' : undefined}>
        <Input
          allowClear
          placeholder="输入工作流运行 ID"
          style={{ width: 220 }}
        />
      </Form.Item>}
      <Form.Item name="flowCode" label="工作流模板">
        {withTemplates ? <Select
          disabled={exactRun} allowClear
          showSearch
          optionFilterProp="label"
          placeholder="选择工作流模板"
          {...resourceSelectMenu({
            resourceName: '工作流模板', emptyText: '暂无匹配的工作流模板',
            loading: templates.loading, hasSelectable: templates.names.size > 0,
            retry: templates.retry, loadMore: templates.loadMore, loadMoreLabel: '加载更多工作流模板'
          })}
          style={{ width: 260 }}
          options={Array.from(templates.names, ([value, name]) => ({ value, label: `${name} · ${value}` }))}
        /> : <Input placeholder="输入流程编码" disabled={exactRun} allowClear />}
      </Form.Item>
      <Form.Item name="status" label="状态">
        <Select
          disabled={exactRun} allowClear
          placeholder="全部状态"
          style={{ width: 140 }}
          options={Object.entries(runStatusLabels).map(([value, label]) => ({ value, label }))}
        />
      </Form.Item>
      <Form.Item name="createdRange" label="创建时间" rules={exactRun ? [] : [chronologicalRange]}>
        <DateTimeRangeInput disabled={exactRun} label="创建时间" labelled placeholder={['创建开始', '创建结束']} />
      </Form.Item>
      <Space wrap>
        <Button type="primary" htmlType="submit" icon={<SearchOutlined />}>查询</Button>
        <Button onClick={handleReset}>重置</Button>
        <Button icon={<ReloadOutlined />} onClick={() => void loadRuns()}>
          刷新
        </Button>
      </Space>
    </Form></FilterPanel>
  );

  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader title="运行记录" primaryAction={<WorkflowStartButton onAccepted={() => void latestRunsLoader.current()} />} />
      {templates.retry && <Alert type="warning" showIcon message="工作流模板选项加载失败"
        description="重试只会读取加载失败的模板，不会重置查询条件。"
        action={<Button loading={templates.loading} onClick={templates.retry}>重试加载工作流模板</Button>} />}
      <DataTableShell ariaLabel="工作流运行列表"
        recordLayout={{ title: 'flow', status: 'status', fields: ['runId', 'startedAt'] }}
         error={listError} onRetry={() => void loadRuns()} toolbar={toolbar}
        hasActiveFilters={Object.values(filters).some(Boolean)} onClearFilters={handleReset}
        columns={runColumns}
        dataSource={page.items.map((run) => ({ ...run, id: run.runId }))}
        loading={runsLoading}
        pagination={{
          pageNo: page.pageNo,
          pageSize: page.pageSize,
          total: page.total,
          onChange: pagination.onTablePageChange
        }}
        scrollX={1130}
      />

      {runtimePanel && (
        <Card
          title={`运行事实 · ${runtimePanel.runId}`}
          aria-busy={runtimePanel.status === 'loading'}
          extra={<Button type="text" onClick={closeRuntime}>收起</Button>}
        >
          {runtimePanel.status === 'loading' && <Typography.Text role="status">正在加载运行事实…</Typography.Text>}
          {runtimePanel.status === 'error' && (
            <Alert
              type="error"
              showIcon
              message="工作流运行态加载失败"
              description="请确认当前账号具备运行态查看权限。"
              action={<Button onClick={() => void openRuntime(runtimePanel.runId)}>重试</Button>}
            />
          )}
          {runtime && (
            <Space direction="vertical" size={16} style={{ width: '100%' }}>
              <Descriptions bordered size="small" column={{ xs: 1, sm: 2, lg: 3 }} styles={{ content: { overflowWrap: 'anywhere' } }}>
                <Descriptions.Item label="流程编码">{runtime.run.flowCode}</Descriptions.Item>
                <Descriptions.Item label="版本">{`v${runtime.run.flowVersion}`}</Descriptions.Item>
                <Descriptions.Item label="状态">{runStatusLabels[runtime.run.status]}</Descriptions.Item>
              </Descriptions>
              <Space size={8} wrap>
                {Object.entries(runtime.summary.nodeRunStatusCounts).map(([status, count]) => (
                  <Tag key={status}>{nodeStatusLabel(status as WorkflowNodeRun['status']) ?? status} {count}</Tag>
                ))}
                {runtime.summary.hasReadyNode && <Tag color="blue">有节点等待处理</Tag>}
                {runtime.summary.hasWaitingNode && <Tag color="orange">存在等待节点</Tag>}
                {runtime.summary.hasRetryScheduledNode && <Tag color="red">存在重试调度</Tag>}
              </Space>
            </Space>
          )}
        </Card>
      )}

      {runtime && (
        <>
          <DataTableShell
            recordLayout={{ title: 'node', status: 'status', fields: ['readyAt', 'updatedAt'] }}
            title="节点运行"
            columns={nodeColumns}
            dataSource={runtime.nodeRuns.map((nodeRun) => ({ ...nodeRun, id: nodeRun.nodeRunId }))}
            pagination={undefined}
            scrollX={960}
          />
          <Card title="运行事件">
            <Space direction="vertical" size={8}>
              {runtime.events.length === 0 ? (
                <Typography.Text type="secondary">暂无事件</Typography.Text>
              ) : runtime.events.map((event) => (
                <Typography.Text key={event.sequence}>
                  #{event.sequence} {event.eventType} {formatDateTime(event.occurredAt)}
                </Typography.Text>
              ))}
            </Space>
          </Card>
        </>
      )}
    </Space>
  )}</>;
}

function normalizeFilters(values: RunFilters): RunSearchCriteria {
  const filters: RunSearchCriteria = {};
  const runId = normalize(values.runId);
  if (runId) {
    return { runId };
  }
  const flowCode = normalize(values.flowCode);
  if (flowCode) {
    filters.flowCode = flowCode;
  }
  if (values.status) {
    filters.status = values.status;
  }
  const [createdFrom, createdTo] = values.createdRange ?? [];
  if (createdFrom) {
    filters.createdFrom = createdFrom.toISOString();
  }
  if (createdTo) {
    filters.createdTo = createdTo.toISOString();
  }
  return filters;
}

function readDateFilter(value: string | null) {
  return value && !Number.isNaN(Date.parse(value)) ? new Date(value).toISOString() : undefined;
}

function normalize(value?: string) {
  const normalizedValue = value?.trim();
  return normalizedValue || undefined;
}

function nodeRunStatusTone(status: WorkflowNodeRun['status']) {
  if (status === 'SUCCEEDED') {
    return 'success' as const;
  }
  if (status === 'READY' || status === 'RUNNING') {
    return 'processing' as const;
  }
  if (status === 'WAITING_SIGNAL' || status === 'WAITING_APPROVAL' || status === 'RETRY_SCHEDULED') {
    return 'warning' as const;
  }
  if (status === 'FAILED' || status === 'RECONCILIATION_REQUIRED') {
    return 'error' as const;
  }
  return 'default' as const;
}
