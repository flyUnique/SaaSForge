import { Alert, Space, Typography } from 'antd';
import type { ReactNode } from 'react';

import type {
  MessageChannel,
  MessageContentFormat,
  MessageTestDeliverySummary
} from '../../shared/api/notificationApi';
import { NotificationTemplatePreview } from './NotificationTemplatePreview';

export type NotificationTestPreview = {
  key: string;
  label: string;
  channel: MessageChannel;
  contentFormat: MessageContentFormat;
  subject?: string;
  body: string;
  emailSignature?: {
    inlineImages?: Array<{ cid: string; filename: string }>;
  };
  attachments?: Array<{
    filename: string;
    contentType?: string;
    resolutionStatus?: string;
    errorCode?: string;
  }>;
};

type NotificationTestResultPanelProps = {
  success: boolean;
  dryRun: boolean;
  status: string;
  message?: string;
  requestId?: string;
  deliveries: MessageTestDeliverySummary[];
  previews: NotificationTestPreview[];
  children?: ReactNode;
};

export function NotificationTestResultPanel({
  success,
  dryRun,
  status,
  message,
  requestId,
  deliveries,
  previews,
  children
}: NotificationTestResultPanelProps) {
  if (status === 'NO_MATCH') {
    return (
      <Alert
        type="warning"
        showIcon
        message={`规则条件未匹配 · ${dryRun ? '干跑' : '试发'}`}
        description="请核对高级选项中的业务类型（bizType）和业务 ID（bizId）。本次未创建消息请求或投递记录。"
      />
    );
  }
  return (
    <Space direction="vertical" size={8} style={{ width: '100%' }}>
      <Alert
        type={success ? 'success' : 'warning'}
        showIcon
        message={deliveries.some(d => d.channel === 'HTTP_CALLBACK' && (d.status === 'PENDING' || d.status === 'SENDING')) ? '已受理，正在由异步任务投递' : `${status}${success ? '（成功）' : '（未成功送达）'}${dryRun ? ' · 干跑' : ' · 真发'}`}
        description={message}
      />
      {requestId ? <Typography.Text type="secondary">requestId: {requestId}</Typography.Text> : null}
      {deliveries.length > 0 ? (
        <div>
          <Typography.Text strong>投递状态</Typography.Text>
          <ul style={{ marginTop: 8, paddingLeft: 20 }}>
            {deliveries.map((delivery, index) => (
              <li key={delivery.id || String(index)}>
                <Typography.Text>{deliveryStatusLabel(delivery)}</Typography.Text>
                {delivery.asyncJobId ? <> · <Typography.Link href={`/platform/async-jobs?jobId=${encodeURIComponent(delivery.asyncJobId)}`}>异步任务 {delivery.asyncJobId}</Typography.Link></> : null}
              </li>
            ))}
          </ul>
        </div>
      ) : null}
      {previews.length > 0 ? (
        <div>
          <Typography.Text strong>渲染预览</Typography.Text>
          <Space direction="vertical" size={12} style={{ width: '100%', marginTop: 8 }}>
            {previews.map((preview) => (
              <div key={preview.key}>
                <Typography.Text type="secondary">{preview.label}</Typography.Text>
                <NotificationTemplatePreview
                  channel={preview.channel}
                  contentFormat={preview.contentFormat}
                  subject={preview.subject}
                  body={preview.body}
                  emailSignature={preview.emailSignature}
                  attachments={preview.attachments}
                />
              </div>
            ))}
          </Space>
        </div>
      ) : null}
      {children}
    </Space>
  );
}

function deliveryStatusLabel(delivery: MessageTestDeliverySummary): string {
  return [
    delivery.status,
    `目标=${delivery.target}`,
    delivery.providerCode ? `通道=${delivery.providerCode}` : null,
    delivery.providerStatus ? `供应商状态=${delivery.providerStatus}` : null,
    delivery.providerErrorCode ? `错误=${delivery.providerErrorCode}` : null
  ]
    .filter(Boolean)
    .join(' · ');
}
