import { EyeOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { Button, Form, Input, Select, Space, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';

import type { AiInvocation, AiInvocationStatus } from '../../entities/ai/types';
import { AiInvocationDetail } from '../../features/ai/invocations/AiInvocationDetail';
import { formatBizRef, invocationLabels, statusLabels, statusTone } from '../../features/ai/invocations/invocationPresentation';
import { useAiInvocationDirectory } from '../../features/ai/invocations/useAiInvocationDirectory';
import { DateTimeRangeInput, chronologicalRange } from '../../shared/design/DateTimeRangeInput';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { formatDateRange, formatDateTime } from '../../shared/utils/dateTime';
import { optionalInternalIdRule } from '../../shared/utils/internalId';

export function AiInvocationsPage() {
  const {
    form, filters, page, loading, listError, feedbackError, pagination, reload, handleSearch, handleReset,
    pendingDetail, openDetail, closeDetail, selectedDebug, returnFocusTo
  } = useAiInvocationDirectory();
  const exactInvocation = Boolean(Form.useWatch('invocationId', form)?.trim());

  const columns: ColumnsType<AiInvocation> = [
    {
      title: '调用 ID',
      dataIndex: 'invocationId',
      width: 180,
      fixed: 'left',
      ellipsis: true
    },
    {
      title: '类型',
      dataIndex: 'invocationType',
      width: 170,
      render: (value: AiInvocation['invocationType']) => <Space direction="vertical" size={0}>
        <span>{invocationLabels[value]}</span>
        <Typography.Text type="secondary" style={{ fontSize: 12, overflowWrap: 'anywhere' }}>{value}</Typography.Text>
      </Space>
    },
    {
      title: '业务引用',
      key: 'bizRef',
      width: 220,
      render: (_, record) => formatBizRef(record)
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 110,
      render: (status: AiInvocationStatus) => (
        <StatusTag tone={statusTone(status)}>{statusLabels[status]}</StatusTag>
      )
    },
    {
      title: '模型',
      key: 'model',
      width: 220,
      ellipsis: true,
      render: (_, record) => `${record.providerCode} / ${record.modelName}`
    },
    {
      title: '尝试',
      dataIndex: 'attemptCount',
      width: 80
    },
    {
      title: '异步任务',
      dataIndex: 'asyncJobId',
      width: 150,
      render: emptyText
    },
    {
      title: 'Provider 请求',
      dataIndex: 'providerRequestId',
      width: 180,
      ellipsis: true,
      render: emptyText
    },
    {
      title: '错误码',
      dataIndex: 'providerErrorCode',
      width: 160,
      ellipsis: true,
      render: emptyText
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
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 110,
      render: (_, record) => (
        <Button
          type="link"
          size="small"
          icon={<EyeOutlined aria-hidden />}
          loading={pendingDetail === record.invocationId}
          disabled={loading}
          onClick={event => void openDetail(record, event.currentTarget)}
        >
          查看
        </Button>
      )
    }
  ];

  return <>
    {feedbackError}
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader
        title="AI 调用"
        description="列表展示调用摘要。请求和响应仅向有敏感信息查看权限的账号开放，每次查看均记录审计。"
      />
      <FilterPanel applied={filters.invocationId ? { '调用 ID': filters.invocationId } : {
        类型: filters.invocationType && invocationLabels[filters.invocationType],
        状态: filters.status && statusLabels[filters.status],
        Provider: filters.providerCode, 模型: filters.modelName, 业务类型: filters.bizType, '业务 ID': filters.bizId,
        创建时间: formatDateRange(filters.createdFrom, filters.createdTo)
      }} onClear={handleReset}>
        <Form scrollToFirstError={{ focus: true }} form={form} layout="inline" onFinish={(values) => void handleSearch(values)}>
          <Form.Item label="调用 ID" name="invocationId" rules={[optionalInternalIdRule('调用 ID')]}
            extra={exactInvocation ? '仅按调用 ID 查询，清空后可组合筛选。' : undefined}><Input allowClear placeholder="输入 AI 调用 ID" style={{ width: 180 }} /></Form.Item>
          <Form.Item label="类型" name="invocationType"><Select disabled={exactInvocation} allowClear placeholder="全部类型" style={{ width: 160 }} options={Object.entries(invocationLabels).map(([value, label]) => ({ value, label }))} /></Form.Item>
          <Form.Item label="状态" name="status"><Select disabled={exactInvocation} allowClear placeholder="全部状态" style={{ width: 128 }} options={Object.entries(statusLabels).map(([value, label]) => ({ value, label }))} /></Form.Item>
          <Form.Item label="Provider" name="providerCode"><Input disabled={exactInvocation} allowClear style={{ width: 140 }} /></Form.Item>
          <Form.Item label="模型" name="modelName"><Input disabled={exactInvocation} allowClear placeholder="支持部分匹配" style={{ width: 160 }} /></Form.Item>
          <Form.Item label="业务类型" name="bizType"><Input disabled={exactInvocation} allowClear style={{ width: 140 }} /></Form.Item>
          <Form.Item label="业务 ID / Run ID" name="bizId"><Input disabled={exactInvocation} allowClear style={{ width: 160 }} /></Form.Item>
          <div className="console-filter-range-actions">
            <Form.Item label="创建时间" name="createdRange" rules={exactInvocation ? [] : [chronologicalRange]}>
              <DateTimeRangeInput disabled={exactInvocation} label="创建时间" labelled placeholder={['创建开始', '创建结束']} />
            </Form.Item>
            <Form.Item>
              <Space wrap>
                <Button
                  type="primary"
                  htmlType="submit"
                  icon={<SearchOutlined aria-hidden />}
                  loading={Boolean(filters.invocationId) && loading}
                >
                  查询
                </Button>
                <Button onClick={() => void handleReset()}>重置</Button>
                <Button icon={<ReloadOutlined aria-hidden />} onClick={() => void reload()}>
                  刷新
                </Button>
              </Space>
            </Form.Item>
          </div>
        </Form>
      </FilterPanel>

      <DataTableShell
        recordLayout={{
          title: 'model', status: 'status', fields: ['invocationId', 'bizRef', 'createdAt'],
          groups: [
            ['invocationType', 'invocationId'],
            ['bizRef', 'asyncJobId'],
            ['status', 'attemptCount', 'providerErrorCode'],
            ['model', 'providerRequestId'],
            ['createdAt', 'completedAt']
          ]
        }}
        ariaLabel="AI 调用记录"
        hasActiveFilters={Object.keys(filters).length > 0}
        onClearFilters={handleReset}
        error={listError}
        onRetry={() => void reload()}
        columns={columns}
        dataSource={page.items.map((item) => ({ ...item, id: item.invocationId }))}
        loading={loading}
        emptyText="暂无 AI 调用记录"
        pagination={filters.invocationId ? undefined : {
          pageNo: page.pageNo,
          pageSize: page.pageSize,
          total: page.total,
          onChange: pagination.onTablePageChange
        }}
        scrollX={1500}
      />
      <DetailDrawer
        title="AI 调用详情"
        open={Boolean(selectedDebug)}
        width={720}
        returnFocusTo={returnFocusTo}
        onClose={closeDetail}
        destroyOnHidden
      >
        {selectedDebug ? (
          <AiInvocationDetail debug={selectedDebug} />
        ) : null}
      </DetailDrawer>
    </Space>
  </>;
}

function emptyText(value?: string) {
  return value || '-';
}
