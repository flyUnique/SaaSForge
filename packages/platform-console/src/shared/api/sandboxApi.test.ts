import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import {
  getSandbox,
  listSandboxEvents,
  listSandboxOperations,
  listSandboxProcesses,
  listSandboxes,
  reconcileSandboxOperation,
  terminateSandbox
} from './sandboxApi';
import * as sandboxApi from './sandboxApi';

describe('sandboxApi', () => {
  it('submits scoped interactive actions and parses results without dropping output bytes', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(response(operationResponse()))
      .mockResolvedValueOnce(
        response({
          operation: operationResponse({ status: 'SUCCEEDED' }),
          result: {
            payloadKind: 'process-attachment',
            payload: {
              stdoutBase64: '4oKs',
              stderrBase64: '',
              nextCursor: 'opaque',
              eof: true,
              gap: false
            }
          }
        })
      );
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    await sandboxApi.sandboxProcessAction('7001', '8001', {
      action: 'OUTPUT',
      idempotencyKey: 'read-one',
      cursor: 'cursor',
      maxBytes: 1024
    });
    const result = await sandboxApi.getSandboxOperationResult('7001', '9001');
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/sandboxes/7001/processes/8001/actions',
      '/api/v1/sandboxes/7001/operations/9001/result'
    ]);
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      action: 'OUTPUT',
      idempotencyKey: 'read-one',
      cursor: 'cursor',
      maxBytes: 1024
    });
    expect(result.result?.payload.stdoutBase64).toBe('4oKs');
  });
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('lists sandbox instances through trusted bearer context without tenant or app override fields', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      response({
        items: [sandboxResponse()],
        nextCursor: 'cursor-2'
      })
    );
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const page = await listSandboxes({
      status: 'RUNNING',
      providerCode: 'cloud-function',
      ownerType: 'agent',
      ownerRef: 'run-1',
      limit: 20
    });

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/sandboxes?status=RUNNING&providerCode=cloud-function&ownerType=agent&ownerRef=run-1&limit=20',
      expect.objectContaining({
        headers: expect.objectContaining({
          Authorization: 'Bearer access-token'
        })
      })
    );
    expect(page.items[0]).toMatchObject({
      sandboxId: '7001',
      providerCode: 'cloud-function',
      status: 'RUNNING',
      providerSessionExpiresAt: '2026-09-03T11:30:00Z'
    });
    expect(JSON.stringify(fetchMock.mock.calls[0]?.[1] ?? {})).not.toContain(
      'tenantId'
    );
    expect(JSON.stringify(fetchMock.mock.calls[0]?.[1] ?? {})).not.toContain(
      'appId'
    );
  });

  it('loads detail, processes and events from scoped management endpoints', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(response(sandboxResponse()))
      .mockResolvedValueOnce(
        response({ items: [processResponse()], nextCursor: null })
      )
      .mockResolvedValueOnce(
        response({ items: [eventResponse()], nextCursor: null })
      );
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await getSandbox('7001');
    await listSandboxProcesses('7001', 10);
    await listSandboxEvents('7001', { afterSequence: '12', limit: 10 });

    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      '/api/v1/sandboxes/7001',
      expect.any(Object)
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/v1/sandboxes/7001/processes?limit=10',
      expect.any(Object)
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      3,
      '/api/v1/sandboxes/7001/events?afterSequence=12&limit=10',
      expect.any(Object)
    );
  });

  it('accepts backend sandbox and process lifecycle statuses', async () => {
    const sandboxStatuses = [
      'REQUESTED',
      'PROVISIONING',
      'RUNNING',
      'PAUSING',
      'PAUSED',
      'RESUMING',
      'ROTATING',
      'TERMINATING',
      'TERMINATED',
      'EXPIRED',
      'FAILED'
    ];
    const processStatuses = [
      'QUEUED',
      'STARTING',
      'RUNNING',
      'EXITED',
      'FAILED',
      'CANCELLED',
      'TIMED_OUT',
      'UNKNOWN'
    ];
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        response({
          items: sandboxStatuses.map((status, index) =>
            sandboxResponse({
              sandboxId: String(7001 + index),
              status
            })
          ),
          nextCursor: null
        })
      )
      .mockResolvedValueOnce(
        response({
          items: processStatuses.map((status, index) =>
            processResponse({
              processId: String(8001 + index),
              status
            })
          ),
          nextCursor: null
        })
      );
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const sandboxes = await listSandboxes();
    const processes = await listSandboxProcesses('7001');

    expect(sandboxes.items.map((sandbox) => sandbox.status)).toEqual(
      sandboxStatuses
    );
    expect(processes.items.map((process) => process.status)).toEqual(
      processStatuses
    );
  });

  it('terminates and reconciles using versioned bodies only', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        response(sandboxResponse({ status: 'TERMINATED' }))
      )
      .mockResolvedValueOnce(response(operationResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await terminateSandbox('7001', {
      expectedVersionNo: '3',
      reason: 'manual stop',
      idempotencyKey: 'terminate-7001-3'
    });
    await reconcileSandboxOperation('7001', '9001', { expectedVersionNo: '5' });

    expect(JSON.parse(String(fetchMock.mock.calls[0]?.[1]?.body))).toEqual({
      expectedVersionNo: '3',
      reason: 'manual stop',
      idempotencyKey: 'terminate-7001-3'
    });
    expect(JSON.parse(String(fetchMock.mock.calls[1]?.[1]?.body))).toEqual({
      expectedVersionNo: '5'
    });
  });

  it('preserves operation version and cursor pagination for operations and processes', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        response({ items: [operationResponse()], nextCursor: '9000' })
      )
      .mockResolvedValueOnce(response({ items: [], nextCursor: null }));
    vi.stubGlobal('fetch', fetchMock);
    const page = await listSandboxOperations('7001', {
      cursor: '9100',
      limit: 10
    });
    expect(page.items[0]?.versionNo).toBe('17');
    expect(page.items[0]?.origin).toEqual({
      actorType: 'SYS_USER',
      actorId: '99',
      reason: '任务已取消',
      executionReference: undefined
    });
    expect(page.nextCursor).toBe('9000');
    await listSandboxProcesses('7001', { cursor: '8000', limit: 10 });
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/sandboxes/7001/operations?cursor=9100&limit=10',
      '/api/v1/sandboxes/7001/processes?cursor=8000&limit=10'
    ]);
  });
});

function response(data: unknown) {
  return {
    ok: true,
    json: async () => ({ success: true, data })
  };
}

function sandboxResponse(overrides: Record<string, unknown> = {}) {
  return {
    sandboxId: '7001',
    ownerType: 'agent',
    ownerRef: 'run-1',
    templateCode: 'python',
    templateVersion: 1,
    templateDigest: 'sha256:' + 'a'.repeat(64),
    profileCode: 'default',
    profileVersion: 1,
    profileDigest: 'sha256:' + 'b'.repeat(64),
    providerCode: 'cloud-function',
    protocolVersion: 'sandbox-function-v1',
    providerRouteDigest: 'sha256:' + 'c'.repeat(64),
    status: 'RUNNING',
    fencingToken: '7',
    versionNo: '3',
    expiresAt: '2026-09-03T12:00:00Z',
    providerSessionExpiresAt: '2026-09-03T11:30:00Z',
    createdAt: '2026-09-03T10:00:00Z',
    updatedAt: '2026-09-03T10:05:00Z',
    ...overrides
  };
}

function processResponse(overrides: Record<string, unknown> = {}) {
  return {
    processId: '8001',
    sandboxId: '7001',
    operationId: '9001',
    status: 'EXITED',
    exitCode: 0,
    versionNo: '2',
    createdAt: '2026-09-03T10:01:00Z',
    updatedAt: '2026-09-03T10:02:00Z',
    ...overrides
  };
}

function eventResponse() {
  return {
    eventId: '9101',
    sandboxId: '7001',
    operationId: '9001',
    sequence: '12',
    providerEventId: 'event-1',
    operationType: 'PROCESS_START',
    eventDigest: 'sha256:' + 'd'.repeat(64),
    payloadJson: '{"status":"EXITED"}',
    createdAt: '2026-09-03T10:02:00Z'
  };
}

function operationResponse(overrides: Record<string, unknown> = {}) {
  return {
    origin: {
      actorType: 'SYS_USER',
      actorId: '99',
      executionReference: null,
      reason: '任务已取消'
    },
    versionNo: '17',
    operationId: '9001',
    sandboxId: '7001',
    operationType: 'SANDBOX_CREATE',
    status: 'UNKNOWN',
    idempotencyKey: 'create-7001',
    requestDigest: 'sha256:' + 'e'.repeat(64),
    safeErrorCode: null,
    createdAt: '2026-09-03T10:00:00Z',
    updatedAt: '2026-09-03T10:00:30Z',
    ...overrides
  };
}
