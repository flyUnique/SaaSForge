import { Alert, Button, Space, Typography } from 'antd';
import type {
  ScheduledTaskSchedule, ScheduledTaskTriggerRecord, ScheduledTaskTriggerStatus
} from '../../entities/scheduled-task/types';

export const triggerStatusLabels: Record<ScheduledTaskTriggerStatus, string> = {
  RUNNING: '运行中', SUCCEEDED: '成功', FAILED: '失败', SKIPPED: '跳过'
};

export type ManualTriggerResult = {
  schedule: ScheduledTaskSchedule;
} & ({ record: ScheduledTaskTriggerRecord } | { problem: 'unknown' | 'rejected' });

export function ScheduleTriggerResult({ result, onInspect, onClose }: {
  result: ManualTriggerResult;
  onInspect: () => void;
  onClose: () => void;
}) {
  const record = 'record' in result ? result.record : undefined;
  const rejected = 'problem' in result && result.problem === 'rejected';
  const status = record?.status;
  const tone = rejected || status === 'FAILED' ? 'error'
    : !record || status === 'SKIPPED' ? 'warning' : status === 'RUNNING' ? 'info' : 'success';
  const title = rejected ? '手动触发未受理' : !record ? '尚未确认触发结果'
    : status === 'FAILED' ? '手动触发失败' : status === 'SKIPPED' ? '已跳过本次触发' : '手动触发已提交';

  return <section aria-label="手动触发结果">
    <Alert type={tone} showIcon closable onClose={onClose}
      message={title}
      description={<Space wrap>
        <Typography.Text>{result.schedule.scheduleName}（{result.schedule.scheduleCode}）</Typography.Text>
        {record ? <>
          <span>触发记录 {record.id} · {triggerStatusLabels[record.status]}</span>
          {record.asyncJobId && <span>异步任务 {record.asyncJobId}</span>}
          {record.message && (status === 'FAILED' || status === 'SKIPPED') && <span>{record.message}</span>}
        </> : <span>{rejected ? '请检查计划状态和触发权限。' : '请先核对触发记录，避免重复执行。'}</span>}
        <Button size="small" onClick={onInspect}>查看触发记录</Button>
      </Space>}
    />
  </section>;
}
