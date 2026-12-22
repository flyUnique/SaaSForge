import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import type { FileParseCandidateItem, FileParseRequestRecord } from '../../entities/file-parsing/types';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { FileParsingRequestsPage } from './FileParsingRequestsPage';

const api = vi.hoisted(() => ({
  acceptFileParseCandidateItem: vi.fn(), bulkDeleteFileParseCandidateItems: vi.fn(), cancelFileParseRequest: vi.fn(),
  confirmFileParseCheckpoint: vi.fn(), deleteFileParseCandidateItem: vi.fn(), getFileParseCandidateItem: vi.fn(),
  getFileParseCheckpoint: vi.fn(), getFileParseRequest: vi.fn(), listFileParseCandidateItems: vi.fn(),
  listFileParseProfiles: vi.fn(), listFileParseRequests: vi.fn(), rejectFileParseCandidateItem: vi.fn(),
  rejectFileParseCheckpoint: vi.fn(), retryFileParseRequest: vi.fn(), retryFileParseStage: vi.fn()
}));
vi.mock('../../shared/api/fileParsingApi', () => api);

const read = 'file-parsing:request:read';
const remove = 'file-parsing:request:delete-candidate-item';
const retry = 'file-parsing:request:retry';
const sensitive = 'file-parsing:request:read-sensitive';
const review = 'file-parsing:request:review';
const item: FileParseCandidateItem = {
  candidateItemId: '701', requestId: '10', itemCode: 'synthetic-item', schemaVersion: '1', state: 'READY',
  candidateDigest: 'a'.repeat(64), qualityScore: 90, issueCount: 0, blockingIssueCount: 0,
  safeSummary: {}, versionNo: '7', createdAt: '2026-11-04T00:00:00Z', updatedAt: '2026-11-04T00:00:00Z'
};
const request: FileParseRequestRecord = {
  id: '10', requestId: '10', profileCode: 'fixture-profile', bizType: 'SYNTHETIC', bizId: 'test-only',
  status: 'CANDIDATE_READY', inputItemCount: 0, artifactCount: 0, groupCount: 0, candidateItemCount: 1,
  blockingIssueCount: 0, warningIssueCount: 0, safeSummary: {}, artifacts: [], groups: [], issues: [], stageTimeline: [],
  retryEligible: false, cancelEligible: false, detailStatusRevealed: false, asyncJobId: '9001',
  createdAt: '2026-11-04T00:00:00Z', versionNo: '3'
};

beforeEach(() => {
  api.listFileParseProfiles.mockResolvedValue([]);
  api.listFileParseRequests.mockResolvedValue({ items: [request], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
  api.getFileParseRequest.mockResolvedValue(request);
  api.getFileParseCheckpoint.mockResolvedValue(null);
  api.listFileParseCandidateItems.mockResolvedValue([item]);
  api.deleteFileParseCandidateItem.mockResolvedValue({});
});
afterEach(() => { cleanup(); vi.resetAllMocks(); });

it('connects delete and bulk-delete for a real SUPER_ADMIN permission context', async () => {
  renderWithDesign(subject(auth([], ['SUPER_ADMIN'])));
  await openDetail();
  expect(await screen.findByRole('button', { name: '删除候选项' })).toBeVisible();
  expect(screen.getByRole('button', { name: '批量删除' })).toBeVisible();
  expect(api.getFileParseCandidateItem).not.toHaveBeenCalled();
});

it.each(['CANDIDATE_READY', 'PARTIALLY_READY'] as const)('allows deletion from %s without sensitive-read or review permission', async (status) => {
  api.getFileParseRequest.mockResolvedValue({ ...request, status });
  api.listFileParseCandidateItems.mockResolvedValueOnce([item]).mockResolvedValue([]);
  renderWithDesign(subject(auth([read, remove])));
  await openDetail();
  const removeButton = await screen.findByRole('button', { name: '删除候选项' });
  expect(removeButton).toBeEnabled();
  expect(screen.getByRole('button', { name: '批量删除' })).toBeVisible();
  expect(screen.queryByRole('button', { name: '加载敏感详情' })).not.toBeInTheDocument();
  await userEvent.click(removeButton);
  await waitFor(() => expect(api.deleteFileParseCandidateItem).toHaveBeenCalledWith('10', '701', {
    candidateItemVersionNo: '7', candidateDigest: 'a'.repeat(64)
  }));
  expect(api.getFileParseCandidateItem).not.toHaveBeenCalled();
});

it.each([{ permissions: [read] }, { permissions: [read, sensitive, review] }])('keeps delete controls hidden without their permission: %j', async ({ permissions }) => {
  renderWithDesign(subject(auth(permissions)));
  await openDetail();
  await screen.findByText('synthetic-item');
  expect(screen.queryByRole('button', { name: '删除候选项' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '批量删除' })).not.toBeInTheDocument();
  expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
  expect(api.deleteFileParseCandidateItem).not.toHaveBeenCalled();
});

it('removes stale delete controls and selection when permission is revoked in the same authenticated session', async () => {
  const view = renderWithDesign(subject(auth([read, remove])));
  await openDetail();
  expect(await screen.findByRole('button', { name: '批量删除' })).toBeVisible();
  const boxes = screen.getAllByRole('checkbox');
  await userEvent.click(boxes[boxes.length - 1]!);
  expect(screen.getByText('已选择 1 项')).toBeVisible();
  view.rerender(subject(auth([read])));
  expect(screen.queryByRole('button', { name: '删除候选项' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '批量删除' })).not.toBeInTheDocument();
  await openDetail();
  await screen.findByText('synthetic-item');
  expect(screen.queryByRole('button', { name: '删除候选项' })).not.toBeInTheDocument();
  expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
  expect(api.deleteFileParseCandidateItem).not.toHaveBeenCalled();
});

it.each([false, true])('honors the stage retry permission for an eligible receipt (%s)', async (canRetry) => {
  api.getFileParseRequest.mockResolvedValue({
    ...request, status: 'FAILED', retryEligible: true, stageTimeline: [{
      receiptId: '401', stageCode: 'EXTRACT', stageOrder: 6, processorCode: 'fixture.extract', processorVersion: '1',
      stageAttempt: 1, jobAttempt: 1, executionTarget: 'IN_PROCESS', invocationCode: 'fixture-extract', status: 'FAILED',
      errorCode: 'FIXTURE_ERROR', retryable: true, createdAt: request.createdAt, safeMetrics: {}, durationMs: 3000
    }]
  });
  renderWithDesign(subject(auth(canRetry ? [read, retry] : [read])));
  await openDetail();
  await userEvent.click(screen.getByRole('tab', { name: '执行与恢复' }));

  const details = within(screen.getByRole('region', { name: '抽取阶段详情' }));
  expect(details.getByText('FIXTURE_ERROR')).toBeVisible();
  if (canRetry) {
    await userEvent.click(details.getByRole('button', { name: '重试阶段' }));
    expect(api.retryFileParseStage).toHaveBeenCalledWith('10', 'EXTRACT');
  } else {
    expect(details.queryByRole('button', { name: '重试阶段' })).not.toBeInTheDocument();
    expect(api.retryFileParseStage).not.toHaveBeenCalled();
  }
});

async function openDetail() {
  const row = await screen.findByRole('row', { name: /SYNTHETIC.*test-only/ });
  await userEvent.click(within(row).getByRole('button', { name: /详情/ }));
  await screen.findByText('文件解析任务：10');
}

function subject(value: PlatformConsoleAuthState) {
  return <PlatformConsoleAuthProvider auth={value}><MemoryRouter initialEntries={['/platform/file-parsing/requests?profileCode=fixture-profile']}><FileParsingRequestsPage /></MemoryRouter></PlatformConsoleAuthProvider>;
}

function auth(permissions: string[], roles: string[] = []): PlatformConsoleAuthState {
  return {
    me: { app: { appId: '2', appCode: 'platform', appName: '平台', appVersion: '0' }, dataScopes: [],
      tenant: { tenantId: '9', tenantCode: 'admin', tenantName: '测试租户', tenantType: 'ADMIN', tenantVersion: '0' },
      principal: { principalType: 'SYS_USER', principalId: '1', displayName: '测试用户', userType: 'INTERNAL' },
      roleCodes: roles, permissionCodes: permissions, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' },
    sessionVersion: 'permission-fixture', permissionsSet: new Set(permissions), rolesSet: new Set(roles), availableTenants: [],
    isAuthenticated: true, isInitializing: false, isSwitchingTenant: false,
    logout: vi.fn(), refreshMe: async () => null, loadAvailableTenants: async () => [], switchTenant: async () => undefined
  };
}
