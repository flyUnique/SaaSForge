import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import {
  listScheduledTaskDefinitions,
  listScheduledTaskSchedules,
  listScheduledTaskTriggers,
  triggerScheduledTaskSchedule,
  updateScheduledTaskSchedule
} from './scheduledTaskApi';

describe('scheduledTaskApi', () => {
  it.each(['scope', 'resourceScope'])('rejects legacy %s alongside current definition ownership', async (field) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([{
      id: '201', definitionCode: 'cleanup', definitionName: 'Cleanup', taskKind: 'CODE',
      defaultExecutionMode: 'DIRECT', allowTenantSchedule: true, enabled: true,
      metadataScope: 'GLOBAL', appId: null, versionNo: '3', [field]: 'APP'
    }])));
    await expect(listScheduledTaskDefinitions()).rejects.toThrow();
  });

  it('rejects numeric internal IDs in current schedule responses', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(page([{ ...scheduleResponse(), id: 101 }]))));
    await expect(listScheduledTaskSchedules({ pageNo: 1, pageSize: 20 })).rejects.toThrow();
  });

  it.each(['clusterPolicy', 'taskKind', 'triggerType'])('rejects missing required schedule field %s', async (field) => {
    const value: Record<string, unknown> = scheduleResponse();
    delete value[field];
    if (field === 'triggerType') value.scheduleType = 'FIXED_DELAY';
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(page([value]))));
    await expect(listScheduledTaskSchedules({ pageNo: 1, pageSize: 20 })).rejects.toThrow();
  });

  it.each(['defaultExecutionMode', 'allowTenantSchedule', 'enabled'])('rejects missing required definition field %s', async (field) => {
    const value: Record<string, unknown> = { id: '201', definitionCode: 'cleanup', definitionName: 'Cleanup', taskKind: 'CODE',
      defaultExecutionMode: 'DIRECT', allowTenantSchedule: true, enabled: true, metadataScope: 'GLOBAL', appId: null, versionNo: '3' };
    delete value[field];
    if (field === 'defaultExecutionMode') value.executionMode = 'DIRECT';
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([value])));
    await expect(listScheduledTaskDefinitions()).rejects.toThrow();
  });

  it.each([
    { executionScope: 'PLATFORM', sourceAppId: null },
    { executionScope: 'APP', sourceAppId: '9007199254740993' },
    { executionScope: 'APP', sourceAppId: '2' }
  ])('preserves schedule execution scope $executionScope and App $sourceAppId', async (scope) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(page([{ ...scheduleResponse(), ...scope }]))));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    expect((await listScheduledTaskSchedules({ pageNo: 1, pageSize: 20 })).items[0]).toMatchObject(scope);
  });

  it.each([
    { executionScope: 'PLATFORM', sourceAppId: '1' },
    { executionScope: 'PLATFORM', sourceAppId: undefined },
    { executionScope: 'APP', sourceAppId: null },
    { executionScope: 'APP', sourceAppId: '' },
    { executionScope: 'GLOBAL', sourceAppId: null },
    { executionScope: undefined, sourceAppId: '1' }
  ])('rejects contradictory or missing schedule execution context %j', async (scope) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(page([{ ...scheduleResponse(), ...scope }]))));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(listScheduledTaskSchedules({ pageNo: 1, pageSize: 20 })).rejects.toThrow();
  });

  it('updates and manually triggers a platform schedule without sending execution context overrides', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response({ ...scheduleResponse(), scheduleName: 'Updated scanner' }))
      .mockResolvedValueOnce(response(triggerRecordResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    expect(await updateScheduledTaskSchedule('101', { scheduleName: 'Updated scanner' })).toMatchObject({
      scheduleName: 'Updated scanner', executionScope: 'PLATFORM', sourceAppId: null
    });
    expect(await triggerScheduledTaskSchedule('101')).toMatchObject({
      executionScope: 'PLATFORM', sourceAppId: null
    });
    expect(fetchMock).toHaveBeenNthCalledWith(1, '/api/v1/scheduled-tasks/schedules/101',
      expect.objectContaining({ method: 'PUT', body: JSON.stringify({ scheduleName: 'Updated scanner' }) }));
    expect(fetchMock).toHaveBeenNthCalledWith(2, '/api/v1/scheduled-tasks/schedules/101/trigger',
      expect.objectContaining({ method: 'POST' }));
    expect(fetchMock.mock.calls[1][1].body).toBeUndefined();
  });

  it('preserves global definition scope independently of tenant scheduling permission', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([{
      id: '201', definitionCode: 'cleanup', definitionName: 'Cleanup', taskKind: 'CODE',
      defaultExecutionMode: 'DIRECT', allowTenantSchedule: true, enabled: true,
      metadataScope: 'GLOBAL', appId: null, versionNo: '3'
    }])));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    expect((await listScheduledTaskDefinitions())[0]).toMatchObject({
      metadataScope: 'GLOBAL', appId: null, versionNo: '3', allowTenantSchedule: true
    });
  });

  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('preserves trigger execution result summaries from the backend', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response({
      items: [triggerRecordResponse()],
      total: '1',
      pageNo: 1,
      pageSize: 20,
      totalPages: '1',
      hasNext: false
    }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const page = await listScheduledTaskTriggers({ pageNo: 1, pageSize: 20 });

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/scheduled-tasks/triggers?pageNo=1&pageSize=20',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(page.items[0]).toMatchObject({
      id: '501',
      executionScope: 'PLATFORM',
      sourceAppId: null,
      status: 'SUCCEEDED',
      resultSummary: {
        processedJobs: 3,
        executedRunnableJobs: 2,
        timedOutRunningJobs: 1
      }
    });
  });
});

function response(data: unknown) {
  return {
    ok: true,
    json: async () => ({ success: true, data })
  };
}

function triggerRecordResponse() {
  return {
    id: '501',
    executionScope: 'PLATFORM',
    sourceAppId: null,
    scheduleId: '101',
    definitionId: '201',
    triggerType: 'FIXED_DELAY',
    status: 'SUCCEEDED',
    executionMode: 'DIRECT',
    asyncJobId: null,
    nodeId: 'admin-node-1',
    fireInstanceKey: 'SINGLETON',
    startedAt: '2026-09-03T08:52:12Z',
    finishedAt: '2026-09-03T08:52:12Z',
    durationMs: '15',
    message: null,
    traceId: 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
    resultSummary: {
      maxJobsPerRun: 100,
      processedJobs: 3,
      executedJobs: 3,
      timedOutWaitingInputJobs: 0,
      timedOutWaitingCallbackJobs: 0,
      timedOutRunningJobs: 1,
      executedRunnableJobs: 2
    }
  };
}

function page(items: unknown[]) {
  return { items, total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false };
}

function scheduleResponse() {
  return {
    id: '101', definitionId: '201', scheduleCode: 'scanner', scheduleName: 'Scanner',
    executionScope: 'PLATFORM', sourceAppId: null,
    schedulerType: 'SPRING', clusterPolicy: 'SINGLETON', executionMode: 'DIRECT',
    taskKind: 'CODE', triggerType: 'FIXED_DELAY', fixedDelaySeconds: '30',
    timezone: 'Asia/Hong_Kong', status: 'ENABLED', parameters: { maxJobsPerRun: 100 }
  };
}
