import { CopyableText } from '../../shared/design/CopyableText';
import { Alert, Button, Card, Descriptions, Progress, Space, Tag, Typography } from 'antd';
import { useEffect, useState, type Ref } from 'react';

import type { AsyncJobRecord } from '../../entities/async-job/types';
import { getAsyncJob, listAsyncJobs } from '../../shared/api/asyncJobApi';
import type { InstallationView } from '../../shared/api/metadataReleaseApi';
import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';
import { useReleaseScopes } from './useReleaseScopes';
import './metadataReleaseInstallation.css';

const taskLabels: Record<AsyncJobRecord['status'], string> = {
  PENDING: '安装任务排队中', RUNNING: '安装任务执行中', WAITING_RETRY: '安装任务等待重试',
  WAITING_INPUT: '安装任务等待输入', WAITING_CALLBACK: '安装任务等待回调',
  SUCCEEDED: '安装任务已完成，正在核对安装结果', FAILED: '安装任务失败',
  TIMEOUT: '安装任务已超时', CANCELLED: '安装任务已取消'
};

export function useInstallationTask(installationId: string | undefined, installation: InstallationView | undefined, submitted = false, submittedJobId?: string) {
  const { sessionVersion } = useAuth();
  const scopes = useReleaseScopes();
  const canRead = usePermission(['async-task:job:read']) && scopes.tasks;
  const [job, setJob] = useState<AsyncJobRecord>();
  const [error, setError] = useState<string>();
  const [revision, setRevision] = useState(0);
  const planRevision = installation?.planRevision;
  const installing = installation?.state === 'INSTALLING';
  const readyToInstall = installation?.state === 'READY_TO_INSTALL';

  const trackingPlan = installing || readyToInstall || submitted;

  // A manual refresh keeps the same card and open task details until the new snapshot arrives.
  useEffect(() => {
    setJob(undefined);
    setError(undefined);
  }, [canRead, installationId, trackingPlan, planRevision, sessionVersion, submitted, submittedJobId]);

  useEffect(() => {
    let active = true;
    let timer: number | undefined;
    if (!canRead || !installationId || (!installing && !readyToInstall && !submitted) || !planRevision) return;
    let shouldPoll = installing || submitted;
    // Unchanged list revisions need no second fetch for the plan and step details.
    let detail: AsyncJobRecord | undefined;
    async function refresh() {
      try {
        const result = await listAsyncJobs({ pageNo: 1, pageSize: 1,
          jobType: 'METADATA_RELEASE_INSTALL', bizType: 'METADATA_RELEASE_INSTALLATION', bizId: installationId });
        if (!active) return;
        const latest = result.items[0];
        const candidate = latest?.bizId === installationId && (!submittedJobId || latest.jobId === submittedJobId)
          ? latest : undefined;
        if (!candidate) detail = undefined;
        else if (candidate.jobId !== detail?.jobId || candidate.versionNo !== detail.versionNo) {
          detail = await getAsyncJob(candidate.jobId);
          if (!active) return;
        }
        const matching = detail && detail.jobId === candidate?.jobId && detail.bizId === installationId
          && detail.jobType === 'METADATA_RELEASE_INSTALL' && detail.bizType === 'METADATA_RELEASE_INSTALLATION'
          && detail.payload.planRevision === planRevision ? detail : undefined;
        setJob(matching);
        shouldPoll = shouldPoll || Boolean(matching);
        setError(undefined);
      } catch (caught) {
        if (active) setError(caught instanceof Error ? caught.message : '安装任务状态读取失败');
      } finally {
        if (active && shouldPoll) timer = window.setTimeout(() => void refresh(), 3000);
      }
    }
    void refresh();
    return () => { active = false; window.clearTimeout(timer); };
  }, [canRead, installationId, installing, readyToInstall, planRevision, revision, sessionVersion, submitted, submittedJobId]);

  if (!canRead) return { job: undefined, error: undefined, failed: false, refresh: () => undefined };
  const failed = job?.status === 'FAILED' || job?.status === 'TIMEOUT' || job?.status === 'CANCELLED';
  return { job, error, failed, refresh: () => setRevision((value) => value + 1) };
}

type InstallationTaskNoticeProps = ReturnType<typeof useInstallationTask> & { actionRef?: Ref<HTMLButtonElement> };

export function InstallationTaskNotice({ job, error, failed, refresh, actionRef }: InstallationTaskNoticeProps) {
  if (!job && !error) return null;
  return <div className="metadata-installation-stack">
    {error && <Alert type="warning" showIcon message="安装任务状态读取失败" description={error}
      action={!job && <Button ref={actionRef} aria-label="重试读取安装任务" onClick={refresh}>重试</Button>} />}
    {job && <Card key={job.jobId} className="metadata-installation-card" title={taskLabels[job.status]}
      extra={<Button ref={actionRef} size="small" onClick={refresh}>刷新任务状态</Button>}>
      <div className="metadata-installation-stack">
        <Typography.Text type="secondary">{failed ? '安装已停止，请先处理以下问题。'
          : job.progressDescription || '正在按依赖顺序处理版本，页面会自动更新。'}</Typography.Text>
        <Progress percent={Math.min(100, Math.max(0, job.progressPercent))}
          strokeColor={failed ? undefined : 'var(--installation-accent, #b8860b)'}
          status={failed ? 'exception' : job.status === 'SUCCEEDED' ? 'normal' : 'active'} />
        {failed && <Alert type="error" showIcon message={job.lastError?.trim()
          || '该任务未记录错误原因，请按任务 ID 查看目标服务日志。'}
        description={job.status === 'CANCELLED' ? '请核对已完成的安装步骤，再从安装页面重新发起。'
          : '修复原因后，在“流程与任务 → 任务中心”重试此任务，可继续已完成的安装步骤。'} />}
        {!failed && job.lastError && <Alert type="warning" showIcon message={job.lastError} />}
        <details className="metadata-installation-details metadata-installation-details-inset">
          <summary>任务详情</summary>
          <div className="metadata-installation-detail-body">
            <Descriptions size="small" column={{ xs: 1, sm: 2 }}>
              <Descriptions.Item label="任务 ID"><CopyableText label="任务 ID" value={job.jobId} /></Descriptions.Item>
              <Descriptions.Item label="累计调度次数">{job.attempts} 次</Descriptions.Item>
              <Descriptions.Item label="本轮重试次数">{job.retryAttempts == null ? '未提供' : `${job.retryAttempts} 次`}</Descriptions.Item>
              <Descriptions.Item label="任务状态">{job.status}</Descriptions.Item>
            </Descriptions>
            {job.steps.map((step) => <div key={step.stepName} className="metadata-installation-task-step">
              <Space wrap><Typography.Text>{step.stepName}</Typography.Text><Tag>{step.status}</Tag></Space>
              {step.errorMessage && <Typography.Text type="danger">{step.errorMessage}</Typography.Text>}
            </div>)}
          </div>
        </details>
      </div>
    </Card>}
    {!job && <Button onClick={refresh}>刷新任务状态</Button>}
  </div>;
}
