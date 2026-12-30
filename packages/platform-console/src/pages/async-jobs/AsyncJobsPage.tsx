import { DetailText } from '../../shared/design/DetailText';
import { DateTimeRangeInput, chronologicalRange, type DateTimeRange } from '../../shared/design/DateTimeRangeInput';
import { formatDateRange, formatDateTime } from '../../shared/utils/dateTime';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { usePageRequest } from '../../shared/hooks/usePageRequest';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { usePageFeedback } from '../../shared/design/usePageFeedback';

import { EyeOutlined, ReloadOutlined, SearchOutlined, StopOutlined, SyncOutlined } from '@ant-design/icons';
import { Alert, Button, Descriptions, Form, Input, Progress, Select, Space, Tooltip, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import type { AsyncJobRecord, AsyncJobSummary, AsyncJobStatus } from '../../entities/async-job/types';
import { AsyncJobResultSummary } from '../../features/async-jobs/AsyncJobResultSummary';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import {
  cancelAsyncJob,
  getAsyncJob,
  listAsyncJobs,
  retryAsyncJob
} from '../../shared/api/asyncJobApi';
import { ApiError } from '../../shared/api/httpClient';
import type { ListAsyncJobsQuery } from '../../shared/api/asyncJobApi';
import { executionScopeLabels } from '../../shared/constants/status';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import type { ExecutionScope } from '../../shared/types/executionScope';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { isInternalId } from '../../shared/utils/internalId';

type AsyncJobFilters = {
  jobType?: string;
  bizType?: string;
  bizId?: string;
  status?: AsyncJobStatus;
  createdRange?: DateTimeRange;
};

type JobAction = {
  type: 'retry' | 'cancel' | 'detail';
  jobId: string;
};


const attemptLimitHelp = '每轮包含首次执行与失败重试。正常等待后的调度会开始新一轮，累计执行次数可以超过单轮上限。';
const readOnlyLabels: Record<NonNullable<AsyncJobSummary['readOnlyReason']>, string> = {
  PLATFORM: '平台任务只读',
  DEDICATED: '由所属模块管理',
  PERMISSION: '仅有查看权限',
  CANCELLATION_REQUESTED: '已申请取消',
  FINISHED: '任务已结束'
};

type CancellationReceipt = Pick<AsyncJobRecord, 'status' | 'cancellationRequestedAt' | 'versionNo'>;

const statusLabels: Record<AsyncJobStatus, string> = {
  PENDING: '待执行',
  RUNNING: '运行中',
  WAITING_RETRY: '等待重试',
  WAITING_INPUT: '等待输入',
  WAITING_CALLBACK: '等待回调',
  SUCCEEDED: '成功',
  FAILED: '失败',
  CANCELLED: '已取消',
  TIMEOUT: '超时'
};

export function AsyncJobsPage() {
  const retryJobLock = useSubmissionLock();
  useOverlayFocusRestore(retryJobLock.pending);
  const confirmAction = useConfirmAction();
  const cancelJobLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const [form] = Form.useForm<AsyncJobFilters>();
  const [filters, setFilters] = useState<Omit<ListAsyncJobsQuery, 'pageNo' | 'pageSize'>>({});
  const [selectedJob, setSelectedJob] = useState<AsyncJobRecord | null>(null);
  const [receipts, setReceipts] = useState<ReadonlyMap<string, CancellationReceipt>>(new Map());
  const [action, setAction] = useState<JobAction | null>(null);
  const [detailError, setDetailError] = useState<string>();
  const [searchParams, setSearchParams] = useSearchParams();
  const linkedJobId = searchParams.get('jobId');
  const pagination = usePaginationState();

  const query = useMemo(() => ({ ...pagination.pageQuery, ...filters }), [pagination.pageQuery, filters]);
  const { page, loading, error: listError, reload: loadJobs } = usePageRequest(
    true, listAsyncJobs, query, '任务列表加载失败', pagination.setPage
  );

  // Changing pages clears the rows, but must keep the active jump field mounted.
  const [lastCount, setLastCount] = useState({ filters, total: 0 });
  useEffect(() => {
    if (!loading && !listError) setLastCount({ filters, total: page.total });
  }, [filters, loading, listError, page.total]);

  // Keep an accepted cancellation visible until the list catches up with its version.
  useEffect(() => {
    setReceipts(previous => {
      if (!previous.size) return previous;
      const next = new Map(previous);
      for (const job of page.items) {
        const receipt = previous.get(job.jobId);
        if (receipt && BigInt(job.versionNo) >= BigInt(receipt.versionNo)) next.delete(job.jobId);
      }
      return next.size === previous.size ? previous : next;
    });
  }, [page.items]);

  const items = page.items.map(job => {
    const receipt = receipts.get(job.jobId);
    return receipt && BigInt(receipt.versionNo) > BigInt(job.versionNo)
      ? { ...job, ...receipt, canCancel: false, canRetry: false }
      : job;
  });

  function handleSearch(values: AsyncJobFilters) {
    setFilters(normalizeFilters(values));
    pagination.setPage(1);
  }

  function handleReset() {
    form.resetFields();
    setFilters({});
    pagination.setPage(1);
  }

  const openDetail = useCallback(async (jobId: string) => {
    const isCurrent = requests.begin('openDetail');
    setDetailError(undefined);
    setSelectedJob(null);
    setAction({ type: 'detail', jobId });
    try {
      const response = await getAsyncJob(jobId);
      if (!isCurrent()) return;
      setSelectedJob(response);
    } catch {
      if (!isCurrent()) return;
      setDetailError('任务详情加载失败，请确认任务存在且当前账号有权查看');
    } finally {
      if (isCurrent()) {
        setAction(null);
      }
    }
  }, [requests]);

  useEffect(() => {
    requests.invalidate('openDetail');
    setSelectedJob(null);
    setAction(null);
    setDetailError(undefined);
    if (linkedJobId === null) return;
    if (!isInternalId(linkedJobId)) {
      setDetailError('任务链接中的 ID 无效');
      return;
    }
    void openDetail(linkedJobId);
  }, [linkedJobId, openDetail, requests]);

  function closeDetail() {
    requests.invalidate('openDetail');
    setSelectedJob(null);
    setAction(null);
    if (linkedJobId !== null) {
      const nextParams = new URLSearchParams(searchParams);
      nextParams.delete('jobId');
      setSearchParams(nextParams, { replace: true });
    }
  }

  async function retryJob(record: AsyncJobSummary) {
    return retryJobLock.run(async () => {
    setAction({ type: 'retry', jobId: record.jobId });
    try {
      await retryAsyncJob(record.jobId);
      message.success('已提交重试');
      await loadJobs();
    } catch {
      message.error('任务重试失败');
    } finally {
      setAction(null);
    }

    });
  }

  function waitingForStop(job: Pick<AsyncJobRecord, 'jobId' | 'status' | 'cancellationRequestedAt'>) {
    return job.status === 'RUNNING' && Boolean(job.cancellationRequestedAt || receipts.get(job.jobId)?.status === 'RUNNING');
  }

  async function cancelJob(record: AsyncJobSummary) {
    if (waitingForStop(record)) return;
    return cancelJobLock.run(async () => {
      await confirmAction({
        title: `确认取消任务 ${record.jobId}？`, content: '取消将请求终止此任务，已经完成的处理不会撤销。',
        okText: '确认取消', cancelText: '保留任务', danger: true,
        canRetry: error => !(error instanceof ApiError && error.status === 409),
        getErrorMessage: error => error instanceof ApiError && error.status === 409
          ? '任务状态已变化，请返回列表核对。' : '取消未获确认，请核对任务状态。',
        onConfirm: async () => {
          const current = requests.begin('cancel');
          setAction({ type: 'cancel', jobId: record.jobId });
          try {
            const receipt = await cancelAsyncJob(record.jobId);
            if (!current()) return;
            if (receipt.jobId !== record.jobId) throw new Error('任务响应与当前任务不一致');
            setReceipts(previous => new Map(previous).set(record.jobId, {
              status: receipt.status,
              cancellationRequestedAt: receipt.cancellationRequestedAt,
              versionNo: receipt.versionNo
            }));
            if (receipt.status === 'RUNNING') {
              message.success('已申请取消，等待任务停止');
            } else if (receipt.status === 'CANCELLED') {
              message.success('已取消任务');
            } else {
              message.info(`任务当前状态为${statusLabels[receipt.status]}，请核对结果。`);
            }
            await loadJobs();
          } catch (error) {
            if (!current()) return;
            if (error instanceof ApiError && error.status === 409) await loadJobs();
            throw error;
          } finally { if (current()) setAction(null); }
        }
      });
    });
  }

  const columns: ColumnsType<AsyncJobSummary> = [
    {
      title: '任务 ID',
      dataIndex: 'jobId',
      width: 190,
      fixed: 'left',
      ellipsis: true
    },
    {
      title: '任务类型',
      dataIndex: 'jobType',
      width: 220,
      ellipsis: true
    },
    {
      title: '执行范围',
      dataIndex: 'executionScope',
      width: 120,
      render: (scope: ExecutionScope) => executionScopeLabels[scope]
    },
    {
      title: '业务引用',
      key: 'bizRef',
      width: 260,
      render: (_, record) => formatBizRef(record)
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 120,
      render: (status: AsyncJobStatus, job) => (
        <StatusTag tone={waitingForStop(job) ? 'warning' : statusTone(status)}>{waitingForStop(job) ? '等待停止' : statusLabels[status]}</StatusTag>
      )
    },
    {
      title: '进度',
      key: 'progress',
      width: 180,
      render: (_, record) => (
        <Space direction="vertical" size={2} style={{ width: '100%' }}>
          <Progress aria-label={`任务 ${record.jobId} 执行进度`} percent={record.progressPercent} size="small" />
          {record.progressDescription ? (
            <Typography.Text type="secondary">{record.progressDescription}</Typography.Text>
          ) : null}
        </Space>
      )
    },
    {
      title: '执行次数',
      key: 'attempts',
      width: 150,
      render: (_, record) => <Tooltip title={attemptLimitHelp}>
        <Space direction="vertical" size={0}>
          <span>累计 {record.attempts} 次</span>
          <Typography.Text type="secondary">单轮上限 {record.maxAttempts} 次</Typography.Text>
        </Space>
      </Tooltip>
    },
    {
      title: '最后错误',
      dataIndex: 'lastError',
      width: 220,
      ellipsis: true,
      render: (value?: string) => value || '-'
    },
    {
      title: '下次执行',
      dataIndex: 'nextRunAt',
      width: 170,
      render: formatDateTime
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 170,
      render: formatDateTime
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 190,
      render: (_, record) => (
        <Space>
          <Button
            type="link"
            size="small"
            icon={<EyeOutlined />}
            aria-label="查看"
            data-testid={`view-job-${record.jobId}`}
            loading={action?.type === 'detail' && action.jobId === record.jobId}
            onClick={() => void openDetail(record.jobId)}
          >
            查看
          </Button>
          {record.readOnlyReason && record.readOnlyReason !== 'FINISHED' && !waitingForStop(record) && (
            <Typography.Text type="secondary">{readOnlyLabels[record.readOnlyReason]}</Typography.Text>
          )}
          {record.canRetry ? (
            <PermissionGate permissions={['async-task:job:retry']}>
              <Button
                type="link"
                size="small"
                icon={<SyncOutlined />}
                aria-label="重试"
                loading={action?.type === 'retry' && action.jobId === record.jobId}
                onClick={() => void retryJob(record)}
              >
                重试
              </Button>
            </PermissionGate>
          ) : null}
          {record.canCancel && !waitingForStop(record) ? (
            <PermissionGate permissions={['async-task:job:cancel']}>
              <Button
                danger
                type="link"
                size="small"
                icon={<StopOutlined />}
                aria-label="取消"
                loading={action?.type === 'cancel' && action.jobId === record.jobId}
                onClick={() => void cancelJob(record)}
              >
                取消
              </Button>
            </PermissionGate>
          ) : null}
        </Space>
      )
    }
  ];

  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader
        title="异步任务"
        description="查看执行状态、失败原因和步骤记录。符合重试条件的任务可手动重试。"
        primaryAction={<Button icon={<ReloadOutlined aria-hidden="true" />} onClick={() => void loadJobs()}>刷新</Button>}
      />
      {linkedJobId && action?.type === 'detail' ? <Alert type="info" showIcon message="正在加载任务详情" /> : null}
      {detailError ? <Alert type="error" showIcon message={detailError}
        action={linkedJobId && isInternalId(linkedJobId)
          ? <Button loading={action?.type === 'detail'} onClick={() => void openDetail(linkedJobId)}>重试详情</Button>
          : undefined} /> : null}

      <FilterPanel applied={{
        任务类型: filters.jobType, 业务类型: filters.bizType, '业务 ID': filters.bizId,
        状态: filters.status && statusLabels[filters.status],
        创建时间: formatDateRange(filters.createdFrom, filters.createdTo)
      }} onClear={handleReset}>
        <Form<AsyncJobFilters> scrollToFirstError={{ focus: true }} form={form} layout="inline" onFinish={handleSearch}>
        <Form.Item name="jobType">
          <Input aria-label="任务类型" allowClear placeholder="任务类型" style={{ width: 220 }} />
        </Form.Item>
        <Form.Item name="bizType">
          <Input aria-label="业务类型" allowClear placeholder="业务类型" style={{ width: 180 }} />
        </Form.Item>
        <Form.Item name="bizId">
          <Input aria-label="业务 ID" allowClear placeholder="业务 ID" style={{ width: 180 }} />
        </Form.Item>
        <Form.Item name="status">
          <Select
            allowClear
            aria-label="任务状态"
            placeholder="状态"
            style={{ width: 150 }}
            options={Object.entries(statusLabels).map(([value, label]) => ({ value, label }))}
          />
        </Form.Item>
        <div className="console-filter-range-actions">
          <Form.Item name="createdRange" rules={[chronologicalRange]}>
            <DateTimeRangeInput label="创建时间" placeholder={['创建开始', '创建结束']} />
          </Form.Item>
          <Form.Item>
            <Space wrap>
              <Button type="primary" htmlType="submit" icon={<SearchOutlined aria-hidden />}>查询</Button>
              <Button onClick={handleReset}>重置</Button>
            </Space>
          </Form.Item>
        </div>
      </Form></FilterPanel>
      <DataTableShell
        recordLayout={{
          title: 'jobType', status: 'status', fields: ['jobId', 'progress'],
          groups: [
            ['jobType', 'jobId'],
            ['bizRef', 'executionScope'],
            ['status', 'lastError'],
            ['progress', 'attempts'],
            ['updatedAt', 'nextRunAt']
          ]
        }}
        ariaLabel="异步任务"
        hasActiveFilters={Object.keys(filters).length > 0}
        onClearFilters={handleReset}
        error={listError}
        onRetry={() => void loadJobs()}
        columns={columns}
        dataSource={items}
        loading={loading}
        pagination={{
          pageNo: page.pageNo,
          pageSize: page.pageSize,
          total: loading && lastCount.filters === filters ? lastCount.total : page.total,
          onChange: pagination.onTablePageChange
        }}
        scrollX={1500}
      />

      <Drawer
        title="任务详情"
        open={Boolean(selectedJob)}
        width={736}
        onClose={closeDetail}
      >
        {selectedJob ? <AsyncJobDetail job={selectedJob} waitingForStop={waitingForStop(selectedJob)} /> : null}
      </Drawer>
    </Space>
  )}</>;
}

function AsyncJobDetail({ job, waitingForStop }: { job: AsyncJobRecord; waitingForStop: boolean }) {
  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Descriptions bordered size="small" column={{ xs: 1, sm: 2 }} styles={{ content: { overflowWrap: 'anywhere' } }}>
        <Descriptions.Item label="任务 ID">{job.jobId}</Descriptions.Item>
        <Descriptions.Item label="状态">{waitingForStop ? '已申请取消，等待任务停止' : statusLabels[job.status]}</Descriptions.Item>
        {job.cancellationRequestedAt && <Descriptions.Item label="申请取消时间">{formatDateTime(job.cancellationRequestedAt)}</Descriptions.Item>}
        <Descriptions.Item label="任务类型">{job.jobType}</Descriptions.Item>
        <Descriptions.Item label="触发方式">{job.triggerMode}</Descriptions.Item>
        <Descriptions.Item label="执行范围">{executionScopeLabels[job.executionScope]}</Descriptions.Item>
        <Descriptions.Item label="来源 App">{job.sourceAppId ?? '-'}</Descriptions.Item>
        <Descriptions.Item label="业务引用" span="filled">{formatBizRef(job)}</Descriptions.Item>
        <Descriptions.Item label="累计执行次数">{job.attempts} 次</Descriptions.Item>
        <Descriptions.Item label="本轮重试次数">{job.retryAttempts == null ? '未提供' : `${job.retryAttempts} 次`}</Descriptions.Item>
        <Descriptions.Item label="单轮尝试上限" span="filled"><Tooltip title={attemptLimitHelp}>{job.maxAttempts} 次</Tooltip></Descriptions.Item>
        <Descriptions.Item label="进度" span="filled">
          <Space wrap>{job.progressPercent}%{job.progressDescription && <Typography.Text>{job.progressDescription}</Typography.Text>}</Space>
        </Descriptions.Item>
        <Descriptions.Item label="最后错误" span="filled">{job.lastError || '-'}</Descriptions.Item>
        <Descriptions.Item label="创建时间">{formatDateTime(job.createdAt)}</Descriptions.Item>
        <Descriptions.Item label="更新时间">{formatDateTime(job.updatedAt)}</Descriptions.Item>
      </Descriptions>
      <AsyncJobResultSummary job={job} />
      <JsonBlock title="任务载荷" value={job.payload} />
      <JsonBlock title="执行结果" value={job.resultPayload} />
      <JsonBlock title="步骤记录" value={job.steps} />
    </Space>
  );
}

function JsonBlock({ title, value }: { title: string; value: unknown }) {
  return (
    <div>
      <Typography.Title level={3} className="console-section-heading">{title}</Typography.Title>
      {value === undefined || value === null
        ? <Typography.Text type="secondary">暂无{title}</Typography.Text>
        : <DetailText label={title} text={JSON.stringify(value, null, 2)} />}
    </div>
  );
}

function normalizeFilters(values: AsyncJobFilters): Omit<ListAsyncJobsQuery, 'pageNo' | 'pageSize'> {
  const [createdFrom, createdTo] = values.createdRange ?? [];
  return compactQuery({
    jobType: normalize(values.jobType),
    bizType: normalize(values.bizType),
    bizId: normalize(values.bizId),
    status: values.status,
    createdFrom: createdFrom?.toISOString(),
    createdTo: createdTo?.toISOString()
  });
}

function normalize(value?: string) {
  const trimmed = value?.trim();
  return trimmed || undefined;
}

function compactQuery<T extends Record<string, string | undefined>>(query: T) {
  return Object.fromEntries(Object.entries(query).filter(([, value]) => value !== undefined)) as T;
}

function formatBizRef(record: Pick<AsyncJobRecord, 'bizType' | 'bizId'>) {
  if (!record.bizType && !record.bizId) {
    return '-';
  }
  return `${record.bizType ?? '-'} / ${record.bizId ?? '-'}`;
}


function statusTone(status: AsyncJobStatus) {
  if (status === 'SUCCEEDED') {
    return 'success';
  }
  if (status === 'FAILED' || status === 'TIMEOUT' || status === 'CANCELLED') {
    return 'error';
  }
  if (status === 'RUNNING') {
    return 'processing';
  }
  if (status === 'WAITING_RETRY' || status === 'WAITING_INPUT' || status === 'WAITING_CALLBACK') {
    return 'warning';
  }
  return 'default';
}
