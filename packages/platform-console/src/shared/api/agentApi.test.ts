import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import {
  discoverAgentMcpConnection,
  stageAgentMcpTool,
  getAgentDefinition,
  getAgentMcpConnection,
  getAgentRun,
  getAgentRunReplayReceipt,
  replayAgentRun,
  getAgentStudioDraft,
  deleteAgentStudioDraft,
  findAgentDraftDeletion,
  listAgentStudioResources,
  listAgentStudioSchedules,
  createAgentStudioSchedule,
  setAgentStudioScheduleEnabled,
  saveAgentStudioDraft,
  approveAgentApproval,
  cancelAgentRun,
  createAgentDefinition,
  createAgentDefinitionRelease,
  createAgentMcpConnection,
  createAgentThread,
  getAgentThreadCreationReceipt,
  createAgentThreadRun,
  createAgentSkillDefinition,
  listAgentCapabilities,
  listAgentModelProfiles,
  listAgentDefinitions,
  listAgentRunEvents,
  listAgentRunReplays,
  listAgentRuns,
  listAgentThreads,
  getAgentApprovalPreview,
  getAgentThread,
  getAgentSkill,
  publishAgentSkillRelease,
  getAgentSkillContent,
  getAgentSkillRetirementImpact,
  getAgentSkillOperation,
  submitAgentSkillOperation,
  listAgentSkills,
  listAgentUsage,
  putAgentPolicy,
  putAgentReleaseAlias,
  publishAgentDefinitionRelease
} from './agentApi';

describe('agentApi', () => {
  it('deletes only the specified Studio draft and verifies the exact receipt and next revision', async () => {
    const command = { draftId: '9007199254740993', metadataScope: 'TENANT', expectedVersionNo: '9007199254740994',
      idempotencyKey: 'draft-1', reason: '撤销测试配置' } as const;
    const receipt = { actionId: '55', definitionId: '12', draftId: command.draftId, metadataScope: 'TENANT',
      versionNo: '9007199254740995', idempotencyKey: command.idempotencyKey, occurredAt: '2026-12-12 15:48:00' };
    const fetch = vi.fn().mockResolvedValueOnce(response(receipt));
    vi.stubGlobal('fetch', fetch);
    expect(await deleteAgentStudioDraft('12', command)).toEqual(receipt);
    expect(fetch.mock.calls[0][0]).toBe('/api/v1/agent-definitions/12/studio/draft/delete');
    expect(fetch.mock.calls[0][1].method).toBe('POST');
    expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual(command);
    const intent = { definitionId: '12', draftId: command.draftId, metadataScope: command.metadataScope,
      expectedVersionNo: command.expectedVersionNo, idempotencyKey: command.idempotencyKey };
    fetch.mockResolvedValueOnce(response(receipt));
    expect(await findAgentDraftDeletion(intent)).toEqual(receipt);
    expect(fetch.mock.calls[1][0]).toBe('/api/v1/agent-definitions/12/studio/draft/delete/operations/draft-1?metadataScope=TENANT');
    expect(fetch.mock.calls[1][1].method ?? 'GET').toBe('GET');
    expect(fetch.mock.calls[1][1].cache).toBe('no-store');
    expect(fetch.mock.calls[1][1].body).toBeUndefined();
    for (const patch of [{ definitionId: '22' }, { draftId: '30' }, { metadataScope: 'APP' },
      { versionNo: '9007199254740994' }, { actionId: 10 }, { idempotencyKey: 'draft-2' }]) {
      fetch.mockResolvedValueOnce(response({ ...receipt, ...patch }));
      await expect(deleteAgentStudioDraft('12', command)).rejects.toThrow();
      fetch.mockResolvedValueOnce(response({ ...receipt, ...patch }));
      await expect(findAgentDraftDeletion(intent)).rejects.toThrow();
    }
  });

  it('stages the exact discovered MCP tool and rejects a different or already active candidate', async () => {
    const command: Parameters<typeof stageAgentMcpTool>[1] = {
      snapshotId: '9007199254740993', toolName: 'search', capabilityCode: 'registry.search', capabilityName: 'Search',
      capabilityVersion: 3, requiredPermissions: ['registry:read'], riskLevel: 'READ_ONLY', minimumApprovalMode: 'NONE',
      idempotencyMode: 'IDEMPOTENT', dataClassification: 'INTERNAL', timeoutMillis: '3000',
      maxInputBytes: '4096', maxOutputBytes: '8192'
    };
    const result = { capabilityVersionId: '9007199254740994', capabilityId: '17', capabilityCode: 'registry.search',
      capabilityVersion: 3, status: 'STAGED', contentHash: 'a'.repeat(64) };
    const fetch = vi.fn().mockResolvedValueOnce(response(result));
    vi.stubGlobal('fetch', fetch);
    expect(await stageAgentMcpTool('1201', command)).toEqual(result);
    expect(fetch.mock.calls[0][0]).toBe('/api/v1/agent-mcp-connections/1201/stage-tool');
    expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual(command);
    for (const patch of [{ status: 'ACTIVE' }, { capabilityCode: 'another' }, { capabilityVersion: 4 }, { capabilityVersionId: 11 }]) {
      fetch.mockResolvedValueOnce(response({ ...result, ...patch }));
      await expect(stageAgentMcpTool('1201', command)).rejects.toThrow();
    }
  });

  it('validates the schedule owner, state and exact binding before updating the Studio list', async () => {
    const request = { name: 'Night', aliasName: 'night', cronExpression: '0 0 1 * * ?', timezone: 'Asia/Shanghai',
      input: { text: 'Hi' }, enabled: false };
    const row = { ...request, definitionId: '10', scheduleId: '12', bindingId: '11', status: 'DISABLED', inputSummary: {} };
    const fetch = vi.fn();
    vi.stubGlobal('fetch', fetch);
    fetch.mockResolvedValueOnce(response([row]));
    expect(await listAgentStudioSchedules('10')).toMatchObject([{ bindingId: '11', status: 'DISABLED' }]);
    for (const change of [{ definitionId: '13' }, { status: 'UNKNOWN' }]) {
      fetch.mockResolvedValueOnce(response([{ ...row, ...change }]));
      await expect(listAgentStudioSchedules('10')).rejects.toThrow();
    }
    for (const change of [{ status: 'ENABLED' }, { aliasName: 'day' }]) {
      fetch.mockResolvedValueOnce(response({ ...row, ...change }));
      await expect(createAgentStudioSchedule('10', request)).rejects.toThrow(/回执/);
    }
    for (const change of [{ status: 'ENABLED' }, { bindingId: '17' }]) {
      fetch.mockResolvedValueOnce(response({ ...row, ...change }));
      await expect(setAgentStudioScheduleEnabled('10', '11', false)).rejects.toThrow(/回执/);
    }
    fetch.mockResolvedValueOnce(response(row));
    expect(await setAgentStudioScheduleEnabled('10', '11', false)).toMatchObject({ bindingId: '11' });
  });

  it('rejects foreign releases and aliases and verifies the exact release bound by PUT', async () => {
    const detail = { definition: definitionResponse(), releases: [releaseResponse()], aliases: [aliasResponse()] };
    for (const change of [
      { definition: definitionResponse({ definitionId: '19' }) },
      { releases: [releaseResponse({ metadataScope: 'APP' })] },
      { releases: [releaseResponse({ definitionId: '18' })] },
      { aliases: [{ ...aliasResponse(), definitionId: '18' }] }
    ]) {
      vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...detail, ...change })));
      await expect(getAgentDefinition('1001')).rejects.toThrow(/归属不一致/);
    }
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(aliasResponse())));
    await expect(putAgentReleaseAlias('1001', 'prod', {
      releaseId: '2002', metadataScope: 'TENANT', expectedVersionNo: '5'
    })).rejects.toThrow(/回执/);
  });

  it('loads and saves the current Studio contract without built-in knowledge or memory policies', async () => {
    const content = {
      modelProfileCode: 'planner-safe', modelParameterOverrides: {}, systemInstruction: 'Help with the task.',
      inputMessageClassification: 'INTERNAL', outputMessageClassification: 'INTERNAL', outputSchema: {},
      retentionPolicy: { messageContent: 'P7D', toolArguments: 'P7D', toolResult: 'P7D', approvalFrozenArguments: 'P7D' },
      timingPolicy: { approvalTtl: 'PT5M' }, audiences: ['agent-runtime'], allowedPrincipalTypes: ['SYS_USER'],
      allowedAuthenticationMethods: ['BEARER'], maxModelTurns: 4, maxToolCalls: 8, maxWriteActions: 1,
      maxWallClockMillis: '300000', maxInputTokens: '16000', maxOutputTokens: '2000', maxOutputBytes: '65536',
      minimumRiskLevel: 'READ_ONLY', minimumApprovalMode: 'NONE',
      conversationExperience: { prologue: '', suggestedQuestions: [], suggestReplies: false },
      capabilityBindings: [], skillBindings: []
    };
    const draft = { draftId: '1002', definitionId: '1001', metadataScope: 'APP', persisted: true, content, versionNo: '1' };
    const fetcher = vi.fn().mockResolvedValueOnce(response(draft)).mockResolvedValueOnce(response({ models: [], capabilities: [], skills: [], boundSkills: [] }))
      .mockResolvedValueOnce(response({ ...draft, versionNo: '2' }));
    vi.stubGlobal('fetch', fetcher);
    const loaded = await getAgentStudioDraft('1001');
    expect(loaded.content).toEqual(content);
    expect(await listAgentStudioResources('1001')).toEqual({ models: [], capabilities: [], skills: [], boundSkills: [] });
    expect((await saveAgentStudioDraft('1001', { expectedVersionNo: '1', mutationId: 'draft-edit', content: loaded.content })).versionNo).toBe('2');
    expect(JSON.parse(String(fetcher.mock.calls[2][1].body))).toEqual({ expectedVersionNo: '1', mutationId: 'draft-edit', content });
    expect(fetcher.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/agent-definitions/1001/studio/draft', '/api/v1/agent-definitions/1001/studio/resources', '/api/v1/agent-definitions/1001/studio/draft'
    ]);
  });

  it('preserves skill cursors and batch checks exact release IDs', async () => {
    const skill = { definitionId: '300', releaseId: '301', skillCode: 'first', skillName: 'Alpha', releaseNo: 1,
      metadataScope: 'TENANT', available: false, contentHash: 'hash' };
    const fetcher = vi.fn().mockResolvedValueOnce(response({ models: [], capabilities: [], skills: [], boundSkills: [skill],
      nextSkillDefinitionId: '9007199254740997' }));
    vi.stubGlobal('fetch', fetcher);
    const page = await listAgentStudioResources('1001', {
      afterSkillDefinitionId: '9007199254740996', skillKeyword: 'a b', skillReleaseIds: ['301', '401']
    });
    expect(fetcher.mock.calls[0][0]).toContain('?afterSkillDefinitionId=9007199254740996&skillKeyword=a+b&skillReleaseIds=301&skillReleaseIds=401');
    expect(page.boundSkills).toEqual([skill]);
    expect(page.nextSkillDefinitionId).toBe('9007199254740997');
  });

  it('loads all paginated Agent model options with unchanged item fields', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(response({ items: [{ code: 'first', maxInputTokens: 100, maxOutputTokens: 20 }], total: '2', pageNo: 1, pageSize: 20, totalPages: '2', hasNext: true }))
      .mockResolvedValueOnce(response({ items: [{ code: 'later', maxInputTokens: 200, maxOutputTokens: 30 }], total: '2', pageNo: 2, pageSize: 20, totalPages: '2', hasNext: false }));
    vi.stubGlobal('fetch', fetchMock);
    expect(await listAgentModelProfiles()).toEqual([{ code: 'first', maxInputTokens: 100, maxOutputTokens: 20 }, { code: 'later', maxInputTokens: 200, maxOutputTokens: 30 }]);
    expect(fetchMock.mock.calls.map(call => call[0])).toEqual(['/api/v1/agent-model-profiles?pageNo=1&pageSize=20', '/api/v1/agent-model-profiles?pageNo=2&pageSize=20']);
  });

  it('requires the declared run step collection instead of guessing an empty execution', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ run: runResponse(), result: null, toolCalls: [] })));
    await expect(getAgentRun('6001')).rejects.toThrow();
  });

  it('binds details, steps and event pages to the selected run and passes cancellation to fetch', async () => {
    const step = { stepId: '41', runId: '6002', stepNo: '1', type: 'CONTEXT', status: 'SUCCEEDED',
      createdAt: '2026-09-27T00:00:00Z', versionNo: '1' };
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response({ run: runResponse(), steps: [], toolCalls: [] }))
      .mockResolvedValueOnce(response({ run: runResponse(), steps: [step], toolCalls: [] }))
      .mockResolvedValueOnce(response({ items: [{ eventId: '21', runId: '6002', sequence: '1',
        eventType: 'COMPLETED', createdAt: step.createdAt }] }));
    vi.stubGlobal('fetch', fetchMock);
    const { signal } = new AbortController();
    await expect(getAgentRun('6002', signal)).rejects.toThrow('当前选择不一致');
    await expect(getAgentRun('6001', signal)).rejects.toThrow('步骤或工具调用与当前运行不一致');
    await expect(listAgentRunEvents('6001', { limit: 50 }, signal)).rejects.toThrow('事件与当前运行不一致');
    expect(fetchMock).toHaveBeenCalledTimes(3);
    for (const [, options] of fetchMock.mock.calls) expect(options).toMatchObject({ cache: 'no-store', signal });
  });

  it('reads only the original thread receipt and rejects a different definition or a lossy identifier', async () => {
    const request = { definitionId: '9007199254740993', aliasCode: 'prod', idempotencyKey: 'agent-thread:A&B' };
    const receipt = { threadId: '9007199254740995', agentDefinitionId: request.definitionId };
    const fetchMock = vi.fn().mockResolvedValueOnce(response(receipt)).mockResolvedValueOnce(response(null))
      .mockResolvedValueOnce(response({ ...receipt, agentDefinitionId: '9007199254740992' }))
      .mockResolvedValueOnce(response({ ...receipt, threadId: 123 }));
    vi.stubGlobal('fetch', fetchMock);
    const { signal } = new AbortController();
    await expect(getAgentThreadCreationReceipt(request, signal)).resolves.toBe(receipt.threadId);
    const [url, options] = fetchMock.mock.calls[0];
    expect(url).toContain('/agent-threads/receipt?definitionId=9007199254740993&aliasCode=prod&idempotencyKey=agent-thread%3AA%26B');
    expect(options).toMatchObject({ cache: 'no-store', signal });
    expect(options.method ?? 'GET').toBe('GET');
    await expect(getAgentThreadCreationReceipt(request)).resolves.toBeNull();
    await expect(getAgentThreadCreationReceipt(request)).rejects.toThrow('与原定义不一致');
    await expect(getAgentThreadCreationReceipt(request)).rejects.toThrow();
    await expect(getAgentThreadCreationReceipt({ ...request, definitionId: '0' })).rejects.toThrow();
    expect(fetchMock).toHaveBeenCalledTimes(4);
  });

  it('checks a replay receipt with only a no-store GET and validates the source and submission mode', async () => {
    const replay = { replayId: '23', sourceRunId: '9007199254740992', replayRunId: '9007199254740993',
      mode: 'REPLAY', requestedByType: 'SYS_USER', requestedById: '41', createdAt: '2026-09-27T00:00:00Z' };
    const fetchMock = vi.fn().mockResolvedValueOnce(response(replay)).mockResolvedValueOnce(response(null))
      .mockResolvedValueOnce(response(replay)).mockResolvedValueOnce(response(replay));
    vi.stubGlobal('fetch', fetchMock);
    const { signal } = new AbortController();
    const key = 'debug-replay:1:A&B';
    await expect(getAgentRunReplayReceipt(replay.sourceRunId, key, signal)).resolves.toMatchObject(replay);
    const [url, options] = fetchMock.mock.calls[0];
    expect(url).toContain('/agent-runs/9007199254740992/replays/receipt?idempotencyKey=debug-replay%3A1%3AA%26B');
    expect(options).toMatchObject({ cache: 'no-store', signal });
    expect(options.method ?? 'GET').toBe('GET');
    await expect(getAgentRunReplayReceipt(replay.sourceRunId, key)).resolves.toBeNull();
    await expect(getAgentRunReplayReceipt(replay.replayRunId, key)).rejects.toThrow('与原运行不一致');
    await expect(replayAgentRun(replay.sourceRunId, { idempotencyKey: key, content: 'fork' })).rejects.toThrow('重放方式');
  });

  it('accepts either end of a replay relationship while rejecting unrelated and self links', async () => {
    const replay = { replayId: '23', sourceRunId: '9007199254740992', replayRunId: '9007199254740993',
      mode: 'REPLAY', requestedByType: 'SYS_USER', requestedById: '41', createdAt: '2026-09-27T00:00:00Z' };
    vi.stubGlobal('fetch', vi.fn()
      .mockResolvedValueOnce(response([replay]))
      .mockResolvedValueOnce(response([replay]))
      .mockResolvedValueOnce(response([replay]))
      .mockResolvedValueOnce(response([{ ...replay, replayRunId: replay.sourceRunId }])));
    await expect(listAgentRunReplays(replay.sourceRunId)).resolves.toMatchObject([replay]);
    await expect(listAgentRunReplays(replay.replayRunId)).resolves.toMatchObject([replay]);
    await expect(listAgentRunReplays('9007199254740994')).rejects.toThrow('重放记录与当前运行不一致');
    await expect(listAgentRunReplays(replay.sourceRunId)).rejects.toThrow('重放运行与原运行不能相同');
  });
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('parses accepted native results and CONTEXT observations with exact string IDs', async () => {
    const result = { resultId: '9007199254740996', runId: '6001', finalMessageId: '9007199254740993',
      modelObservationId: '9007199254740994', stateRevision: '9007199254740995', finalDigest: 'a'.repeat(64), acceptedAt: '2026-09-27T00:00:00Z' };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ run: runResponse({ status: 'SUCCEEDED' }), result,
      steps: [{ stepId: '9007199254740997', runId: '6001', stepNo: '1', type: 'CONTEXT', status: 'SUCCEEDED', createdAt: result.acceptedAt, versionNo: '1' }], toolCalls: [] })));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const detail = await getAgentRun('6001');
    expect(detail.result).toEqual(result);
    expect(detail.steps[0].type).toBe('CONTEXT');
    expect(detail).not.toHaveProperty('checkpoint');
  });

  it('keeps waiting and cancelled runs free of invented result or checkpoint facts', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(response({ run: runResponse({ status: 'WAITING_APPROVAL' }), steps: [], toolCalls: [] }))
      .mockResolvedValueOnce(response({ run: runResponse({ status: 'CANCEL_REQUESTED' }), changed: true }));
    vi.stubGlobal('fetch', fetchMock); setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const detail = await getAgentRun('6001');
    expect(detail.result).toBeUndefined();
    expect(detail).not.toHaveProperty('checkpoint');
    expect(await cancelAgentRun('6001', 'cancel')).not.toHaveProperty('checkpoint');
  });

  it.each([{ runId: 'other-run' }, { finalMessageId: 9007199254740992 }])('rejects invalid accepted result associations or numeric IDs: %j', async (patch) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ run: runResponse({ status: 'SUCCEEDED' }), steps: [], toolCalls: [],
      result: { resultId: '90', runId: '6001', finalMessageId: '9007199254740993', modelObservationId: '92', stateRevision: '1', finalDigest: 'a'.repeat(64), acceptedAt: '2026-09-27T00:00:00Z', ...patch } })));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    await expect(getAgentRun('6001')).rejects.toThrow();
  });

  it.each([undefined, null, 'false', 0])('rejects missing or malformed current MCP discovery flag %j', async discoveryCurrent => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ connectionId: '1201', connectionCode: 'registry', connectionName: 'Registry', transport: 'STREAMABLE_HTTP', endpointUri: 'https://mcp.example.com/mcp', credentialBindings: [], status: 'ACTIVE', versionNo: '0', createdAt: '2026-09-08T08:00:00Z', discoveryCurrent })));
    await expect(getAgentMcpConnection('1201')).rejects.toThrow();
  });

  it('calls real MCP discovery and retains authoritative contents and health', async () => {
    const snapshot = { snapshotId: '9007199254740993', connectionId: '1201', snapshotNo: 2,
      discoveryStatus: 'SUCCEEDED', discoveredAt: '2026-09-08T08:00:00Z', connectionVersionNo: '0',
      toolsPayload: [{ name: 'search', inputSchema: { type: 'object' } }], resourcesPayload: [], promptsPayload: [],
      resourceTemplatesPayload: [{ name: 'Guide', uriTemplate: 'context://guide/{topic}' }] };
    const fetchMock = vi.fn().mockResolvedValueOnce(response(snapshot)).mockResolvedValueOnce(response({
      connectionId: '1201', connectionCode: 'registry', connectionName: 'Registry', transport: 'STREAMABLE_HTTP',
      endpointUri: 'https://mcp.example.com/mcp', credentialBindings: [], egressPolicy: { allowedHosts: ['mcp.example.com'] },
      status: 'ACTIVE', versionNo: '9007199254740994', createdAt: '2026-09-08T08:00:00Z',
      recentDiscovery: snapshot, discoveryCurrent: true
    }));
    vi.stubGlobal('fetch', fetchMock); setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const discovery = await discoverAgentMcpConnection('1201');
    expect(discovery.connectionVersionNo).toBe('0');
    expect(discovery.toolsPayload).toEqual(snapshot.toolsPayload);
    expect(discovery.resourceTemplatesPayload).toEqual(snapshot.resourceTemplatesPayload);
    expect(fetchMock.mock.calls[0]).toEqual(['/api/v1/agent-mcp-connections/1201/discover', expect.objectContaining({ method: 'POST' })]);
    expect(fetchMock.mock.calls[0][1].body).toBeUndefined();
    const connection = await getAgentMcpConnection('1201');
    expect(connection.recentDiscovery?.snapshotId).toBe('9007199254740993');
    expect(connection.recentDiscovery?.resourceTemplatesPayload).toEqual(snapshot.resourceTemplatesPayload);
    expect(connection.discoveryCurrent).toBe(true);
    expect(connection.egressPolicy).toEqual({ allowedHosts: ['mcp.example.com'] });
  });

  it.each(['HTTP_SSE', 'UNKNOWN'])('rejects unknown MCP transport %s instead of opening a compatible editor', async (transport) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({
      connectionId: '1201', connectionCode: 'registry', connectionName: 'Registry', transport,
      endpointUri: 'https://mcp.example.com/mcp', credentialBindings: [],
      status: 'DISABLED', versionNo: '1', createdAt: '2026-09-08T08:00:00Z'
    })));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    await expect(getAgentMcpConnection('1201')).rejects.toThrow('Invalid MCP transport');
  });

  it('requests the shared APP Skill catalog explicitly while preserving the tenant default URL', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response({ items: [skillResponse()] }));
    vi.stubGlobal('fetch', fetchMock); setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    await listAgentSkills({ metadataScope: 'APP', pageSize: 5, afterDefinitionId: '99' });
    expect(fetchMock.mock.calls[0][0]).toBe('/api/v1/agent-skills?pageSize=5&afterDefinitionId=99&metadataScope=APP');
    await listAgentSkills({ pageSize: 5 });
    expect(fetchMock.mock.calls[1][0]).toBe('/api/v1/agent-skills?pageSize=5');
  });

  it('loads agent catalog pages with cursor semantics', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response({ items: [definitionResponse()], nextDefinitionId: '1001' }))
      .mockResolvedValueOnce(response({ items: [skillResponse()], nextDefinitionId: null }))
      .mockResolvedValueOnce(response({ items: [capabilityResponse()], nextCapabilityVersionId: null }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const definitions = await listAgentDefinitions({ pageSize: 10, afterDefinitionId: '999' });
    const skills = await listAgentSkills({ pageSize: 5 });
    const capabilities = await listAgentCapabilities({ metadataScope: 'TENANT', pageSize: 20 });

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/agents?pageSize=10&afterDefinitionId=999',
      '/api/v1/agent-skills?pageSize=5',
      '/api/v1/agent-capabilities?metadataScope=TENANT&pageSize=20'
    ]);
    expect(definitions.items[0]?.definitionId).toBe('1001');
    expect(skills.items[0]?.skillCode).toBe('workflow-basics');
    expect(capabilities.items[0]?.executionTarget).toBe('SANDBOX');
  });

  it('preserves owned thread cursors and audited approval preview eligibility', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response({ items: [threadResponse()], nextBeforeThreadId: '3001' }))
      .mockResolvedValueOnce(response({
        detail: { approval: approvalResponse(), decisions: [] },
        capabilityCode: 'task.update', capabilityVersion: '9007199254740993',
        requesterType: 'SYS_USER', requesterId: '999', arguments: { title: 'Example', token: '[MASKED]' },
        argumentsAvailable: true, previewTruncated: true, canDecide: false,
        decisionUnavailableReason: 'APPROVAL_SELF_DECISION_FORBIDDEN'
      }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const threads = await listAgentThreads({ beforeThreadId: '4000', limit: 20 });
    const preview = await getAgentApprovalPreview('8001');
    expect(threads.nextBeforeThreadId).toBe('3001');
    expect(preview).toMatchObject({
      capabilityVersion: '9007199254740993', requesterId: '999',
      previewTruncated: true, canDecide: false,
      decisionUnavailableReason: 'APPROVAL_SELF_DECISION_FORBIDDEN'
    });
    expect(fetchMock.mock.calls[0]?.[0]).toBe('/api/v1/agent-threads?beforeThreadId=4000&limit=20');
    expect(fetchMock.mock.calls[1]).toEqual([
      '/api/v1/agent-approvals/8001/preview', expect.objectContaining({ cache: 'no-store' })
    ]);
  });

  it('reads the authoritative latest run ID without losing integer precision', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...threadResponse(), latestRunId: '9007199254740993' })));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    expect((await getAgentThread('3001')).latestRunId).toBe('9007199254740993');
  });

  it('rejects mismatched Skill owners, ambiguous versions and stale publication receipts', async () => {
    const definition = skillResponse();
    const release = { definitionId: definition.definitionId, releaseId: '9007199254740995', metadataScope: 'TENANT',
      status: 'ACTIVE', versionNo: '5', releaseNo: 1, bodyAvailable: true, bodyBytes: 1,
      createdAt: definition.createdAt, skillDependencies: [], capabilityDependencies: [] };
    const fetcher = vi.fn();
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    for (const data of [
      { definition: { ...definition, definitionId: '31' }, releases: [] },
      { definition, releases: [{ ...release, metadataScope: 'APP' }] },
      { definition, releases: [{ ...release, definitionId: '31' }] },
      { definition, releases: [release, release] }
    ]) {
      fetcher.mockResolvedValueOnce(response(data));
      await expect(getAgentSkill(definition.definitionId)).rejects.toThrow();
    }
    const publish = () => publishAgentSkillRelease(definition.definitionId, release.releaseId, {
      metadataScope: 'TENANT', expectedVersionNo: '4'
    });
    for (const change of [{ definitionId: '31' }, { releaseId: '99' }, { metadataScope: 'APP' }, { versionNo: '4' }, { status: 'STAGED' }]) {
      fetcher.mockResolvedValueOnce(response({ ...release, ...change }));
      await expect(publish()).rejects.toThrow();
    }
    fetcher.mockResolvedValueOnce(response(release));
    expect(await publish()).toMatchObject(release);
  });

  it('binds an uncached retirement check to the requested scope and exact string IDs', async () => {
    const reference = { metadataScope: 'APP', resourceType: 'AGENT_RELEASE', resourceCode: 'guide', versionId: '9007199254740995',
      status: 'ACTIVE', blocking: true, inFlight: false, depth: 2 };
    const impact = {
      definitionId: '1001', releaseId: '9007199254740993', metadataScope: 'APP', status: 'ACTIVE',
      versionNo: '4', canRetire: false, canAbandon: false, hasOtherBlockers: true, references: [reference],
      pageNo: 1, pageSize: 20, total: '1', blockingTotal: '1', inFlightTotal: '0', hasNext: false
    };
    const fetcher = vi.fn().mockResolvedValueOnce(response(impact));
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const target = { definitionId: '1001', releaseId: impact.releaseId, metadataScope: 'APP', action: 'RETIRE', expectedVersionNo: '4' } as const;
    const check = () => getAgentSkillRetirementImpact(target, 1);
    expect(await check()).toEqual(impact);
    expect(fetcher.mock.calls[0]).toEqual(['/api/v1/agent-skills/1001/releases/9007199254740993/retirement-impact?metadataScope=APP&pageNo=1&pageSize=20',
      expect.objectContaining({ cache: 'no-store' })]);
    for (const invalid of [
      { metadataScope: 'TENANT' }, { releaseId: '2' }, { definitionId: '2' }, { versionNo: 4 },
      { total: 1 }, { blockingTotal: 1 }, { blockingTotal: '0' }, { inFlightTotal: '2' }, { hasNext: true }, { total: '0' }, { pageNo: 2 }, { references: [{ ...reference, depth: 0 }] },
      { canRetire: true }, { hasOtherBlockers: 'false' }, { references: [{ ...reference, versionId: 10 }] }
    ]) {
      fetcher.mockResolvedValueOnce(response({ ...impact, ...invalid }));
      await expect(check()).rejects.toThrow();
    }
  });

  it('checks abandonment separately and rejects an inconsistent or incomplete decision', async () => {
    const target = { definitionId: '71', releaseId: '101', metadataScope: 'TENANT', action: 'ABANDON', expectedVersionNo: '4' } as const;
    const review = { ...target, status: 'STAGED', versionNo: '4', canAbandon: true, canRetire: false, hasOtherBlockers: false,
      pageNo: 1, pageSize: 20, total: '0', blockingTotal: '0', inFlightTotal: '0', hasNext: false, references: [] };
    const fetcher = vi.fn().mockResolvedValueOnce(response(review));
    vi.stubGlobal('fetch', fetcher);
    const check = () => getAgentSkillRetirementImpact(target, 1);
    expect(await check()).toMatchObject({ canAbandon: true, canRetire: false });
    expect(fetcher.mock.calls[0]).toEqual(['/api/v1/agent-skills/71/releases/101/abandonment-impact?metadataScope=TENANT&pageNo=1&pageSize=20',
      expect.objectContaining({ cache: 'no-store' })]);
    for (const change of [{ hasOtherBlockers: true }, { status: 'ACTIVE' }, { canRetire: true }, { canAbandon: undefined }]) {
      fetcher.mockResolvedValueOnce(response({ ...review, ...change }));
      await expect(check()).rejects.toThrow();
    }
  });

  it('separates emergency preflight from ordinary retirement even when dependencies block normal use', async () => {
    const target = { definitionId: '71', releaseId: '101', metadataScope: 'TENANT', action: 'SECURITY_RETIRE', expectedVersionNo: '4' } as const;
    const fetcher = vi.fn().mockResolvedValueOnce(response({
      definitionId: '71', releaseId: '101', metadataScope: 'TENANT', status: 'ACTIVE', versionNo: '4',
      canRetire: true, canAbandon: false, hasOtherBlockers: true, pageNo: 2, pageSize: 20, total: '21', blockingTotal: '7', inFlightTotal: '2', hasNext: false,
      references: [{ metadataScope: 'TENANT', resourceType: 'AGENT_RUN', resourceCode: 'run', versionId: '301',
        status: 'RUNNING', blocking: true, inFlight: true, depth: 4 }]
    }));
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const page = await getAgentSkillRetirementImpact(target, 2);
    expect(page.references[0]).toMatchObject({ depth: 4, inFlight: true, blocking: true });
    expect(fetcher.mock.calls[0][0]).toBe('/api/v1/agent-skills/71/releases/101/security-retirement-impact?metadataScope=TENANT&pageNo=2&pageSize=20');
    fetcher.mockResolvedValueOnce(response({ ...page, total: '20', references: [] }));
    await expect(getAgentSkillRetirementImpact(target, 2)).rejects.toThrow(/重新检查/);
    await expect(getAgentSkillRetirementImpact(target, 2147483648)).rejects.toThrow();
    expect(fetcher).toHaveBeenCalledTimes(2);
  });

  it.each([
    ['ABANDON', 'releases/9007199254740995/abandon'],
    ['RETIRE', 'releases/9007199254740995/retire'],
    ['SECURITY_RETIRE', 'releases/9007199254740995/security-retire'],
    ['DELETE_EMPTY', 'delete-empty']
  ] as const)('submits %s once with exact owner and reconciles only the same operation', async (action, path) => {
    const releaseId = action === 'DELETE_EMPTY' ? undefined : '9007199254740995';
    const request = { definitionId: '71', releaseId, action, metadataScope: 'TENANT' as const,
      expectedVersionNo: '4', reason: '  维护窗口  ', idempotencyKey: 'skill-x.1' };
    const receipt = { definitionId: '71', releaseId, metadataScope: 'TENANT', idempotencyKey: 'skill-x.1',
      action, operationId: '9007199254740996', status: action === 'ABANDON' ? 'ABANDONED' : releaseId ? 'RETIRED' : 'DELETED', versionNo: '5', occurredAt: '2026-12-12T12:00:00Z' };
    const fetcher = vi.fn().mockResolvedValueOnce(response(receipt)).mockResolvedValueOnce(response(receipt));
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    expect(await submitAgentSkillOperation(request)).toEqual(receipt);
    expect(fetcher.mock.calls[0][0]).toBe('/api/v1/agent-skills/71/' + path);
    expect(JSON.parse(fetcher.mock.calls[0][1].body)).toEqual({
      metadataScope: 'TENANT', expectedVersionNo: '4', reason: '维护窗口', idempotencyKey: 'skill-x.1'
    });
    expect(await getAgentSkillOperation(request)).toEqual(receipt);
    expect(fetcher.mock.calls[1]).toEqual(['/api/v1/agent-skills/operations/skill-x.1?metadataScope=TENANT', expect.objectContaining({ cache: 'no-store' })]);
    for (const change of [{ operationId: 1 }, { versionNo: '6' }, { idempotencyKey: 'other' }, { releaseId: '11' }, { metadataScope: 'APP' },
      { definitionId: '99' }, { status: 'UNKNOWN' }, { action: 'OTHER' }]) {
      fetcher.mockResolvedValueOnce(response({ ...receipt, ...change }));
      await expect(getAgentSkillOperation(request)).rejects.toThrow();
    }
    await expect(submitAgentSkillOperation({ ...request, reason: '   ' })).rejects.toThrow();
    await expect(submitAgentSkillOperation({ ...request, idempotencyKey: '../bad' })).rejects.toThrow();
    expect(fetcher.mock.calls.filter(call => call[1].method === 'POST')).toHaveLength(1);
  });

  it('loads the exact Skill content separately without caching or altering body formatting', async () => {
    const body = '  # Published guide\n\nKeep formatting.\n';
    const fetchMock = vi.fn().mockResolvedValue(response({ definitionId: '1001', releaseId: '9007199254740993',
      releaseNo: 2, contentHash: 'a'.repeat(64), body,
      resourceRefs: [{ type: 'MCP_RESOURCE', connectionCode: 'registry', uri: 'resource://guide', required: true }],
      applicability: { match: { task: 'review' } } }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const content = await getAgentSkillContent('1001', '9007199254740993');
    expect(content.body).toBe(body);
    expect(content.releaseId).toBe('9007199254740993');
    expect(content.resourceRefs).toHaveLength(1);
    expect(fetchMock.mock.calls[0]).toEqual(['/api/v1/agent-skills/1001/releases/9007199254740993/content',
      expect.objectContaining({ cache: 'no-store' })]);
  });

  it('creates definition, release, publish and alias requests without app tenant or user authority fields', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response({ definition: definitionResponse(), releases: [], aliases: [] }))
      .mockResolvedValueOnce(response(releaseResponse()))
      .mockResolvedValueOnce(response(releaseResponse({ status: 'ACTIVE', versionNo: '2' })))
      .mockResolvedValueOnce(response(aliasResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await createAgentDefinition({
      metadataScope: 'TENANT',
      code: 'support-agent',
      name: 'Support Agent',
      description: 'Support assistant'
    });
    await createAgentDefinitionRelease('1001', createReleaseRequest());
    await publishAgentDefinitionRelease('1001', '2001', { metadataScope: 'TENANT', expectedVersionNo: '1' });
    await putAgentReleaseAlias('1001', 'prod', { metadataScope: 'TENANT', releaseId: '2001', expectedVersionNo: '0' });

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/agents',
      '/api/v1/agents/1001/releases',
      '/api/v1/agents/1001/releases/2001/publish',
      '/api/v1/agents/1001/aliases/prod'
    ]);
    const bodies = fetchMock.mock.calls.map(([, init]) => JSON.parse(String(init?.body)));
    expect(bodies[0]).toMatchObject({ metadataScope: 'TENANT', code: 'support-agent' });
    expect(bodies[1]).toMatchObject({ modelProfileCode: 'planner-safe', maxWallClockMillis: '300000' });
    expect(bodies[2]).toEqual({ metadataScope: 'TENANT', expectedVersionNo: '1' });
    expect(bodies[3]).toEqual({ metadataScope: 'TENANT', releaseId: '2001', expectedVersionNo: '0' });
    bodies.forEach((body) => {
      expect(body).not.toHaveProperty('appId');
      expect(body).not.toHaveProperty('tenantId');
      expect(body).not.toHaveProperty('userId');
    });
  });

  it('rejects a created thread belonging to a different definition before sending a message', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...threadResponse(), agentDefinitionId: '1002' })));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    await expect(createAgentThread({ definitionId: '1001', aliasCode: 'prod', idempotencyKey: 'thread-1' }))
      .rejects.toThrow(/会话.*定义/);
  });

  it('submits real agent thread runs and cancellation with idempotency keys', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(threadResponse()))
      .mockResolvedValueOnce(response({
        threadId: '3001',
        inputMessageId: '4001',
        runId: '6001',
        asyncJobId: '7001',
        messageSequence: '1',
        status: 'QUEUED',
        threadCreated: false,
        idempotentReplay: false
      }))
      .mockResolvedValueOnce(response({ run: runResponse({ status: 'CANCEL_REQUESTED' }), changed: true }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await createAgentThread({ definitionId: '1001', aliasCode: 'prod', idempotencyKey: 'thread-1' });
    await createAgentThreadRun('3001', { content: { text: '继续处理' }, idempotencyKey: 'run-1' });
    await cancelAgentRun('6001', 'cancel-1');

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/agent-threads',
      '/api/v1/agent-threads/3001/runs',
      '/api/v1/agent-runs/6001/cancel'
    ]);
    expect(JSON.parse(String(fetchMock.mock.calls[1]?.[1]?.body))).toEqual({
      content: { text: '继续处理' },
      idempotencyKey: 'run-1'
    });
    expect(JSON.parse(String(fetchMock.mock.calls[2]?.[1]?.body))).toEqual({ idempotencyKey: 'cancel-1' });
  });

  it('covers governance and integration mutations with safe JSON payloads', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response({ items: [runResponse()], nextRunId: null }))
      .mockResolvedValueOnce(response({ rows: [usageRowResponse()] }))
      .mockResolvedValueOnce(response({ detail: { approval: approvalResponse(), decisions: [] }, changed: true, idempotentReplay: false }))
      .mockResolvedValueOnce(response(policyResponse()))
      .mockResolvedValueOnce(response({ definition: skillResponse(), releases: [] }))
      .mockResolvedValueOnce(response(mcpConnectionResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await listAgentRuns({ status: ['RUNNING', 'WAITING_APPROVAL'], limit: 20, beforeRunId: '7000' });
    await listAgentUsage({ definitionId: '1001', capabilityCode: 'platform.todo.list-own-open', capabilityVersion: '1', limit: 50 });
    await approveAgentApproval('8001', { decisionEventId: 'decision-1', safeReason: '已确认可执行' });
    await putAgentPolicy('TENANT', undefined, {
      executionEnabled: true,
      maxModelTurns: 6,
      maxToolCalls: 8,
      maxWriteActions: 1,
      maxWallClockMillis: '300000',
      maxInputTokens: '64000',
      maxOutputTokens: '8000',
      maxOutputBytes: '524288',
      minimumRiskLevel: 'BUSINESS_MUTATION',
      minimumApprovalMode: 'DUAL',
      expectedVersion: '1'
    });
    await createAgentSkillDefinition({ metadataScope: 'TENANT', code: 'workflow-basics', name: 'Workflow Basics', description: 'Workflow guide' });
    await createAgentMcpConnection({
      code: 'hk-registry',
      name: 'HK Registry',
      description: 'Registry MCP',
      transport: 'STREAMABLE_HTTP',
      endpointUri: 'https://mcp.example.com/mcp',
      credentialBindings: [{ header: 'api-token', scheme: 'API_KEY', credentialId: '8710' }],
      egressPolicy: { allowHosts: ['mcp.example.com'] }
    });

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/agent-runs?status=RUNNING&status=WAITING_APPROVAL&beforeRunId=7000&limit=20',
      '/api/v1/agent-usage?definitionId=1001&capabilityCode=platform.todo.list-own-open&capabilityVersion=1&limit=50',
      '/api/v1/agent-approvals/8001/approve',
      '/api/v1/agent-policies/TENANT',
      '/api/v1/agent-skills',
      '/api/v1/agent-mcp-connections'
    ]);
    expect(JSON.parse(String(fetchMock.mock.calls[5]?.[1]?.body))).toMatchObject({
      credentialBindings: [{ header: 'api-token', scheme: 'API_KEY', credentialId: '8710' }],
      egressPolicy: { allowHosts: ['mcp.example.com'] }
    });
  });
});

function response(data: unknown) {
  return {
    ok: true,
    json: async () => ({ success: true, data })
  };
}

function definitionResponse(overrides: Record<string, unknown> = {}) {
  return {
    definitionId: '1001',
    metadataScope: 'TENANT',
    code: 'support-agent',
    name: 'Support Agent',
    description: 'Support assistant',
    status: 'ACTIVE',
    lastReleaseNo: 1,
    studioAvailable: true,
    previewAvailable: false,
    versionNo: '3',
    createdAt: '2026-08-29T08:00:00Z',
    updatedAt: '2026-08-29T08:00:00Z',
    ...overrides
  };
}

function releaseResponse(overrides: Record<string, unknown> = {}) {
  return {
    releaseId: '2001',
    definitionId: '1001',
    metadataScope: 'TENANT',
    releaseNo: 1,
    status: 'STAGED',
    content: {
      modelProfileCode: 'planner-safe',
      requiredProviderCapabilities: ['MULTI_MESSAGE'],
      inputMessageClassification: 'CONFIDENTIAL',
      outputMessageClassification: 'INTERNAL',
      outputSchemaDigest: 'c'.repeat(64),
      retentionPolicy: {
        messageContent: 'P7D',
        toolArguments: 'P7D',
        toolResult: 'P7D',
        approvalFrozenArguments: 'P7D'
      },
      timingPolicy: { approvalTtl: 'PT5M' },
      audiences: ['agent-runtime'],
      allowedPrincipalTypes: ['SYS_USER'],
      allowedAuthenticationMethods: ['BEARER'],
      maxModelTurns: 4,
      maxToolCalls: 8,
      maxWriteActions: 1,
      maxWallClockMillis: '300000',
      maxInputTokens: '16000',
      maxOutputTokens: '2000',
      maxOutputBytes: '65536',
      minimumRiskLevel: 'READ_ONLY',
      minimumApprovalMode: 'NONE',
      systemInstructionPresent: true,
      systemInstructionBytes: 20,
      systemInstructionDigest: 'd'.repeat(64)
    },
    capabilityBindings: [],
    skillBindings: [],
    idempotencyKey: 'release-1',
    requestHash: 'e'.repeat(64),
    contentHash: 'f'.repeat(64),
    createdBy: '501',
    createdAt: '2026-08-29T08:00:00Z',
    versionNo: '1',
    ...overrides
  };
}

function aliasResponse() {
  return {
    aliasId: '9001',
    definitionId: '1001',
    aliasCode: 'prod',
    releaseId: '2001',
    status: 'ACTIVE',
    createdAt: '2026-08-29T08:00:00Z',
    versionNo: '1'
  };
}

function createReleaseRequest() {
  return {
    metadataScope: 'TENANT' as const,
    systemInstruction: '仅执行授权任务',
    modelProfileCode: 'planner-safe',
    inputMessageClassification: 'CONFIDENTIAL' as const,
    outputMessageClassification: 'INTERNAL' as const,
    outputSchema: { type: 'object' },
    retentionPolicy: {
      messageContent: 'P7D',
      toolArguments: 'P7D',
      toolResult: 'P7D',
      approvalFrozenArguments: 'P7D'
    },
    timingPolicy: { approvalTtl: 'PT5M' },
    capabilityRefs: [{ capabilityCode: 'platform.todo.list-own-open', capabilityVersion: 1 }],
    skillRefs: [],
    audiences: ['agent-runtime'],
    allowedPrincipalTypes: ['SYS_USER' as const],
    allowedAuthenticationMethods: ['BEARER' as const],
    maxModelTurns: 4,
    maxToolCalls: 8,
    maxWriteActions: 1,
    maxWallClockMillis: '300000',
    maxInputTokens: '16000',
    maxOutputTokens: '2000',
    maxOutputBytes: '65536',
    minimumRiskLevel: 'READ_ONLY' as const,
    minimumApprovalMode: 'NONE' as const,
    idempotencyKey: 'release-1'
  };
}

function capabilityResponse() {
  return {
    capabilityVersionId: '5001',
    metadataScope: 'TENANT',
    capabilityCode: 'saasforge.sandbox.run-code',
    capabilityVersion: 1,
    executionTarget: 'SANDBOX',
    status: 'ACTIVE',
    dataClassification: 'INTERNAL',
    requiredPermissions: ['sandbox:execution:run'],
    allowedPrincipalTypes: ['SYS_USER'],
    allowedAuthenticationMethods: ['BEARER'],
    audiences: ['agent-runtime'],
    riskLevel: 'REVERSIBLE_WRITE',
    minimumApprovalMode: 'SINGLE',
    idempotencyMode: 'IDEMPOTENCY_KEY_REQUIRED',
    timeoutMillis: '30000',
    maxInputBytes: '4096',
    maxOutputBytes: '65536',
    contentHash: 'a'.repeat(64),
    publishedAt: '2026-08-29T08:00:00Z'
  };
}

function runResponse(overrides: Record<string, unknown> = {}) {
  return {
    runId: '6001',
    threadId: '3001',
    agentReleaseId: '2001',
    inputMessageId: '4001',
    asyncJobId: '7001',
    status: 'RUNNING',
    currentStepId: '8001',
    approvalNeeded: false,
    lastEventSequence: '2',
    finalMessageId: null,
    safeErrorCode: null,
    createdAt: '2026-08-29T08:00:00Z',
    deadlineAt: '2026-08-29T08:05:00Z',
    startedAt: '2026-08-29T08:00:01Z',
    terminalAt: null,
    traceId: 'trace-agent',
    versionNo: '1',
    ...overrides
  };
}

function threadResponse() {
  return {
    threadId: '3001',
    agentDefinitionId: '1001',
    agentReleaseId: '2001',
    creatorPrincipalType: 'SYS_USER',
    creatorPrincipalId: '501',
    authenticationMethod: 'BEARER',
    lastMessageSequence: '0',
    createdAt: '2026-08-29T08:00:00Z',
    versionNo: '1',
    idempotentReplay: false
  };
}

function approvalResponse() {
  return {
    approvalId: '8001',
    runId: '6001',
    stepId: '8002',
    toolCallId: '8003',
    asyncJobId: '7001',
    mode: 'SINGLE',
    riskLevel: 'REVERSIBLE_WRITE',
    frozenArgumentDigest: 'digest',
    status: 'PENDING',
    requiredDecisionCount: 1,
    acceptedDecisionCount: 0,
    expiresAt: '2026-08-29T08:05:00Z',
    createdAt: '2026-08-29T08:00:00Z',
    versionNo: '1'
  };
}

function usageRowResponse() {
  return {
    definitionId: '1001',
    capability: { code: 'platform.todo.list-own-open', version: 1 },
    usageCode: 'tool.calls',
    budgetUnit: 'TOOL_CALL',
    totalAmount: 2,
    entryCount: '2'
  };
}

function policyResponse() {
  return {
    policyId: '9001',
    platform: false,
    targetScope: 'TENANT',
    scopeRefId: null,
    policyCode: 'AGENT_RUNTIME',
    policyVersion: 1,
    status: 'ACTIVE',
    content: {
      executionEnabled: true,
      maxModelTurns: '6',
      maxToolCalls: '8',
      maxWriteActions: '1',
      maxWallClockMillis: '300000',
      maxInputTokens: '64000',
      maxOutputTokens: '8000',
      maxOutputBytes: '524288',
      minimumRiskLevel: 'BUSINESS_MUTATION',
      minimumApprovalMode: 'DUAL'
    },
    createdAt: '2026-08-29T08:00:00Z',
    versionNo: '1'
  };
}

function skillResponse() {
  return {
    definitionId: '1101',
    metadataScope: 'TENANT',
    skillCode: 'workflow-basics',
    skillName: 'Workflow Basics',
    description: 'Workflow guide',
    status: 'ACTIVE',
    lastReleaseNo: 1,
    versionNo: '1',
    createdAt: '2026-08-29T08:00:00Z',
    updatedAt: '2026-08-29T08:00:00Z'
  };
}

function mcpConnectionResponse() {
  return {
    discoveryCurrent: false,
    connectionId: '1201',
    appId: '22',
    tenantId: '11',
    connectionCode: 'hk-registry',
    connectionName: 'HK Registry',
    description: 'Registry MCP',
    transport: 'STREAMABLE_HTTP',
    endpointUri: 'https://mcp.example.com/mcp',
    credentialBindings: [{ header: 'api-token', scheme: 'API_KEY' }],
    status: 'ACTIVE',
    createdByType: 'SYS_USER',
    createdById: '501',
    createdAt: '2026-08-29T08:00:00Z',
    updatedByType: 'SYS_USER',
    updatedById: '501',
    updatedAt: '2026-08-29T08:00:00Z',
    versionNo: '1'
  };
}
