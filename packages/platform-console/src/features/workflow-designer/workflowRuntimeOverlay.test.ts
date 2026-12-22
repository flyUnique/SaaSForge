import { describe, expect, it } from 'vitest';

import { buildWorkflowRuntimeOverlay } from './workflowRuntimeOverlay';
import type { WorkflowRunRuntime } from '../../entities/workflow/types';

describe('workflowRuntimeOverlay', () => {
  it('groups runtime facts into graph overlay buckets', () => {
    const overlay = buildWorkflowRuntimeOverlay(runtime());

    expect(overlay.completedNodeKeys).toEqual(['start']);
    expect(overlay.activeNodeKeys).toEqual(['collect']);
    expect(overlay.waitingNodeKeys).toEqual(['approval']);
    expect(overlay.warningNodeKeys).toEqual(['notify']);
    expect(overlay.failedNodeKeys).toEqual(['archive']);
    expect(overlay.nodeRunCounts).toEqual({
      start: 1,
      collect: 2,
      approval: 1,
      notify: 1,
      archive: 1
    });
    expect(overlay.nodeRunsByNodeKey.collect).toHaveLength(2);
    expect(overlay.attemptsByNodeRunId['9304'][0].attemptId).toBe('9404');
  });
});

function runtime(): WorkflowRunRuntime {
  return {
    nodeRunsTruncated: false,
    run: {
      runId: '9201',
      tenantId: '1001',
      sourceAppId: '1',
      flowCode: 'agent-onboarding',
        flowMode: 'GRAPH',
      flowVersion: 2,
      status: 'ACTIVE',
      createdAt: '2026-08-26T08:00:00Z',
      updatedAt: '2026-08-26T08:05:00Z',
      versionNo: 3
    },
    summary: {
      nodeRunStatusCounts: {},
      attemptStatusCounts: {},
      tokenStatusCounts: {},
      signalSubscriptionStatusCounts: {},
      hasReadyNode: true,
      hasRunningNode: false,
      hasWaitingNode: true,
      hasRetryScheduledNode: true
    },
    nodeRuns: [
      nodeRun('9301', 'start', 'START', 'SUCCEEDED'),
      nodeRun('9302', 'collect', 'FORM', 'READY'),
      nodeRun('9303', 'collect', 'FORM', 'RUNNING'),
      nodeRun('9304', 'approval', 'APPROVAL', 'WAITING_APPROVAL'),
      nodeRun('9305', 'notify', 'TOOL', 'RETRY_SCHEDULED'),
      nodeRun('9306', 'archive', 'TOOL', 'FAILED')
    ],
    attempts: [
      {
        attemptId: '9404',
        runId: '9201',
        nodeRunId: '9304',
        nodeKey: 'approval',
        nodeType: 'APPROVAL',
        attemptNo: 1,
        status: 'WAITING_APPROVAL',
        executorType: 'APPROVAL',
        executorRef: 'approval',
        inputDigest: 'input:9304',
        idempotencyKey: 'approval-1',
        deliveryKey: 'approval-1',
        receipt: {},
        result: { policy: { mode: 'ANY' } },
        usage: {},
        error: {},
        createdAt: '2026-08-26T08:04:00Z',
        updatedAt: '2026-08-26T08:04:00Z',
        versionNo: 1
      }
    ],
    tokens: [],
    signalSubscriptions: [],
    approvalTasks: [],
    approvalDecisions: [],
    joinSnapshots: [],
    branchSnapshots: [],
    events: []
  };
}

function nodeRun(
  nodeRunId: string,
  nodeKey: string,
  nodeType: WorkflowRunRuntime['nodeRuns'][number]['nodeType'],
  status: WorkflowRunRuntime['nodeRuns'][number]['status']
): WorkflowRunRuntime['nodeRuns'][number] {
  return {
    nodeRunId,
    runId: '9201',
    nodeKey,
    nodeType,
    status,
    iterationNo: 0,
    iterationPath: 'root',
    inputRefs: {},
    outputRefs: {},
    selectedPorts: [],
    error: {},
    createdAt: '2026-08-26T08:00:00Z',
    updatedAt: '2026-08-26T08:05:00Z',
    versionNo: 1
  };
}
