import { afterEach, describe, expect, it, vi } from 'vitest';

import { jsonSchemaSource } from '../utils/jsonSchemaSource';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import {
  acceptFileParseCandidateItem,
  bulkDeleteFileParseCandidateItems,
  confirmFileParseCheckpoint,
  confirmFileParseRoute,
  createFileParseArtifactPreviewUrl,
  deleteFileParseCandidateItem,
  ensureFileParseDemoProfile,
  getFileParseCandidateItem,
  getFileParseCheckpoint,
  getFileParseCapabilityCatalog,
  getFileParseRequest,
  getFileParseProfile,
  listFileParseCandidateItems,
  listFileParseProfiles,
  rejectFileParseCheckpoint,
  saveFileParseProfileDraft,
  submitFileParseDebugRequest
} from './fileParsingApi';

describe('fileParsingApi', () => {
  it('requests an artifact preview under its exact request and artifact without client ownership overrides', async () => {
    const grant = {
      requestId: '9007199254740993', artifactId: '9007199254740995', fileCode: 'derived-page',
      url: 'https://files.example.test/page.png?signature=fixture%2Bexact', filename: 'page.png',
      contentType: 'image/png', expiresAt: '2026-11-04 12:00:00'
    };
    const fetcher = vi.fn().mockResolvedValue(response({ ...grant, appId: '999', tenantId: '999', actorId: '999' }));
    vi.stubGlobal('fetch', fetcher);
    const controller = new AbortController();
    await expect(createFileParseArtifactPreviewUrl('9007199254740993', '9007199254740995', controller.signal)).resolves.toEqual(grant);
    expect(fetcher).toHaveBeenCalledWith('/api/v1/file-parsing/requests/9007199254740993/artifacts/9007199254740995/preview-url', expect.objectContaining({ method: 'POST', signal: controller.signal }));
    expect(fetcher.mock.calls[0][1].body).toBeUndefined();
  });

  it.each([
    { requestId: 8001 }, { artifactId: 601 }, { requestId: '0' }, { artifactId: '9223372036854775808' },
    { requestId: '8002' }, { artifactId: '602' }, { fileCode: '' }, { url: '' },
    { url: 'javascript:alert(1)' }, { url: 'https://fixture:credential@files.example.test/page.png' },
    { url: 'blob:https://files.example.test/unverified' },
    { filename: null }, { contentType: [] }, { expiresAt: undefined }
  ])('rejects malformed or differently owned artifact preview grants: %j', async invalid => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({
      requestId: '8001', artifactId: '601', fileCode: 'derived-page', url: 'http://localhost:9000/page.png?signature=fixture',
      filename: 'page.png', contentType: 'image/png', expiresAt: '2026-11-04 12:00:00', ...invalid
    })));
    await expect(createFileParseArtifactPreviewUrl('8001', '601')).rejects.toThrow('Invalid file parse artifact preview');
  });

  it.each([['0', '601'], ['8001', '../601'], ['8001', '9223372036854775808']])('refuses invalid preview path IDs before sending: %s/%s', async (requestId, artifactId) => {
    const fetcher = vi.fn(); vi.stubGlobal('fetch', fetcher);
    await expect(createFileParseArtifactPreviewUrl(requestId, artifactId)).rejects.toThrow();
    expect(fetcher).not.toHaveBeenCalled();
  });

  it('reads the actual profile detail contract without requiring list-only summary columns', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({
      profileId: '101', profileCode: 'native-flow', displayName: 'Native flow', businessHandlerCode: 'generic-handler',
      currentVersionId: null, status: 'ACTIVE', rowVersionNo: '1', currentVersion: null, draftVersion: null, versions: []
    })));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const detail = await getFileParseProfile('native-flow');
    expect(detail).toMatchObject({ profileId: '101', profileCode: 'native-flow', versions: [] });
    expect(detail).not.toHaveProperty('summaryColumns');
  });

  it('requires an explicit detail visibility flag', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...requestResponse(), detailStatusRevealed: undefined })));
    await expect(getFileParseRequest('1')).rejects.toThrow();
  });

  it('rejects missing declared counts and stage durations instead of guessing zero', async () => {
    const incompleteCount = { ...requestResponse(), artifactCount: undefined };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(incompleteCount)));
    await expect(getFileParseRequest('1')).rejects.toThrow();
  });
  it('requires the Long wire format for artifact byte counts', async () => {
    const request = requestResponse();
    const invalid = { ...request, artifacts: [{ ...request.artifacts[0], sizeBytes: 123 }] };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(invalid)));
    await expect(getFileParseRequest('1')).rejects.toThrow();
  });
  it.each(['DEFERRED', 'WAITING_NODES'])('reads the declared backend %s receipt state in timeline and timing summaries', async status => {
    const raw = requestResponse();
    raw.stageTimeline[0]!.status = status;
    raw.timingAnalysis.stages[0]!.latestStatus = status;
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(raw)));
    const detail = await getFileParseRequest('1');
    expect(detail.stageTimeline[0]?.status).toBe(status);
    expect(detail.timingAnalysis?.stages[0]?.latestStatus).toBe(status);
  });

  it('requires the declared stage duration instead of guessing zero', async () => {
    const valid = requestResponse();
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...valid, stageTimeline: [{ ...valid.stageTimeline[0], durationMs: undefined }] })));
    await expect(getFileParseRequest('1')).rejects.toThrow();
  });
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it.each([{}, { candidatePayloadDaysAfterTerminal: 180 }, { candidatePayloadDaysAfterTerminal: 'unused' }])('saves only artifact retention and ignores inert stored fields %j', async (storedFields) => {
    const definition = {
      businessHandlerCode: 'generic-handler',
      inputPolicy: { allowedContentTypes: ['application/pdf'], maxBytes: 1000, maxPages: 2, maxPixelsPerPage: 2000 },
      stageConfig: [],
      outputSchema: { type: 'object' },
      qualityPolicy: { minQualityScore: 70 },
      reviewPolicy: { required: true },
      retentionPolicy: { intermediateDays: 30 }
    };
    const fetchMock = vi.fn().mockResolvedValue(response({
      ...definition, retentionPolicy: { ...definition.retentionPolicy, ...storedFields },
      inputPolicy: { ...definition.inputPolicy, maxBytes: '1000', maxPixelsPerPage: '2000' },
      profileVersionId: '301', profileId: '101', profileCode: 'generic', versionNo: 1,
      status: 'DRAFT', contentHash: 'hash', rowVersionNo: '2'
    }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const version = await saveFileParseProfileDraft('generic', { ...definition, expectedVersionNo: '1' });

    expect(version.retentionPolicy).toEqual({ intermediateDays: 30 });
    const body = JSON.parse(fetchMock.mock.calls[0][1].body as string) as { retentionPolicy: unknown };
    expect(body.retentionPolicy).toEqual({ intermediateDays: 30 });
  });

  it('reads current profile display declarations and rejects missing declarations', async () => {
    const profile = {
      profileId: '1', profileCode: 'generic', displayName: 'Generic',
      businessHandlerCode: 'generic-handler', status: 'ACTIVE', rowVersionNo: '0'
    };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([
      { ...profile, summaryColumns: [{ key: 'label', title: 'Label', width: 180 }] }
    ])));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const profiles = await listFileParseProfiles();
    expect(profiles[0]?.summaryColumns).toEqual([{ key: 'label', title: 'Label', width: 180 }]);
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([{ ...profile, profileId: '2', profileCode: 'incomplete' }])));
    await expect(listFileParseProfiles()).rejects.toThrow();
  });

  it('retains the registered processor parameter Schema and its exact numeric source tokens', async () => {
    const fixture = catalogResponse();
    const wire = JSON.stringify({ success: true, data: fixture }).replace('"maximum":100', '"maximum":9007199254740993');
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(wire)));
    const catalog = await getFileParseCapabilityCatalog();
    const schema = catalog.processors[0]!.safeParameterSchema;
    expect(schema).toMatchObject({ type: 'object', required: ['aiUseCaseCode', 'outputSchema'] });
    expect(jsonSchemaSource((schema.properties as Record<string, Record<string, unknown>>).limit!)?.children.maximum.literal)
      .toBe('9007199254740993');
  });

  it('rejects a catalog processor without its declared parameter Schema', async () => {
    const fixture = catalogResponse();
    const incomplete: Record<string, unknown> = { ...fixture.processors[0]! };
    delete incomplete.safeParameterSchema;
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...fixture, processors: [incomplete] })));
    await expect(getFileParseCapabilityCatalog()).rejects.toThrow();
  });

  it('maps catalog descriptors and request workspace views', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(catalogResponse()))
      .mockResolvedValueOnce(response(requestResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const catalog = await getFileParseCapabilityCatalog();
    const request = await getFileParseRequest('10');

    expect(catalog.processors[0]).toEqual({
      processorCode: 'builtin.document-multimodal-ai-extract-v1',
      processorVersion: '1',
      stageCode: 'EXTRACT',
      allowedTargets: ['MANAGED_FUNCTION', 'SANDBOX'],
      skippable: false,
      safeParameterSchema: catalogResponse().processors[0]!.safeParameterSchema
    });
    expect(request.artifacts[0]?.artifactId).toBe('601');
    expect(request.groups[0]?.groupCode).toBe('group-1');
    expect(request.issues[0]?.issueCode).toBe('LOW_CONFIDENCE');
    expect(request.stageTimeline[0]?.processorCode).toBe('builtin.document-multimodal-ai-extract-v1');
    expect(request.stageTimeline[0]?.durationMs).toBe(50_000);
    expect(request.timingAnalysis).toEqual({
      calculatedAt: '2026-09-01T10:02:00Z',
      parseElapsedMs: 60_000,
      lifecycleElapsedMs: 120_000,
      stageElapsedMs: 50_000,
      interStageWaitMs: 10_000,
      slowestStageCode: 'EXTRACT',
      slowestStageElapsedMs: 50_000,
      stages: [{ stageCode: 'EXTRACT', attemptCount: 1, elapsedMs: 50_000, latestStatus: 'FAILED' }]
    });
    expect(request.activeCheckpointId).toBe('8401');
  });

  it('loads candidate items without caching sensitive payload', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response([candidateItemResponse()]))
      .mockResolvedValueOnce(response(candidateItemDetailResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const items = await listFileParseCandidateItems('10');
    const item = await getFileParseCandidateItem('10', '1000');

    expect(items[0]?.candidateDigest).toBe('digest-item-1');
    expect(item.candidate).toEqual({ documentType: 'generic' });
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/v1/file-parsing/requests/10/candidate-items/1000',
      expect.objectContaining({
        headers: expect.objectContaining({
          'cache-control': 'no-store'
        })
      })
    );
  });

  it('decodes route choices losslessly and confirms only through the dedicated checkpoint endpoint', async () => {
    const groupId = '9007199254740993';
    const routeCheckpoint = {
      ...checkpointResponse('OPEN'),
      stageCode: 'ROUTE',
      checkpointType: 'ROUTE_CONFIRMATION',
      safeSummary: { choices: { [groupId]: ['format-1', 'format-2'] } }
    };
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(routeCheckpoint))
      .mockResolvedValueOnce(response({ ...routeCheckpoint, state: 'CONFIRMED', versionNo: '4' }));
    vi.stubGlobal('fetch', fetchMock);

    await expect(getFileParseCheckpoint('10')).resolves.toMatchObject({
      checkpointType: 'ROUTE_CONFIRMATION',
      routeChoices: [{ groupId, routeCodes: ['format-1', 'format-2'] }]
    });
    await expect(confirmFileParseRoute('10', {
      checkpointId: '8401', checkpointVersionNo: '3', selectedRoutes: { [groupId]: 'format-2' }, reason: '版式核对'
    })).resolves.toMatchObject({ state: 'CONFIRMED', versionNo: '4' });
    expect(fetchMock).toHaveBeenNthCalledWith(2,
      '/api/v1/file-parsing/requests/10/checkpoint/confirm-route', expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({
          checkpointId: '8401', checkpointVersionNo: '3', selectedRoutes: { [groupId]: 'format-2' }, reason: '版式核对'
        })
      }));
  });

  it.each([{}, { '701': [] }, { '0701': ['format-1'] }, { '701': ['format-1', 'format-1'] }, { '701': ['format 1'] }])(
    'rejects malformed route choices: %j', async choices => {
      vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({
        ...checkpointResponse('OPEN'), stageCode: 'ROUTE', checkpointType: 'ROUTE_CONFIRMATION',
        safeSummary: { choices }
      })));
      await expect(getFileParseCheckpoint('10')).rejects.toThrow('Invalid file parse route choices');
    }
  );

  it('submits checkpoint and candidate item operations without client authority fields', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(checkpointResponse('CONFIRMED')))
      .mockResolvedValueOnce(response(checkpointResponse('REJECTED')))
      .mockResolvedValueOnce(response(reviewDecisionResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await confirmFileParseCheckpoint('10', {
      checkpointId: '8401',
      checkpointVersionNo: '3',
      confirmedGroups: [{ groupCode: 'group-1', artifactIds: ['601'] }],
      confirmedArtifactOrder: ['601'],
      riskAcknowledgements: ['risk:low-confidence'],
      comment: 'confirmed'
    });
    await rejectFileParseCheckpoint('10', {
      checkpointId: '8401',
      checkpointVersionNo: '4',
      reasonCode: 'WRONG_GROUPING',
      reason: 'manual rejected'
    });
    await acceptFileParseCandidateItem('10', '1000', {
      candidateItemVersionNo: '5',
      candidateDigest: 'digest-item-1',
      reviewedCandidate: { documentType: 'generic' }
    });

    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      '/api/v1/file-parsing/requests/10/checkpoint/confirm',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({
          checkpointId: '8401',
          checkpointVersionNo: '3',
          confirmedGroups: [{ groupCode: 'group-1', artifactIds: ['601'] }],
          confirmedArtifactOrder: ['601'],
          riskAcknowledgements: ['risk:low-confidence'],
          comment: 'confirmed'
        })
      })
    );
    const serializedCalls = JSON.stringify(fetchMock.mock.calls);
    expect(serializedCalls).not.toContain('tenantId');
    expect(serializedCalls).not.toContain('appId');
    expect(serializedCalls).not.toContain('userId');
  });

  it('submits single and bulk candidate item delete payloads to delete endpoints', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(deleteCandidateItemsResultResponse(['1000'])))
      .mockResolvedValueOnce(response(deleteCandidateItemsMixedResultResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const single = await deleteFileParseCandidateItem('10', '1000', {
      candidateItemVersionNo: '5',
      candidateDigest: 'digest-item-1'
    });
    const bulk = await bulkDeleteFileParseCandidateItems('10', {
      items: [
        { candidateItemId: '1000', candidateItemVersionNo: '5', candidateDigest: 'digest-item-1' },
        { candidateItemId: '1001', candidateItemVersionNo: '6', candidateDigest: 'digest-item-2' }
      ]
    });

    expect(single).toEqual({
      deletedIds: ['1000'],
      skippedIds: [],
      blockedItems: []
    });
    expect(bulk).toEqual({
      deletedIds: ['1000'],
      skippedIds: ['1001'],
      blockedItems: [{ candidateItemId: '1002', reason: 'ALREADY_REVIEWED' }]
    });
    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      '/api/v1/file-parsing/requests/10/candidate-items/1000',
      expect.objectContaining({
        method: 'DELETE',
        body: JSON.stringify({
          candidateItemVersionNo: '5',
          candidateDigest: 'digest-item-1'
        })
      })
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/v1/file-parsing/requests/10/candidate-items/bulk-delete',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({
          items: [
            { candidateItemId: '1000', candidateItemVersionNo: '5', candidateDigest: 'digest-item-1' },
            { candidateItemId: '1001', candidateItemVersionNo: '6', candidateDigest: 'digest-item-2' }
          ]
        })
      })
    );
    const serializedCalls = JSON.stringify(fetchMock.mock.calls);
    expect(serializedCalls).not.toContain('reviews/reject');
    expect(serializedCalls).not.toContain('tenantId');
    expect(serializedCalls).not.toContain('appId');
    expect(serializedCalls).not.toContain('userId');
  });

  it('ensures demo profile and submits debug requests without client authority fields', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(debugDemoProfileResponse()))
      .mockResolvedValueOnce(response(debugSubmissionResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const profile = await ensureFileParseDemoProfile();
    const submission = await submitFileParseDebugRequest({
      profileCode: 'demo-batch-document',
      bizType: 'FILE_PARSE_DEMO_BATCH',
      bizId: 'debug-batch-20260902',
      idempotencyKey: 'debug-20260902',
      priority: 5,
      files: [
        { fileCode: 'FILE-001', clientFileId: 'local-a.pdf', bizRole: 'DEMO_INPUT_1' },
        { fileCode: 'FILE-002', bizRole: 'DEMO_INPUT_2' }
      ]
    });

    expect(profile).toEqual({
      profileCode: 'demo-batch-document',
      displayName: '文件解析调试示例',
      businessHandlerCode: 'file-parsing.demo-batch-v1',
      versionNo: 1,
      profileVersionId: '301',
      status: 'PUBLISHED'
    });
    expect(submission).toEqual({
      requestId: '9001',
      asyncJobId: '9101',
      profileVersionId: '301',
      status: 'WAITING_CONFIRMATION',
      reusedExisting: false
    });
    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      '/api/v1/file-parsing/debug/demo-profile',
      expect.objectContaining({ method: 'POST' })
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/v1/file-parsing/debug/requests',
      expect.objectContaining({
        method: 'POST'
      })
    );
    const requestBody = JSON.parse(String(fetchMock.mock.calls[1]?.[1]?.body));
    expect(requestBody).toEqual({
      profileCode: 'demo-batch-document',
      bizType: 'FILE_PARSE_DEMO_BATCH',
      bizId: 'debug-batch-20260902',
      files: [
        { fileCode: 'FILE-001', clientFileId: 'local-a.pdf', bizRole: 'DEMO_INPUT_1' },
        { fileCode: 'FILE-002', bizRole: 'DEMO_INPUT_2' }
      ],
      idempotencyKey: 'debug-20260902',
      priority: 5
    });
    const serializedCalls = JSON.stringify(fetchMock.mock.calls);
    expect(serializedCalls).not.toContain('tenantId');
    expect(serializedCalls).not.toContain('appId');
    expect(serializedCalls).not.toContain('userId');
  });
});

function response(data: unknown) {
  return {
    ok: true,
    json: async () => ({ success: true, data }),
    text: async () => JSON.stringify({ success: true, data })
  };
}

function catalogResponse() {
  return {
    businessHandlers: [{ handlerCode: 'generic-file-parse' }],
    processors: [{
      processorCode: 'builtin.document-multimodal-ai-extract-v1',
      processorVersion: '1',
      stageCode: 'EXTRACT',
      allowedTargets: ['MANAGED_FUNCTION', 'SANDBOX'],
      skippable: false,
      safeParameterSchema: { type: 'object', additionalProperties: false,
        properties: { aiUseCaseCode: { type: 'string' }, outputSchema: { type: 'object' }, limit: { type: 'number', maximum: 100 } },
        required: ['aiUseCaseCode', 'outputSchema'] }
    }],
    routePolicies: [{ policyCode: 'managed-function-only-v1' }],
    contentTypes: ['application/pdf']
  };
}

function requestResponse() {
  return {
    requestId: '10',
    profileCode: 'generic-doc',
    bizType: 'GENERIC_DOC',
    bizId: 'doc-100',
    inputFileCode: 'file-1',
    detailStatusRevealed: false,
    status: 'CANDIDATE_READY',
    inputItemCount: 1,
    artifactCount: 1,
    groupCount: 1,
    candidateItemCount: 1,
    blockingIssueCount: 1,
    warningIssueCount: 0,
    qualityScore: 95,
    issueCount: 1,
    safeSummary: { documentType: 'generic' },
    artifacts: [{
      artifactId: '601',
      inputItemId: '401',
      stageReceiptId: '501',
      artifactRole: 'PREPROCESS_PAGE',
      fileCode: 'page-1',
      contentType: 'image/png',
      sizeBytes: '2048',
      checksumSha256: 'sha256-1',
      pageIndex: 1,
      pageLabel: 'page 1',
      width: 1200,
      height: 1600,
      groupable: true,
      restricted: false,
      safeSummary: { page: 1 },
      createdAt: '2026-09-01T10:00:00Z'
    }],
    groups: [{
      groupId: '701',
      groupCode: 'group-1',
      groupType: 'GENERIC',
      groupOrder: 1,
      state: 'CONFIRMED',
      confidence: 0.92,
      safeSummary: { pageCount: 1 },
      createdAt: '2026-09-01T10:00:00Z',
      updatedAt: '2026-09-01T10:01:00Z'
    }],
    issues: [{
      issueId: '801',
      stageReceiptId: '501',
      groupId: '701',
      candidateItemId: null,
      artifactId: '601',
      issueCode: 'LOW_CONFIDENCE',
      severity: 'WARNING',
      blocking: true,
      retryable: true,
      safeMessage: 'quality score below threshold',
      raisedAt: '2026-09-01T10:00:00Z'
    }],
    stageTimeline: [{
      receiptId: '501',
      stageCode: 'EXTRACT',
      stageOrder: 3,
      processorCode: 'builtin.document-multimodal-ai-extract-v1',
      processorVersion: '1',
      stageAttempt: 1,
      jobAttempt: 1,
      executionTarget: 'SANDBOX',
      invocationCode: 'stage.extract',
      status: 'FAILED',
      errorCode: 'LOW_CONFIDENCE',
      retryable: true,
      callbackDeadline: null,
      createdAt: '2026-09-01T10:00:00Z',
      dispatchedAt: '2026-09-01T10:00:10Z',
      completedAt: '2026-09-01T10:00:50Z',
      safeMetrics: { durationMillis: 40 },
      durationMs: '50000'
    }],
    timingAnalysis: {
      calculatedAt: '2026-09-01T10:02:00Z',
      parseElapsedMs: '60000',
      lifecycleElapsedMs: '120000',
      stageElapsedMs: '50000',
      interStageWaitMs: '10000',
      slowestStageCode: 'EXTRACT',
      slowestStageElapsedMs: '50000',
      stages: [{ stageCode: 'EXTRACT', attemptCount: 1, elapsedMs: '50000', latestStatus: 'FAILED' }]
    },
    activeCheckpointId: '8401',
    retryEligible: true,
    cancelEligible: false,
    asyncJobId: '9001',
    createdAt: '2026-09-01T10:00:00Z',
    candidateReadyAt: '2026-09-01T10:01:00Z',
    terminalAt: null,
    versionNo: '3'
  };
}

function candidateItemResponse() {
  return {
    candidateItemId: '1000',
    requestId: '10',
    resultId: null,
    groupId: '701',
    itemCode: 'item-1',
    schemaVersion: 'generic.v1',
    state: 'READY',
    candidateDigest: 'digest-item-1',
    qualityScore: 94,
    issueCount: 0,
    blockingIssueCount: 0,
    safeSummary: { documentType: 'generic' },
    versionNo: '5',
    createdAt: '2026-09-01T10:00:00Z',
    updatedAt: '2026-09-01T10:00:00Z'
  };
}

function candidateItemDetailResponse() {
  return {
    ...candidateItemResponse(),
    candidate: { documentType: 'generic' }
  };
}

function checkpointResponse(state: string) {
  return {
    checkpointId: '8401',
    requestId: '10',
    asyncJobId: '9001',
    stageCode: 'PREPROCESS',
    stageOrder: 2,
    stageAttempt: 1,
    checkpointType: 'GROUP_CONFIRMATION',
    state,
    safeSummary: { groupCount: 1 },
    versionNo: '3',
    deadlineAt: '2026-09-01T10:30:00Z',
    createdAt: '2026-09-01T10:00:00Z',
    resolvedByType: null,
    resolvedById: null,
    resolvedByRef: null,
    resolvedAt: null
  };
}

function debugDemoProfileResponse() {
  return {
    profileCode: 'demo-batch-document',
    displayName: '文件解析调试示例',
    businessHandlerCode: 'file-parsing.demo-batch-v1',
    versionNo: 1,
    profileVersionId: '301',
    status: 'PUBLISHED'
  };
}

function debugSubmissionResponse() {
  return {
    requestId: '9001',
    asyncJobId: '9101',
    profileVersionId: '301',
    status: 'WAITING_CONFIRMATION',
    reusedExisting: false
  };
}

function reviewDecisionResponse() {
  return {
    reviewId: '9101',
    requestId: '10',
    resultId: null,
    candidateItemId: '1000',
    decision: 'ACCEPTED',
    reviewerId: '1001',
    reviewedAt: '2026-09-01T10:05:00Z'
  };
}

function deleteCandidateItemsResultResponse(deletedIds: string[]) {
  return {
    deletedIds,
    skippedIds: [],
    blockedItems: []
  };
}

function deleteCandidateItemsMixedResultResponse() {
  return {
    deletedIds: ['1000'],
    skippedIds: ['1001'],
    blockedItems: [{ candidateItemId: '1002', reason: 'ALREADY_REVIEWED' }]
  };
}
