import { CopyButton } from '../../shared/design/CopyableText';
import { DateTimeRangeInput, chronologicalRange, type DateTimeRange } from '../../shared/design/DateTimeRangeInput';
import { formatDateRange, formatDateTime } from '../../shared/utils/dateTime';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { EyeOutlined, SearchOutlined } from '@ant-design/icons';
import { Button, Collapse, Descriptions, Form, Input, Space, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useState } from 'react';

import type { AuditLogRecord, AuditOutcome, AuditPayloadSensitivity } from '../../entities/audit/types';
import { listAuditLogs } from '../../shared/api/auditApi';
import type { ListAuditLogsQuery } from '../../shared/api/auditApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';


type AuditLogFilters = {
  action?: string;
  resourceType?: string;
  resourceId?: string;
  traceId?: string;
  occurredRange?: DateTimeRange;
};


const emptyPage: PageResult<AuditLogRecord> = {
  items: [],
  total: 0,
  pageNo: 1,
  pageSize: 20,
  totalPages: 0,
  hasNext: false
};

const outcomeLabels: Record<AuditOutcome, string> = {
  SUCCESS: '成功',
  FAILURE: '失败'
};

const payloadSensitivityLabels: Record<AuditPayloadSensitivity, string> = {
  PUBLIC: '公开',
  INTERNAL: '内部',
  SENSITIVE_MASKED: '敏感脱敏',
  SECRET_REF: '密钥引用'
};

const payloadPersistencePolicyLabels: Record<AuditLogRecord['payloadPersistencePolicy'], string> = {
  NONE: '不保存',
  SUMMARY_ONLY: '仅摘要',
  MASKED: '脱敏保存',
  FULL_INTERNAL: '内部完整保存'
};

export function AuditLogsPage() {
  const requests = useRequestEpoch();
  const [form] = Form.useForm<AuditLogFilters>();
  const [filters, setFilters] = useState<Omit<ListAuditLogsQuery, 'pageNo' | 'pageSize'>>({});
  const [page, setPage] = useState<PageResult<AuditLogRecord>>(emptyPage);
  const [loading, setLoading] = useState(true);
  const [listError, setListError] = useState<string>();
  const [selectedRecord, setSelectedRecord] = useState<AuditLogRecord | null>(null);
  const { pageQuery, setPage: setPageNo, onTablePageChange } = usePaginationState();

  const loadLogs = useCallback(async () => {
    const isCurrent = requests.begin('loadLogs');
    setLoading(true);
    setListError(undefined);
    try {
      const response = await listAuditLogs({
        ...pageQuery,
        ...filters
      });
      if (!isCurrent()) return;
      setPage(response);
    } catch {
      if (!isCurrent()) return;
      setPage({
        ...emptyPage,
        pageNo: pageQuery.pageNo,
        pageSize: pageQuery.pageSize
      });
      setListError('审计日志加载失败');
    } finally {
      if (isCurrent()) {
      setLoading(false);

      }
    }
  }, [requests, filters, pageQuery]);

  useEffect(() => {
    void loadLogs();
  }, [loadLogs]);

  function handleSearch(values: AuditLogFilters) {
    setFilters(normalizeFilters(values));
    setPageNo(1);
  }

  function handleReset() {
    form.resetFields();
    setFilters({});
    setPageNo(1);
  }

  const columns: ColumnsType<AuditLogRecord> = [
    {
      title: '发生时间',
      dataIndex: 'occurredAt',
      width: 180,
      render: (value?: string) => value ? formatDateTime(value) : '未记录'
    },
    {
      title: '操作',
      dataIndex: 'action',
      width: 180
    },
    {
      title: '资源',
      key: 'resource',
      width: 190,
      render: (_, record) => `${record.resourceType} / ${record.resourceId ?? '-'}`
    },
    {
      title: '主体',
      key: 'actor',
      width: 180,
      render: (_, record) => formatActor(record)
    },
    {
      title: '结果',
      dataIndex: 'outcome',
      width: 110,
      render: (outcome: AuditOutcome) => (
        <StatusTag tone={outcome === 'SUCCESS' ? 'success' : 'error'}>{outcomeLabels[outcome]}</StatusTag>
      )
    },
    {
      title: '敏感级别',
      dataIndex: 'payloadSensitivity',
      width: 130,
      render: (sensitivity: AuditPayloadSensitivity) => payloadSensitivityLabels[sensitivity]
    },
    {
      title: 'Trace ID',
      dataIndex: 'traceId',
      width: 220,
      ellipsis: true
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 180,
      render: (value?: string) => value ? formatDateTime(value) : '未记录'
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 100,
      render: (_, record) => (
        <Button
          type="link"
          size="small"
          icon={<EyeOutlined />}
          aria-label="查看"
          onClick={() => setSelectedRecord(record)}
        >
          查看
        </Button>
      )
    }
  ];

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <FilterPanel applied={{
        操作: filters.action, 资源类型: filters.resourceType, '资源 ID': filters.resourceId, 'Trace ID': filters.traceId,
        发生时间: formatDateRange(filters.occurredFrom, filters.occurredTo)
      }} onClear={handleReset}>
        <Form<AuditLogFilters> scrollToFirstError={{ focus: true }} form={form} layout="inline" onFinish={handleSearch}>
        <Form.Item name="action">
          <Input aria-label="操作，例如 customer.update" allowClear placeholder="操作，例如 customer.update" style={{ width: 220 }} />
        </Form.Item>
        <Form.Item name="resourceType">
          <Input aria-label="资源类型" allowClear placeholder="资源类型" style={{ width: 140 }} />
        </Form.Item>
        <Form.Item name="resourceId">
          <Input aria-label="资源 ID" allowClear placeholder="资源 ID" style={{ width: 150 }} />
        </Form.Item>
        <Form.Item name="traceId">
          <Input aria-label="Trace ID" allowClear placeholder="Trace ID" style={{ width: 180 }} />
        </Form.Item>
        <div className="console-filter-range-actions">
          <Form.Item name="occurredRange" rules={[chronologicalRange]}>
            <DateTimeRangeInput label="发生时间" placeholder={['发生开始', '发生结束']} />
          </Form.Item>
          <Form.Item>
            <Space wrap>
              <Button type="primary" htmlType="submit" icon={<SearchOutlined aria-hidden />}>
                查询
              </Button>
              <Button aria-label="重置" onClick={handleReset}>重置</Button>
            </Space>
          </Form.Item>
        </div>
      </Form></FilterPanel>

      <DataTableShell<AuditLogRecord>
        recordLayout={{
          title: 'action', status: 'outcome', fields: ['resource', 'actor', 'occurredAt'],
          groups: [
            ['occurredAt', 'createdAt'],
            ['action', 'traceId'],
            ['outcome', 'payloadSensitivity']
          ]
        }}
         error={listError} onRetry={() => void loadLogs()} ariaLabel="审计日志" title={<h1 className="console-list-heading">审计日志</h1>}
        hasActiveFilters={Object.keys(filters).length > 0}
        onClearFilters={handleReset}
        emptyText="暂无审计日志"
        columns={columns}
        dataSource={page.items}
        loading={loading}
        scrollX="max-content"
        pagination={{
          pageNo: page.pageNo,
          pageSize: page.pageSize,
          total: page.total,
          onChange: onTablePageChange
        }}
      />
      <Drawer
        title="审计日志详情"
        aria-label="审计日志详情"
        open={Boolean(selectedRecord)}
        width={736}
        onClose={() => setSelectedRecord(null)}
        destroyOnHidden
      >
        {selectedRecord && <AuditLogDetail record={selectedRecord} />}
      </Drawer>
    </Space>
  );
}

function AuditLogDetail({ record }: { record: AuditLogRecord }) {
  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Descriptions bordered column={{ xs: 1, sm: 2 }} size="small">
        <Descriptions.Item label="事件 ID">{record.eventId}</Descriptions.Item>
        <Descriptions.Item label="事件类型">{record.eventType}</Descriptions.Item>
        <Descriptions.Item label="Schema 版本">{record.schemaVersion}</Descriptions.Item>
        <Descriptions.Item label="主体">{formatActor(record)}</Descriptions.Item>
        <Descriptions.Item label="操作">{record.action}</Descriptions.Item>
        <Descriptions.Item label="资源">{`${record.resourceType} / ${record.resourceId}`}</Descriptions.Item>
        <Descriptions.Item label="资源编码">{fallback(record.resourceCode)}</Descriptions.Item>
        <Descriptions.Item label="结果">
          <StatusTag tone={record.outcome === 'SUCCESS' ? 'success' : 'error'}>
            {outcomeLabels[record.outcome]}
          </StatusTag>
        </Descriptions.Item>
        <Descriptions.Item label="失败原因">{fallback(record.failureReason)}</Descriptions.Item>
        <Descriptions.Item label="Trace ID">{fallback(record.traceId)}</Descriptions.Item>
        <Descriptions.Item label="Payload 敏感级别">
          {payloadSensitivityLabels[record.payloadSensitivity]}
        </Descriptions.Item>
        <Descriptions.Item label="Payload 保存策略">
          {payloadPersistencePolicyLabels[record.payloadPersistencePolicy]}
        </Descriptions.Item>
        <Descriptions.Item label="发生时间">{formatDateTime(record.occurredAt)}</Descriptions.Item>
        <Descriptions.Item label="创建时间">{formatDateTime(record.createdAt)}</Descriptions.Item>
      </Descriptions>
      <Collapse size="small" items={[{
        key: 'payload',
        label: 'Payload',
        children: (
          <Typography.Paragraph
            style={{ margin: 0, fontFamily: 'monospace', whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}
          >
            {record.payload ?? '无'}
            {record.payload && <CopyButton label="审计内容" value={record.payload} />}
          </Typography.Paragraph>
        )
      }]} />
    </Space>
  );
}

function normalizeFilters(values: AuditLogFilters): Omit<ListAuditLogsQuery, 'pageNo' | 'pageSize'> {
  const [occurredFrom, occurredTo] = values.occurredRange ?? [];
  return removeEmpty({
    action: values.action,
    resourceType: values.resourceType,
    resourceId: values.resourceId,
    traceId: values.traceId,
    occurredFrom: occurredFrom?.toISOString(),
    occurredTo: occurredTo?.toISOString()
  });
}

function removeEmpty(filters: Omit<ListAuditLogsQuery, 'pageNo' | 'pageSize'>) {
  return Object.fromEntries(
    Object.entries(filters)
      .map(([key, value]) => [key, typeof value === 'string' ? value.trim() : value])
      .filter(([, value]) => Boolean(value))
  ) as Omit<ListAuditLogsQuery, 'pageNo' | 'pageSize'>;
}

function formatActor(record: AuditLogRecord) {
  const actorName = record.actorName ? `${record.actorName} · ` : '';
  return `${actorName}${record.actorType}${record.actorId ? ` / ${record.actorId}` : ''}`;
}


function fallback(value?: string) {
  return value?.trim() || '无';
}
