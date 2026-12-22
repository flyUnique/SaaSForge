import { App as AntdApp } from 'antd';
import type { ReactNode } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { cleanup, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from '../../shared/api/authSessionStorage';
import { AsyncJobsPage } from './AsyncJobsPage';

vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode }) => <>{children}</>
}));

describe('AsyncJobsPage execution scope', () => {
  afterEach(() => {
    cleanup();
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('uses one page heading and keeps the task table and refresh discoverable', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true,
      data: { items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: '0', hasNext: false } }) }));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    render(<MemoryRouter><AntdApp><AsyncJobsPage /></AntdApp></MemoryRouter>);

    const heading = screen.getByRole('heading', { level: 1, name: '异步任务' });
    expect(within(heading.closest('header')!).getByRole('button', { name: '刷新' })).toBeInTheDocument();
    const table = screen.getByRole('region', { name: '异步任务' });
    expect(within(table).queryByText('异步任务')).not.toBeInTheDocument();
    expect(await within(table).findByText('暂无数据')).toBeInTheDocument();
  });

  it.each(['METADATA_ROUTE_OBSERVATION', 'another-job'])('explains registered observation results for %s', async (jobType) => {
    const record = {
      jobId: '301', tenantId: '10', jobType, executionScope: 'APP', sourceAppId: '2',
      payload: {}, maxAttempts: 3, triggerMode: 'SCHEDULED', priority: 0,
      status: 'SUCCEEDED', attempts: 190, progressPercent: 100,
      resultPayload: { policyId: '901', revision: '4', outcome: 'INSUFFICIENT_SAMPLES',
        sampleCount: '0', failureCount: '0', windowComplete: true },
      createdAt: '2026-09-20T00:00:00Z', updatedAt: '2026-09-20T00:01:00Z', versionNo: '1', steps: []
    };
    vi.stubGlobal('fetch', vi.fn().mockImplementation(async (url: string) => ({
      ok: true, json: async () => ({ success: true, data: url.includes('?')
        ? { items: [{ ...record, canRetry: false, canCancel: false }], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false } : record })
    })));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    render(<MemoryRouter><AntdApp><AsyncJobsPage /></AntdApp></MemoryRouter>);
    await userEvent.click(await screen.findByRole('button', { name: '查看' }));
    const dialog = await screen.findByRole('dialog');
    if (jobType === 'METADATA_ROUTE_OBSERVATION') {
      expect(within(dialog).getByText('901 · 修订 4')).toBeInTheDocument();
      expect(within(dialog).getByText('INSUFFICIENT_SAMPLES · 观察完成')).toBeInTheDocument();
      expect(within(dialog).getByText('样本')).toBeInTheDocument();
      expect(within(dialog).getByText('失败')).toBeInTheDocument();
    } else {
      expect(within(dialog).queryByText('901 · 修订 4')).not.toBeInTheDocument();
      expect(within(dialog).queryByText('INSUFFICIENT_SAMPLES · 观察完成')).not.toBeInTheDocument();
    }
    expect(within(dialog).getByText('执行结果')).toBeInTheDocument();
  });

  it.each([
    { executionScope: 'APP', sourceAppId: '2', label: '应用执行', attempts: 190 },
    { executionScope: 'PLATFORM', sourceAppId: null, label: '平台执行' },
    { executionScope: 'APP', sourceAppId: '2', label: '应用执行' }
  ])('shows $label and independent execution counters', async ({ executionScope, sourceAppId, label, attempts = 1 }) => {
    const user = userEvent.setup();
    const record = {
      jobId: '301', tenantId: '10', jobType: 'scheduled-task', executionScope, sourceAppId,
      payload: {}, maxAttempts: 3, triggerMode: 'SCHEDULED', priority: 0,
      status: 'SUCCEEDED', attempts, progressPercent: 100, resultPayload: {},
      createdAt: '2026-09-20T00:00:00Z', updatedAt: '2026-09-20T00:01:00Z', versionNo: '1', steps: []
    };
    vi.stubGlobal('fetch', vi.fn().mockImplementation(async (url: string) => ({
      ok: true,
      json: async () => ({ success: true, data: url.includes('?')
        ? { items: [{ ...record, canRetry: false, canCancel: false }], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false }
        : record })
    })));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    render(<MemoryRouter><AntdApp><AsyncJobsPage /></AntdApp></MemoryRouter>);

    expect(await screen.findByText(label)).toBeInTheDocument();
    expect(screen.queryByText(`${attempts} / 3`)).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '查看' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText('任务详情')).toBeInTheDocument();
    expect(within(dialog).getByText(label)).toBeInTheDocument();
    expect(within(dialog).getByText('累计执行次数')).toBeInTheDocument();
    expect(within(dialog).getByText('单轮尝试上限')).toBeInTheDocument();
    if (sourceAppId) {
      expect(within(dialog).getByText(sourceAppId)).toBeInTheDocument();
    }
  });

  it('separates installation progress from continuation and failure retries', async () => {
    const record = {
      jobId: '301', tenantId: '10', jobType: 'METADATA_RELEASE_INSTALL', executionScope: 'APP', sourceAppId: '2',
      payload: {}, maxAttempts: 3, triggerMode: 'SCHEDULED', priority: 0,
      status: 'SUCCEEDED', attempts: 7, retryAttempts: 0, progressPercent: 100,
      progressDescription: '已安装 7/7 项', resultPayload: { completedResources: 7, totalResources: 7 },
      createdAt: '2026-09-20T00:00:00Z', updatedAt: '2026-09-20T00:01:00Z', versionNo: '1', steps: []
    };
    vi.stubGlobal('fetch', vi.fn().mockImplementation(async (url: string) => ({
      ok: true, json: async () => ({ success: true, data: url.includes('?')
        ? { items: [{ ...record, canRetry: false, canCancel: false }], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false } : record })
    })));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    render(<MemoryRouter><AntdApp><AsyncJobsPage /></AntdApp></MemoryRouter>);
    await userEvent.click(await screen.findByRole('button', { name: '查看' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText('已安装 7/7 项')).toBeInTheDocument();
    expect(within(dialog).getByText('本轮重试次数').closest('tr')).toHaveTextContent('0 次');
  });

  it('opens a linked task even when it is absent from the current list and preserves its Long ID', async () => {
    const jobId = '9007199254740994';
    const record = {
      jobId, tenantId: '10', jobType: 'DATA_RETENTION', executionScope: 'PLATFORM', sourceAppId: null,
      payload: {}, maxAttempts: 3, triggerMode: 'SCHEDULED', priority: 0,
      status: 'SUCCEEDED', attempts: 1, progressPercent: 100, resultPayload: { dryRun: true },
      createdAt: '2026-10-02T00:00:00Z', updatedAt: '2026-10-02T00:01:00Z', versionNo: '1', steps: []
    };
    const fetchMock = vi.fn().mockImplementation(async (url: string) => ({
      ok: true, json: async () => ({ success: true, data: url.includes('/async-jobs?')
        ? { items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: '0', hasNext: false }
        : record })
    }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    render(<MemoryRouter initialEntries={[`/platform/async-jobs?jobId=${jobId}`]}><AntdApp><AsyncJobsPage /></AntdApp></MemoryRouter>);
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText(jobId)).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([url]) => String(url).endsWith(`/async-jobs/${jobId}`))).toBe(true);
  });

  it('rejects a malformed linked task ID without requesting its detail', async () => {
    const fetchMock = vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true,
      data: { items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: '0', hasNext: false } }) });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    render(<MemoryRouter initialEntries={['/platform/async-jobs?jobId=invalid']}><AntdApp><AsyncJobsPage /></AntdApp></MemoryRouter>);
    expect(await screen.findByText('任务链接中的 ID 无效')).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([url]) => String(url).includes('/async-jobs/'))).toBe(false);
  });
  it.each(['scheduled-http-callback','ordinary-without-permission','http-callback','credential-oauth-operation','notification.send-delivery','workflow-http'])('does not offer unsafe manual replay for %s', async jobType => {
    const record = { jobId:'301',tenantId:'10',sourceAppId:'2',executionScope:'APP',jobType,bizType:'http_endpoint_profile',bizId:'9',
      idempotencyKey:jobType==='notification.send-delivery'?'notification:delivery:9:http:1':undefined,
      payload:{},maxAttempts:1,triggerMode:'THREAD',priority:0,status:'FAILED',attempts:1,progressPercent:0,resultPayload:{},
      lastError:'HTTP_OUTCOME_UNKNOWN',createdAt:'2026-09-20T00:00:00Z',updatedAt:'2026-09-20T00:01:00Z',versionNo:'1',steps:[] };
    const limited = jobType === 'ordinary-without-permission';
    const summary = { ...record, canRetry: false, canCancel: false, readOnlyReason: limited ? 'PERMISSION' : 'DEDICATED' };
    vi.stubGlobal('fetch',vi.fn().mockResolvedValue({ok:true,json:async()=>({success:true,data:{items:[summary],total:'1',pageNo:1,pageSize:20,totalPages:'1',hasNext:false}})}));
    setAuthSession({accessToken:'access-token',accessTokenExpiresAt:'2099-01-01T00:00:00Z',refreshToken:'fixture-refresh',refreshTokenExpiresAt:'2099-02-01T00:00:00Z',sessionId:'9001'});
    render(<MemoryRouter><AntdApp><AsyncJobsPage /></AntdApp></MemoryRouter>);
    expect(await screen.findByRole('button',{name:'查看'})).toBeInTheDocument();
    expect(screen.getByText(limited ? '仅有查看权限' : '由所属模块管理')).toBeInTheDocument();
    expect(screen.queryByRole('button',{name:'重试'})).not.toBeInTheDocument();
  });

});
