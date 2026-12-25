import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import {
  decideWorkflowApproval,
  dispatchWorkflowRun,
  getWorkflowRunAttempt,
  getWorkflowRun,
  getWorkflowRunRuntime,
  getWorkflowRunNodeDetail,
  getWorkflowRunSummary,
  getWorkflowRunTemplate,
  getWorkflowRunForm,
  saveWorkflowRunFormDraft,
  submitWorkflowRunForm,
  getWorkflowRunEvents,
  listWorkflowRuns,
  listWorkflowRunAttempts,
  listWorkflowRunNodes
} from './workflowRunApi';

describe('workflowRunApi', () => {
  it.each([undefined, null, 'false', 0])('rejects missing or malformed runtime truncation flag %j', async nodeRunsTruncated => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...runtimeResponse(), nodeRunsTruncated })));
    await expect(getWorkflowRunRuntime('9201')).rejects.toThrow();
  });

  it.each(['attemptsTruncated', 'tokensTruncated', 'approvalDecisionsTruncated'].flatMap(field => [undefined, null, 'false', 0].map(value => ({ field, value }))))('rejects missing or malformed node detail flag $field: $value', async ({ field, value }) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ nodeRun: runtimeResponse().nodeRuns[0], attempts: [], tokens: [], approvalTasks: [], approvalDecisions: [], joinSnapshots: [], branchSnapshots: [], attemptsTruncated: false, tokensTruncated: false, approvalDecisionsTruncated: false, [field]: value })));
    await expect(getWorkflowRunNodeDetail('9201', '9301')).rejects.toThrow();
  });
  it('requires node iteration facts instead of supplying an initial iteration', async () => {
    const current = runtimeResponse();
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...current, nodeRuns: [{ ...current.nodeRuns[0], iterationNo: undefined }] })));
    await expect(getWorkflowRunRuntime('1')).rejects.toThrow();
  });

  it('rejects numeric Long versions rather than guessing the wire format', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...runtimeResponse().run, versionNo: 3 })));
    await expect(getWorkflowRun('9201')).rejects.toThrow();
  });
  it('rejects numeric Long event cursors', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ events: [], nextSequence: 0, hasMore: false })));
    await expect(getWorkflowRunEvents('9201')).rejects.toThrow();
  });

  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it.each([undefined, 'SEQUENTIAL'])('rejects unsupported run mode %s', async mode => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...runtimeResponse().run, flowMode: mode })));
    await expect(getWorkflowRun('9201')).rejects.toThrow();
  });

  it('saves and submits Graph form data at the node run URL with the returned version', async () => {
    const form = { runId: '9201', nodeRunId: '9301', nodeKey: 'collect', nodeName: '收集材料', nodeType: 'FORM', status: 'WAITING_SIGNAL', viewCode: 'collect', actionSchema: {}, formConfig: { formCode: 'collect', schemaVersion: 1, fields: [] }, inputRefs: {}, draftPayload: { name: '初始' }, versionNo: 4, allowedActions: ['VIEW', 'SAVE_DRAFT', 'SUBMIT'], allowedPorts: ['success'] };
    const fetchMock = vi.fn().mockResolvedValueOnce(response(form)).mockResolvedValueOnce(response({ ...form, draftPayload: { name: '修改' }, versionNo: 5 })).mockResolvedValueOnce(response(runtimeResponse().run));
    vi.stubGlobal('fetch', fetchMock);
    const loaded = await getWorkflowRunForm('9201', '9301');
    const saved = await saveWorkflowRunFormDraft('9201', '9301', { data: { name: '修改' }, clientRevision: 'operation-1', expectedVersionNo: loaded.versionNo });
    await submitWorkflowRunForm('9201', '9301', { data: saved.draftPayload, selectedPorts: ['success'], expectedVersionNo: saved.versionNo });
    expect(fetchMock.mock.calls.map(call => call[0])).toEqual(['/api/v1/workflows/runs/9201/nodes/9301/form', '/api/v1/workflows/runs/9201/nodes/9301/draft', '/api/v1/workflows/runs/9201/nodes/9301/submit']);
    expect(JSON.parse(fetchMock.mock.calls[2][1].body)).toEqual({ data: { name: '修改' }, selectedPorts: ['success'], expectedVersionNo: 5 });
    expect(loaded.allowedActions).toEqual(['VIEW', 'SAVE_DRAFT', 'SUBMIT']);
  });

  it('does not substitute a template directory draft when a scoped snapshot is missing', async () => {
    const fetchMock = vi.fn().mockResolvedValue({ ok: false, status: 404, json: async () => ({ success: false, code: 'NOT_FOUND', message: 'snapshot missing' }) });
    vi.stubGlobal('fetch', fetchMock);
    await expect(getWorkflowRunTemplate('9201')).rejects.toThrow('snapshot missing');
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it.each([404, 405])('reports missing summary endpoint %i without substituting the full runtime', async status => {
    const fetchMock = vi.fn().mockResolvedValue({ ok: false, status, json: async () => ({ success: false, code: 'NOT_FOUND', message: 'summary unavailable' }) });
    vi.stubGlobal('fetch', fetchMock);
    await expect(getWorkflowRunSummary('9201')).rejects.toThrow('summary unavailable');
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('loads bounded summary and preserves server action and wait projections', async () => {
    const data = runtimeResponse();
    const projected = { ...data, nodeRunsTruncated: true, summary: { ...data.summary, waitReason: 'WAITING_APPROVAL', nextWakeupAt: '2026-09-07T12:00:00Z' }, approvalTasks: data.approvalTasks.map(task => ({ ...task, allowedActions: ['approve'] })) };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(projected)));
    const summary = await getWorkflowRunSummary('9201');
    expect(summary.summary.waitReason).toBe('WAITING_APPROVAL');
    expect(summary.approvalTasks[0].allowedActions).toEqual(['approve']);
    expect(summary.nodeRunsTruncated).toBe(true);
  });

  it('keeps a timed-out approval visible without offering a new decision', async () => {
    const data = runtimeResponse();
    const task = { ...data.approvalTasks[0], status: 'TIMED_OUT', allowedActions: [] };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...data, approvalTasks: [task] })));
    const summary = await getWorkflowRunSummary('9201');
    expect(summary.approvalTasks[0]).toMatchObject({ status: 'TIMED_OUT', allowedActions: [] });
  });

  it('uses event sequence cursors without converting them to offsets', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response({ events: runtimeResponse().events, nextSequence: '100', hasMore: true }));
    vi.stubGlobal('fetch', fetchMock);
    const result = await getWorkflowRunEvents('9201', 98, 50);
    expect(fetchMock).toHaveBeenCalledWith('/api/v1/workflows/runs/9201/runtime/events?afterSequence=98&limit=50', expect.anything());
    expect(result.nextSequence).toBe(100);
    expect(result.hasMore).toBe(true);
  });

  it('loads workflow run runtime facts', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(runtimeResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const runtime = await getWorkflowRunRuntime('9201');

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/workflows/runs/9201/runtime',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(runtime.run.runId).toBe('9201');
    expect(runtime.nodeRuns[0].nodeType).toBe('FORM');
    expect(runtime.nodeRuns[0].iterationPath).toBe('outer_loop/1');
    expect(runtime.tokens[0].iterationPath).toBe('outer_loop/1');
    expect(runtime.approvalTasks[0].policyMode).toBe('ALL_APPROVE');
    expect(runtime.approvalDecisions[0].decision).toBe('approve');
    expect(runtime.attempts[0].nodeKey).toBe('collect');
    expect(runtime.attempts[0].nodeType).toBe('FORM');
    expect(runtime.attempts[0].inputDigest).toBe('input-digest-1');
    expect(runtime.joinSnapshots[0].expectedEdgeKeys).toEqual(['left->join', 'right->join']);
    expect(runtime.branchSnapshots[0].selectedEdgeKeys).toEqual(['route->left']);
    expect(runtime.summary.hasReadyNode).toBe(true);
  });

  it('lists workflow runs with semantic filters', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response({
      items: [runtimeResponse().run],
      total: "1",
      pageNo: 2,
      pageSize: 10,
      totalPages: "1",
      hasNext: false
    }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const page = await listWorkflowRuns({
      pageNo: 2,
      pageSize: 10,
      flowCode: 'agent-onboarding',
      status: 'ACTIVE',
      createdFrom: '2026-08-26T00:00:00Z',
      createdTo: '2026-08-27T00:00:00Z'
    });

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/workflows/runs?pageNo=2&pageSize=10&flowCode=agent-onboarding&status=ACTIVE&createdFrom=2026-08-26T00%3A00%3A00Z&createdTo=2026-08-27T00%3A00%3A00Z',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(page.items[0].runId).toBe('9201');
    expect(page.pageNo).toBe(2);
  });

  it('loads workflow run attempts and attempt detail', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(runtimeResponse().attempts))
      .mockResolvedValueOnce(response(runtimeResponse().attempts[0]));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const attempts = await listWorkflowRunAttempts('9201');
    const attempt = await getWorkflowRunAttempt('9201', '9401');

    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      '/api/v1/workflows/runs/9201/attempts',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/v1/workflows/runs/9201/attempts/9401',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(attempts[0].inputDigest).toBe('input-digest-1');
    expect(attempt.nodeKey).toBe('collect');
  });

  it('loads workflow run and node list', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(runtimeResponse().run))
      .mockResolvedValueOnce(response(runtimeResponse().nodeRuns));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const run = await getWorkflowRun('9201');
    const nodes = await listWorkflowRunNodes('9201');

    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      '/api/v1/workflows/runs/9201',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/v1/workflows/runs/9201/nodes',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(run.flowCode).toBe('agent-onboarding');
    expect(nodes[0].nodeKey).toBe('collect');
  });

  it('dispatches workflow run with idempotency key', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(runtimeResponse().run));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const run = await dispatchWorkflowRun('9201', 'manual-dispatch-1');

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/workflows/runs/9201/dispatch',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ idempotencyKey: 'manual-dispatch-1' })
      })
    );
    expect(run.runId).toBe('9201');
  });

  it('submits workflow approval decision', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(runtimeResponse().run));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const run = await decideWorkflowApproval('9201', '9304', {
      selectedPorts: ['approve'],
      outputRefs: { decision: 'approve' },
      idempotencyKey: 'approval-9304-approve-1'
    });

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/workflows/runs/9201/nodes/9304/approval/decision',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({
          selectedPorts: ['approve'],
          outputRefs: { decision: 'approve' },
          idempotencyKey: 'approval-9304-approve-1'
        })
      })
    );
    expect(run.runId).toBe('9201');
  });

  it('rejects malformed runtime responses', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response({ run: {}, summary: {} }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(getWorkflowRunRuntime('9201')).rejects.toThrow();
  });
});

function response(data: unknown) {
  return {
    ok: true,
    json: async () => ({ success: true, data })
  };
}

function runtimeResponse() {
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
      startedAt: '2026-08-26T08:00:00Z',
      completedAt: null,
      cancelledAt: null,
      createdAt: '2026-08-26T08:00:00Z',
      updatedAt: '2026-08-26T08:05:00Z',
      versionNo: '3'
    },
    summary: {
      nodeRunStatusCounts: { READY: '1' },
      attemptStatusCounts: { RUNNING: '1' },
      tokenStatusCounts: { ACTIVE: '2' },
      signalSubscriptionStatusCounts: {},
      hasReadyNode: true,
      hasRunningNode: false,
      hasWaitingNode: false,
      hasRetryScheduledNode: false
    },
    nodeRuns: [
      {
        nodeRunId: '9301',
        runId: '9201',
        nodeKey: 'collect',
        nodeType: 'FORM',
        status: 'READY',
        iterationNo: 1,
        iterationPath: 'outer_loop/1',
        inputRefs: {},
        outputRefs: {},
        selectedPorts: [],
        error: {},
        readyAt: '2026-08-26T08:01:00Z',
        startedAt: null,
        completedAt: null,
        createdAt: '2026-08-26T08:00:00Z',
        updatedAt: '2026-08-26T08:01:00Z',
        versionNo: 1
      }
    ],
    attempts: [
      {
        attemptId: '9401',
        runId: '9201',
        nodeRunId: '9301',
        nodeKey: 'collect',
        nodeType: 'FORM',
        attemptNo: 1,
        status: 'RUNNING',
        executorType: 'FORM',
        executorRef: null,
        inputDigest: 'input-digest-1',
        idempotencyKey: 'attempt-1',
        deliveryKey: 'delivery-1',
        asyncJobId: '9501',
        fencingToken: '1',
        leaseUntil: null,
        startedAt: '2026-08-26T08:02:00Z',
        completedAt: null,
        receipt: {},
        result: {},
        usage: {},
        error: {},
        createdAt: '2026-08-26T08:02:00Z',
        updatedAt: '2026-08-26T08:02:00Z',
        versionNo: 1
      }
    ],
    tokens: [
      {
        tokenId: '9601',
        runId: '9201',
        tokenKey: 'token-1',
        sourceNodeRunId: '9300',
        sourceNodeKey: 'start',
        sourcePort: 'success',
        targetNodeKey: 'collect',
        branchGroupKey: null,
        joinEpoch: null,
        iterationNo: 0,
        iterationPath: 'outer_loop/1',
        status: 'ACTIVE',
        payloadRefs: {},
        createdAt: '2026-08-26T08:01:00Z',
        consumedAt: null
      }
    ],
    signalSubscriptions: [],
    approvalTasks: [
      {
        taskId: '9701',
        runId: '9201',
        nodeRunId: '9301',
        attemptId: '9401',
        status: 'ACTIVE',
        policyMode: 'ALL_APPROVE',
        requiredApprovals: 2,
        candidateKeys: ['SYS_USER:1001', 'SYS_USER:1002'],
        policy: { mode: 'ALL' },
        assigneePolicy: { userIds: ['1001', '1002'] },
        decisionSchema: { actions: ['approve', 'reject'] },
        deadlineAt: '2026-08-26T09:01:00Z',
        createdAt: '2026-08-26T08:01:00Z',
        completedAt: null,
        updatedAt: '2026-08-26T08:01:00Z',
        versionNo: 0
      }
    ],
    approvalDecisions: [
      {
        decisionId: '9801',
        runId: '9201',
        approvalTaskId: '9701',
        nodeRunId: '9301',
        attemptId: '9401',
        deciderType: 'SYS_USER',
        deciderId: '1001',
        decision: 'approve',
        outputRefs: { decision: 'approve' },
        selectedPorts: ['approve'],
        decidedAt: '2026-08-26T08:02:00Z',
        createdAt: '2026-08-26T08:02:00Z'
      }
    ],
    joinSnapshots: [
      {
        snapshotId: '9901',
        runId: '9201',
        joinNodeKey: 'join',
        joinActivationKey: 'join:0',
        joinMode: 'ALL',
        requiredArrivals: 2,
        expectedEdgeKeys: ['left->join', 'right->join'],
        frozenAt: '2026-08-26T08:03:00Z'
      }
    ],
    branchSnapshots: [
      {
        snapshotId: '9902',
        runId: '9201',
        branchActivationKey: 'route:0',
        sourceNodeRunId: '9300',
        sourceNodeKey: 'route',
        selectedEdgeKeys: ['route->left'],
        selectedTargetNodeKeys: ['left'],
        createdAt: '2026-08-26T08:02:30Z'
      }
    ],
    events: [
      {
        sequence: '1',
        eventType: 'NODE_READY',
        payload: {},
        occurredAt: '2026-08-26T08:01:00Z'
      }
    ]
  };
}

describe('Graph form write versions', () => {
  it.each([undefined, -1, 1.5, Number.NaN])('rejects invalid expectedVersionNo %s before transport', async expectedVersionNo => {
    const fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);
    await expect(saveWorkflowRunFormDraft('9201', '9301', { data: {}, clientRevision: 'write', expectedVersionNo } as Parameters<typeof saveWorkflowRunFormDraft>[2])).rejects.toThrow();
    await expect(submitWorkflowRunForm('9201', '9301', { data: {}, selectedPorts: [], expectedVersionNo } as Parameters<typeof submitWorkflowRunForm>[2])).rejects.toThrow();
    expect(fetchMock).not.toHaveBeenCalled();
    vi.unstubAllGlobals();
  });
});
