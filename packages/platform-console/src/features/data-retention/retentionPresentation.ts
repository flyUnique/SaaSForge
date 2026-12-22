import type { RetentionStage } from '../../shared/api/dataRetentionApi';
import { formatIsoDuration } from '../../shared/utils/isoDuration';

const stageNames: Record<string, string> = {
  'async-job': '成功或取消任务记录',
  'async-job-failed': '失败或超时任务记录',
  'scheduled-task-trigger': '成功或跳过的触发记录',
  'scheduled-task-trigger-failed': '失败触发记录',
  'messaging-outbox': '发送成功记录',
  'messaging-outbox-failed': '发送失败记录',
  'messaging-consume': '消费成功记录',
  'messaging-consume-failed': '消费失败记录',
  'audit-log-operational': '运行审计记录',
  'audit-log-security': '安全审计记录',
  'audit-log-regulated': '监管审计记录',
  'notification-operational': '普通通知记录',
  'notification-security': '安全通知记录',
  'notification-regulated': '监管通知记录',
  'file-parse-artifact': '解析派生文件',
  'file-internal-artifact-upload-grant': '上传遗留对象与失效授权',
};

export function retentionStageName(stage: RetentionStage): string {
  return stageNames[stage.targetCode.replace(/-platform$/, '')]
    ?? '到期资源';
}

export function retentionStageAge(stage: RetentionStage): string {
  const code = stage.targetCode.replace(/-platform$/, '');
  if (code === 'file-internal-artifact-upload-grant') return '按上传授权的到期时间';
  if (code === 'file-parse-artifact') return '按请求固定 Profile 的终态后期限';
  return stage.recordDeadline ? '按记录中的到期时间' : formatIsoDuration(stage.defaultAge);
}
