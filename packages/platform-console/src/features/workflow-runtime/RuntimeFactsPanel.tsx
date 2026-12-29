import { Alert, Card, Divider, List, Space, Tag, Typography } from 'antd';
import { useMemo } from 'react';

import type { WorkflowNodeRun, WorkflowRunRuntime } from '../../entities/workflow/types';
import { DetailText } from '../../shared/design/DetailText';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { formatDateTime, nodeIterationLabel, nodeRunStatusTone } from './workflowRuntimePresentation';
import type { WorkflowEventStatus } from './useWorkflowRuntime';

type RuntimeFactsPanelProps = {
  eventStatus: WorkflowEventStatus;
  selectedNodeKey?: string;
  nodeRuns: WorkflowNodeRun[];
  runtime: WorkflowRunRuntime;
};

export function RuntimeFactsPanel({
  eventStatus,
  selectedNodeKey,
  nodeRuns,
  runtime
}: RuntimeFactsPanelProps) {
  const joinSnapshots = useMemo(
    () => selectedNodeKey
      ? runtime.joinSnapshots.filter((snapshot) => snapshot.joinNodeKey === selectedNodeKey)
      : [],
    [runtime.joinSnapshots, selectedNodeKey]
  );
  const branchSnapshots = useMemo(
    () => selectedNodeKey
      ? runtime.branchSnapshots.filter((snapshot) => snapshot.sourceNodeKey === selectedNodeKey)
      : [],
    [runtime.branchSnapshots, selectedNodeKey]
  );
  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <RuntimeSummaryFacts runtime={runtime} />
      <Card title={<span data-workflow-node-details="" role="heading" aria-level={3} tabIndex={-1}>节点运行详情</span>}>
        {!selectedNodeKey ? (
          <Typography.Text type="secondary">选择上方节点，或从流程进度打开执行详情</Typography.Text>
        ) : (
          <Space direction="vertical" size={12} style={{ width: '100%' }}>
            <Typography.Text strong>{selectedNodeKey}</Typography.Text>
            {nodeRuns.length === 0 ? (
              <Typography.Text type="secondary">该节点暂无运行记录</Typography.Text>
            ) : (
              <List
                rowKey="nodeRunId"
                dataSource={nodeRuns}
                renderItem={(nodeRun) => (
                  <List.Item>
                    <Space direction="vertical" size={8} style={{ width: '100%' }}>
                      <Space wrap split={<Divider type="vertical" />}>
                        <Typography.Text>{nodeRun.nodeRunId}</Typography.Text>
                        <StatusTag tone={nodeRunStatusTone(nodeRun.status)}>{nodeRun.status}</StatusTag>
                        <Tag>{nodeIterationLabel(nodeRun)}</Tag>
                        <Tag style={{ whiteSpace: 'normal', overflowWrap: 'anywhere' }}>路径 {nodeRun.iterationPath}</Tag>
                      </Space>
                      <AttemptFacts attempts={runtime.attempts
                        .filter((attempt) => attempt.nodeRunId === nodeRun.nodeRunId)}
                      />
                      {nodeRun.nodeType === 'END' && nodeRun.status === 'SUCCEEDED' ? <Space direction="vertical" style={{ width: '100%' }}>
                        <Typography.Text strong>此结束路径的输出</Typography.Text>
                        <DetailText label="结束路径输出" text={formatJson(nodeRun.outputRefs)} />
                      </Space> : null}
                      <ApprovalTaskFacts nodeRun={nodeRun} runtime={runtime} />
                    </Space>
                  </List.Item>
                )}
              />
            )}
            <JoinSnapshotFacts snapshots={joinSnapshots} />
            <BranchSnapshotFacts snapshots={branchSnapshots} />
          </Space>
        )}
      </Card>
      <RuntimeEventFacts events={runtime.events} status={eventStatus} />
    </Space>
  );
}

type RuntimeSummaryFactsProps = {
  runtime: WorkflowRunRuntime;
};

function RuntimeSummaryFacts({ runtime }: RuntimeSummaryFactsProps) {
  return (
    <Card title="运行汇总">
      <Space size={[8, 8]} wrap>
        {Object.entries(runtime.summary.nodeRunStatusCounts).map(([status, count]) => (
          <Tag key={`node-${status}`}>{status}: {count}</Tag>
        ))}
        {Object.entries(runtime.summary.attemptStatusCounts).map(([status, count]) => (
          <Tag key={`attempt-${status}`}>Attempt {status}: {count}</Tag>
        ))}
        {Object.entries(runtime.summary.tokenStatusCounts).map(([status, count]) => (
          <Tag key={`token-${status}`}>Token {status}: {count}</Tag>
        ))}
        {runtime.summary.hasReadyNode ? <Tag color="blue">存在 READY 节点</Tag> : null}
        {runtime.summary.hasWaitingNode ? <Tag color="orange">存在等待节点</Tag> : null}
        {runtime.summary.hasRetryScheduledNode ? <Tag color="red">存在重试调度</Tag> : null}
      </Space>
    </Card>
  );
}

type RuntimeEventFactsProps = {
  status: WorkflowEventStatus;
  events: WorkflowRunRuntime['events'];
};

function RuntimeEventFacts({ events, status }: RuntimeEventFactsProps) {
  return (
    <Card title="运行事件">
      {!events.length && status === 'ready' && <Typography.Text type="secondary">暂无事件</Typography.Text>}
      {events.length > 0 && (
        <List
          size="small"
          rowKey="sequence"
          dataSource={events}
          renderItem={(event) => (
            <List.Item>
              <Space direction="vertical" size={4} style={{ width: '100%' }}>
                <Space size={4} wrap>
                  <Typography.Text><strong data-workflow-event="" tabIndex={-1}>#{event.sequence} {event.eventType}</strong></Typography.Text>
                  <Typography.Text type="secondary">{formatDateTime(event.occurredAt)}</Typography.Text>
                </Space>
                {hasPayload(event.payload) ? (
                  <DetailText label={`事件 #${event.sequence} 内容`} text={formatJson(event.payload)} />
                ) : null}
              </Space>
            </List.Item>
          )}
        />
      )}
      {status === 'error' && <Alert type="warning" showIcon
        message={events.length ? '事件加载失败，已有记录已保留。' : '事件加载失败，请重试。'} />}
      {(status === 'idle' || status === 'loading') && <Typography.Text role="status">正在加载运行事件…</Typography.Text>}
    </Card>
  );
}

type ApprovalTaskFactsProps = {
  nodeRun: WorkflowNodeRun;
  runtime: WorkflowRunRuntime;
};

type AttemptFactsProps = {
  attempts: WorkflowRunRuntime['attempts'];
};

function AttemptFacts({ attempts }: AttemptFactsProps) {
  if (attempts.length === 0) {
    return null;
  }
  return (
    <Space direction="vertical" size={6} style={{ width: '100%' }}>
      <Typography.Text type="secondary">Attempt 明细</Typography.Text>
      {attempts.map((attempt) => (
        <Space key={attempt.attemptId} direction="vertical" size={4} style={{ width: '100%' }}>
          <Space size={4} wrap>
            <Typography.Text>Attempt #{attempt.attemptNo}</Typography.Text>
            <Tag>{attempt.attemptId}</Tag>
            <Tag>Attempt {attempt.status}</Tag>
            <Tag>{attempt.nodeType}</Tag>
          </Space>
          <Space size={4} wrap>
            <Typography.Text type="secondary">输入摘要</Typography.Text>
            <Typography.Text code>{attempt.inputDigest}</Typography.Text>
          </Space>
          {hasPayload(attempt.result) ? (
            <Space direction="vertical" size={2} style={{ width: '100%' }}>
              <Typography.Text type="secondary">结果摘要</Typography.Text>
              <DetailText label={`第 ${attempt.attemptNo} 次执行结果`} text={formatJson(attempt.result)} />
            </Space>
          ) : null}
          {hasPayload(attempt.error) ? (
            <Space direction="vertical" size={2} style={{ width: '100%' }}>
              <Typography.Text type="secondary">错误摘要</Typography.Text>
              <DetailText label={`第 ${attempt.attemptNo} 次执行错误`} text={formatJson(attempt.error)} />
            </Space>
          ) : null}
        </Space>
      ))}
    </Space>
  );
}

function ApprovalTaskFacts({ nodeRun, runtime }: ApprovalTaskFactsProps) {
  const tasks = runtime.approvalTasks.filter((task) => task.nodeRunId === nodeRun.nodeRunId);
  if (tasks.length === 0) {
    return null;
  }
  return (
    <Space direction="vertical" size={6} style={{ width: '100%' }}>
      <Typography.Text type="secondary">审批任务</Typography.Text>
      {tasks.map((task) => {
        const decisions = runtime.approvalDecisions.filter((decision) => decision.approvalTaskId === task.taskId);
        return (
          <Space key={task.taskId} direction="vertical" size={4} style={{ width: '100%' }}>
            <Space size={4} wrap>
              <Tag>{task.taskId}</Tag>
              <Tag>{task.status}</Tag>
              <Tag>{{ FIRST_DECISION: '首个决定生效', ALL_APPROVE: '全部同意', APPROVE_QUORUM: '达到同意人数' }[task.policyMode]}</Tag>
              <Typography.Text type="secondary">已投票 {decisions.length}/{task.candidateKeys.length} · 同意 {decisions.filter(decision => decision.selectedPorts.includes('approved')).length}/{task.requiredApprovals}</Typography.Text>
            </Space>
            <Space size={4} wrap>
              {task.candidateKeys.map((candidate) => (
                <Tag key={candidate}>{candidate}</Tag>
              ))}
            </Space>
            {decisions.length > 0 ? (
              <Space direction="vertical" size={2}>
                {decisions.map((decision) => (
                  <Typography.Text key={decision.decisionId}>
                    {decision.deciderType}:{decision.deciderId} {decision.selectedPorts.includes('approved') ? '同意' : decision.selectedPorts.includes('rejected') ? '拒绝' : decision.decision}
                  </Typography.Text>
                ))}
              </Space>
            ) : null}
          </Space>
        );
      })}
    </Space>
  );
}

type JoinSnapshotFactsProps = {
  snapshots: WorkflowRunRuntime['joinSnapshots'];
};

function JoinSnapshotFacts({ snapshots }: JoinSnapshotFactsProps) {
  if (snapshots.length === 0) {
    return null;
  }
  return (
    <Space direction="vertical" size={6} style={{ width: '100%' }}>
      <Typography.Text type="secondary">冻结 JOIN 分支</Typography.Text>
      {snapshots.map((snapshot) => (
        <Space key={snapshot.snapshotId} direction="vertical" size={4} style={{ width: '100%' }}>
          <Space size={4} wrap>
            <Tag>{snapshot.joinActivationKey}</Tag>
            <Tag>{snapshot.joinMode}</Tag>
            <Typography.Text type="secondary">
              required {snapshot.requiredArrivals}
            </Typography.Text>
          </Space>
          <Space size={4} wrap>
            {snapshot.expectedEdgeKeys.map((edgeKey) => (
              <Tag key={edgeKey}>{edgeKey}</Tag>
            ))}
          </Space>
        </Space>
      ))}
    </Space>
  );
}

type BranchSnapshotFactsProps = {
  snapshots: WorkflowRunRuntime['branchSnapshots'];
};

function BranchSnapshotFacts({ snapshots }: BranchSnapshotFactsProps) {
  if (snapshots.length === 0) {
    return null;
  }
  return (
    <Space direction="vertical" size={6} style={{ width: '100%' }}>
      <Typography.Text type="secondary">冻结动态分支</Typography.Text>
      {snapshots.map((snapshot) => (
        <Space key={snapshot.snapshotId} direction="vertical" size={4} style={{ width: '100%' }}>
          <Space size={4} wrap>
            <Tag>{snapshot.branchActivationKey}</Tag>
            <Tag>{snapshot.sourceNodeRunId}</Tag>
          </Space>
          <Space size={4} wrap>
            {snapshot.selectedEdgeKeys.map((edgeKey) => (
              <Tag key={edgeKey}>{edgeKey}</Tag>
            ))}
          </Space>
          <Space size={4} wrap>
            {snapshot.selectedTargetNodeKeys.map((targetNodeKey) => (
              <Tag key={targetNodeKey}>{targetNodeKey}</Tag>
            ))}
          </Space>
        </Space>
      ))}
    </Space>
  );
}


function hasPayload(value: Record<string, unknown>) {
  return Object.keys(value).length > 0;
}

function formatJson(value: Record<string, unknown>) {
  return JSON.stringify(value, null, 2);
}
