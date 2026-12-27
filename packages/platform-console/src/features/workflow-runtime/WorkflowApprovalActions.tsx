import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { Button, Input, Space, Typography } from 'antd';
import { useRef, useState } from 'react';

import type { WorkflowApprovalTask, WorkflowNodeRun } from '../../entities/workflow/types';
import type { WorkflowDesignerNode } from '../workflow-designer/workflowDesignerModel';
import { decideWorkflowApproval } from '../../shared/api/workflowRunApi';

export function WorkflowApprovalActions({ runId, nodeRun, task, designerNode, onComplete }: {
  runId: string; nodeRun: WorkflowNodeRun; task?: WorkflowApprovalTask; designerNode?: WorkflowDesignerNode; onComplete: (trigger: HTMLElement) => Promise<void>;
}) {
  const { message, feedbackError } = usePageFeedback();
  const [opinion, setOpinion] = useState('');
  const [pending, setPending] = useState<string>();
  const lockRef = useRef(false);
  const submittedRef = useRef(false);
  const [submitted, setSubmitted] = useState(false);
  const requestRef = useRef<{ fingerprint: string; idempotencyKey: string }>();
  const allowed = task?.status === 'ACTIVE' ? task.allowedActions ?? [] : [];
  const decide = async (port: string, trigger: HTMLElement) => {
    if (lockRef.current || submittedRef.current || !allowed.includes(port)) return;
    lockRef.current = true;
    setPending(port);
    const fingerprint = JSON.stringify({ taskId: task?.taskId, port, opinion });
    if (requestRef.current?.fingerprint !== fingerprint) requestRef.current = { fingerprint, idempotencyKey: `approval-${nodeRun.nodeRunId}-${port}-${crypto.randomUUID()}` };
    try {
      await decideWorkflowApproval(runId, nodeRun.nodeRunId, {
        selectedPorts: [port], outputRefs: { decision: port, ...(opinion.trim() ? { opinion: opinion.trim() } : {}) },
        idempotencyKey: requestRef.current.idempotencyKey
      });
      submittedRef.current = true;
      setSubmitted(true);
      message.success('审批决策已提交');
      await onComplete(trigger);
    } catch { message.error('审批决策提交失败'); }
    finally { lockRef.current = false; setPending(undefined); }
  };
  if (allowed.length === 0) return <Typography.Text type="secondary">当前账号无可执行审批动作，等待有权限的审批人处理。</Typography.Text>;
  return <>{feedbackError}{<Space direction="vertical" style={{ width: '100%' }}>
    <Input.TextArea aria-label="审批意见" placeholder="填写审批意见" value={opinion} disabled={Boolean(pending) || submitted} onChange={event => setOpinion(event.target.value)} />
    <Space wrap>{allowed.map(port => <Button key={port} type={port === 'approved' ? 'primary' : 'default'} danger={port === 'rejected'} disabled={submitted || Boolean(pending && pending !== port)} aria-busy={pending === port} loading={pending === port} onClick={event => void decide(port, event.currentTarget)}>
      {port === 'approved' ? '同意' : port === 'rejected' ? '拒绝' : designerNode?.ports.find(candidate => candidate.portKey === port)?.label ?? port}
    </Button>)}</Space>
    {submitted ? <Typography.Text type="success">已提交，等待运行状态更新。</Typography.Text> : null}
  </Space>}</>;
}
