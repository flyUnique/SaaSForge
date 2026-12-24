import { act, fireEvent, screen, waitFor, cleanup } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, afterEach, it, expect, vi } from 'vitest';
import { BrowserRouter } from 'react-router-dom';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import type { AiInvocation, AiInvocationDebug } from '../../entities/ai/types';
import type { PageResult } from '../../shared/api/pageTypes';
import * as api from '../../shared/api/aiInvocationApi';
import { AiInvocationsPage } from './AiInvocationsPage';
const auth: PlatformConsoleAuthState = {
  me: { app: { appId: '2', appCode: 'platform', appName: '平台', appVersion: '0' }, dataScopes: [], tenant: { tenantId: '9', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const },
  sessionVersion: 'session-a', permissionsSet: new Set(['ai:invocation:read', 'document:template:manage']), rolesSet: new Set(), availableTenants: [], isAuthenticated: true, isInitializing: false, isSwitchingTenant: false,
  logout: vi.fn(), refreshMe: async () => null, loadAvailableTenants: async () => [], switchTenant: async () => undefined
};
const empty = { items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false };
beforeEach(() => { vi.spyOn(api, 'listAiInvocations').mockResolvedValue(empty); vi.spyOn(api, 'getAiInvocationDebug').mockResolvedValue(invocationDebug()); });
afterEach(() => { cleanup(); vi.restoreAllMocks(); window.history.replaceState({}, '', '/'); });
it.each(['success', 'failure'] as const)('reset owns the list after a stale ID %s', async outcome => {
  let resolve!: (v: ReturnType<typeof invocation>) => void;
  let reject!: (e: Error) => void;
  vi.spyOn(api, 'getAiInvocation').mockImplementation(() => new Promise<AiInvocation>((ok, fail) => { resolve = ok; reject = fail; }));
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><BrowserRouter><AiInvocationsPage /></BrowserRouter></PlatformConsoleAuthProvider>);
  await waitFor(() => expect(api.listAiInvocations).toHaveBeenCalledOnce());
  fireEvent.change(screen.getByLabelText('调用 ID'), { target: { value: '5001' } });
  await userEvent.click(screen.getByRole('button', { name: /查询/ }));
  await waitFor(() => expect(api.getAiInvocation).toHaveBeenCalledOnce());
  await userEvent.click(screen.getByRole('button', { name: /重\s*置/ }));
  await waitFor(() => expect(api.listAiInvocations).toHaveBeenCalledTimes(2));
  await act(async () => outcome === 'success' ? resolve(invocation()) : reject(new Error('stale ID failure')));
  expect(screen.queryByRole('dialog', { name: 'AI 调用详情' })).not.toBeInTheDocument();
  expect(screen.queryByText('5001')).not.toBeInTheDocument();
  expect(screen.queryByText('stale ID failure')).not.toBeInTheDocument();
});
it.each(['success', 'failure'] as const)('ID search remains visible after an older list %s', async outcome => {
  let resolve!: (v: PageResult<AiInvocation>) => void;
  let reject!: (e: Error) => void;
  vi.mocked(api.listAiInvocations).mockImplementationOnce(() => new Promise<PageResult<AiInvocation>>((ok, fail) => { resolve = ok; reject = fail; }));
  vi.spyOn(api, 'getAiInvocation').mockResolvedValue(invocation());
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><BrowserRouter><AiInvocationsPage /></BrowserRouter></PlatformConsoleAuthProvider>);
  await waitFor(() => expect(api.listAiInvocations).toHaveBeenCalledOnce());
  fireEvent.change(screen.getByLabelText('调用 ID'), { target: { value: '5001' } });
  await userEvent.click(screen.getByRole('button', { name: /查询/ }));
  await screen.findByRole('dialog', { name: 'AI 调用详情' });
  await act(async () => outcome === 'success' ? resolve(empty) : reject(new Error('stale list failure')));
  expect(screen.getAllByText('5001')).toHaveLength(2);
  expect(screen.queryByText('stale list failure')).not.toBeInTheDocument();
});
it('clears an applied provider filter from a successful no-match result', async () => {
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><BrowserRouter><AiInvocationsPage /></BrowserRouter></PlatformConsoleAuthProvider>);
  await screen.findByText('暂无 AI 调用记录');
  fireEvent.change(screen.getByLabelText('Provider'), { target: { value: 'example' } });
  await userEvent.click(screen.getByRole('button', { name: /查询/ }));

  expect(await screen.findByText('没有符合筛选条件的记录')).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: '清除筛选' }));

  expect(await screen.findByText('暂无 AI 调用记录')).toBeInTheDocument();
  expect(screen.getByLabelText('Provider')).toHaveValue('');
  expect(api.listAiInvocations).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 });
});

it('never renders request or response content to summary-only readers even when provided by a fixture', async () => {
  vi.spyOn(api, 'getAiInvocation').mockResolvedValue(invocation({
    request: 'fixture-private-input', result: 'fixture-private-result', requestStatus: 'AVAILABLE'
  }));
  window.history.replaceState({}, '', '/platform/ai/invocations?invocationId=5001');
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><BrowserRouter><AiInvocationsPage /></BrowserRouter></PlatformConsoleAuthProvider>);
  expect(await screen.findByRole('dialog', { name: 'AI 调用详情' })).toBeVisible();
  expect(screen.getByText('安全摘要')).toBeVisible();
  expect(screen.queryByText('请求信息')).not.toBeInTheDocument();
  expect(document.body).not.toHaveTextContent('fixture-private-input');
  expect(document.body).not.toHaveTextContent('fixture-private-result');
});

it('keeps a malformed exact ID in place and retains the draft for a combined search', async () => {
  const user = userEvent.setup();
  const detail = vi.spyOn(api, 'getAiInvocation');
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><BrowserRouter><AiInvocationsPage /></BrowserRouter></PlatformConsoleAuthProvider>);
  await screen.findByText('暂无 AI 调用记录');
  const provider = screen.getByLabelText('Provider');
  const id = screen.getByPlaceholderText('输入 AI 调用 ID');
  fireEvent.change(provider, { target: { value: 'demo' } });
  fireEvent.change(id, { target: { value: '9223372036854775808' } });
  expect(provider).toBeDisabled();
  await user.click(screen.getByRole('button', { name: /查询/ }));
  expect(await screen.findByText('请输入有效的调用 ID')).toBeVisible();
  expect(detail).not.toHaveBeenCalled();
  expect(api.getAiInvocationDebug).not.toHaveBeenCalled();
  expect(api.listAiInvocations).toHaveBeenCalledOnce();
  await user.clear(id);
  expect(provider).toBeEnabled();
  expect(provider).toHaveValue('demo');
  await user.click(screen.getByRole('button', { name: /查询/ }));
  await waitFor(() => expect(api.listAiInvocations).toHaveBeenLastCalledWith({
    pageNo: 1, pageSize: 20, providerCode: 'demo'
  }));
});

function invocation(overrides: Partial<AiInvocation> = {}): AiInvocation {
  return {
    invocationId: '5001',
    invocationType: 'AGENT_MODEL_TURN',
    useCaseCode: undefined,
    bizType: 'agent_run',
    bizId: '6001',
    templateVersion: undefined,
    providerCode: 'oneapi',
    modelName: 'gpt-5.6',
    asyncJobId: '7001',
    providerRequestId: 'provider-1',
    providerErrorCode: undefined,
    resultSummaryPayload: '{"safeSummary":"done"}',
    result: undefined,
    status: 'SUCCEEDED',
    attemptCount: 1,
    leaseExpiresAt: undefined,
    nextAttemptAt: undefined,
    lastAttemptAt: '2026-08-29T08:00:00Z',
    retentionExpiresAt: '2026-09-05T08:00:00Z',
    createdAt: '2026-08-29T08:00:00Z',
    completedAt: '2026-08-29T08:00:20Z',
    updatedAt: '2026-08-29T08:00:20Z',
    ...overrides
  };
}

function invocationDebug(overrides: Partial<AiInvocation> = {}): AiInvocationDebug {
  return {
    invocation: invocation(overrides),
    contextSnapshotPayload: '{"messageCount":1,"toolCount":0}',
    attempts: [{
      attemptId: '5101',
      attemptNo: 1,
      status: 'SUCCEEDED',
      providerRequestId: 'provider-1',
      safeErrorCode: undefined,
      summaryPayload: '{"safeSummary":"done"}',
      startedAt: '2026-08-29T08:00:00Z',
      finishedAt: '2026-08-29T08:00:20Z',
      durationMillis: 20000
    }]
  };
}
