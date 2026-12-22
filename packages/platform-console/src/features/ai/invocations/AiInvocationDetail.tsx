import { Alert, Button, Descriptions, Space, Timeline, Typography } from 'antd';
import { useState } from 'react';
import type { AiInvocationDebug } from '../../../entities/ai/types';
import { DetailText } from '../../../shared/design/DetailText';
import { StatusTag } from '../../../shared/ui/StatusTag/StatusTag';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { PermissionGate } from '../../permissions/PermissionGate';
import {
  formatBizRef, formatPayload, invocationLabels, requestEmptyText, statusLabels, statusTone
} from './invocationPresentation';

export function AiInvocationDetail({ debug }: { debug: AiInvocationDebug }) {
  const invocation = debug.invocation;
  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Descriptions bordered size="small" column={{ xs: 1, sm: 2 }} styles={{ content: { overflowWrap: 'anywhere' } }}>
        <Descriptions.Item label="调用 ID">{invocation.invocationId}</Descriptions.Item>
        <Descriptions.Item label="状态">
          <StatusTag tone={statusTone(invocation.status)}>{statusLabels[invocation.status]}</StatusTag>
        </Descriptions.Item>
        <Descriptions.Item label="类型">{invocationLabels[invocation.invocationType]}</Descriptions.Item>
        <Descriptions.Item label="业务引用">{formatBizRef(invocation)}</Descriptions.Item>
        <Descriptions.Item label="用例">{invocation.useCaseCode ?? '-'}</Descriptions.Item>
        <Descriptions.Item label="模板版本">{invocation.templateVersion ?? '-'}</Descriptions.Item>
        <Descriptions.Item label="Provider">{invocation.providerCode}</Descriptions.Item>
        <Descriptions.Item label="模型">{invocation.modelName}</Descriptions.Item>
        <Descriptions.Item label="异步任务">{invocation.asyncJobId ?? '-'}</Descriptions.Item>
        <Descriptions.Item label="Provider 请求">{invocation.providerRequestId ?? '-'}</Descriptions.Item>
        <Descriptions.Item label="错误码">{invocation.providerErrorCode ?? '-'}</Descriptions.Item>
        <Descriptions.Item label="尝试次数">{invocation.attemptCount}</Descriptions.Item>
        <Descriptions.Item label="下次重试">{formatDateTime(invocation.nextAttemptAt)}</Descriptions.Item>
        <Descriptions.Item label="保留到">{formatDateTime(invocation.retentionExpiresAt)}</Descriptions.Item>
        <Descriptions.Item label="创建时间">{formatDateTime(invocation.createdAt)}</Descriptions.Item>
        <Descriptions.Item label="完成时间">{formatDateTime(invocation.completedAt)}</Descriptions.Item>
      </Descriptions>
      <PayloadBlock title="安全摘要" payload={invocation.resultSummaryPayload} />
      <PayloadBlock title="脱敏上下文快照" payload={debug.contextSnapshotPayload} emptyText="该调用创建于调试快照启用前。" />
      <div>
        <Typography.Title level={3} className="console-section-heading">尝试时间线</Typography.Title>
        {debug.attempts.length ? <Timeline items={debug.attempts.map((attempt) => ({
          color: attempt.status === 'SUCCEEDED' ? 'green' : attempt.status === 'RUNNING' ? 'blue' : 'red',
          children: (
            <Space direction="vertical" size={2}>
              <Typography.Text strong>第 {attempt.attemptNo} 次 · {attempt.status}</Typography.Text>
              <Typography.Text type="secondary">
                {formatDateTime(attempt.startedAt)} · {attempt.durationMillis == null ? '执行中' : `${attempt.durationMillis} ms`}
              </Typography.Text>
              {attempt.safeErrorCode ? <Typography.Text type="danger">{attempt.safeErrorCode}</Typography.Text> : null}
              {attempt.providerRequestId ? <Typography.Text code>{attempt.providerRequestId}</Typography.Text> : null}
            </Space>
          )
        }))} /> : <Alert type="info" showIcon message="该调用创建于尝试时间线启用前。" />}
      </div>
      <PermissionGate permissions={['ai:invocation:read-sensitive']}>
        <PayloadBlock title="请求信息" payload={invocation.request} foldImages
          emptyText={requestEmptyText(invocation.requestStatus)} />
        <PayloadBlock
          title="响应结果"
          payload={invocation.result}
          emptyText="当前响应未保留、已清除、已过期，或当前账号没有敏感信息查看权限。"
        />
      </PermissionGate>
    </Space>
  );
}

function PayloadBlock({
  title,
  payload,
  emptyText = '暂无数据',
  foldImages = false
}: {
  title: string;
  payload?: string;
  emptyText?: string;
  foldImages?: boolean;
}) {
  const [expandImages, setExpandImages] = useState(false);
  const hasInlineImages = foldImages && payload?.includes(';base64,');
  const formatted = formatPayload(payload, foldImages && !expandImages);
  return (
    <div>
      <Typography.Title level={3} className="console-section-heading">{title}</Typography.Title>
      {hasInlineImages ? <Button size="small" style={{ marginBottom: 8 }}
        aria-expanded={expandImages} onClick={() => setExpandImages(!expandImages)}>
        {expandImages ? '折叠图片 Base64' : '展开图片 Base64'}
      </Button> : null}
      {formatted ? (
        <DetailText label={title} text={formatted} />
      ) : (
        <Alert type="warning" showIcon message={emptyText} />
      )}
    </div>
  );
}
