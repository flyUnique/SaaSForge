import { BrowserRouter, HashRouter } from 'react-router-dom';
import { cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import { AiInvocationsPage } from './AiInvocationsPage';

const aiInvocationApiMock = vi.hoisted(() => ({
  getAiInvocation: vi.fn(),
  getAiInvocationDebug: vi.fn(),
  listAiInvocations: vi.fn()
}));

vi.mock('../../shared/api/aiInvocationApi', () => aiInvocationApiMock);
vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode }) => <>{children}</>
}));

describe('AiInvocationsPage', () => {
  beforeEach(() => {
    aiInvocationApiMock.listAiInvocations.mockResolvedValue({
      items: [invocation()],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });
    aiInvocationApiMock.getAiInvocation.mockResolvedValue(invocation({ result: '{"text":"done"}', request: '{"systemPrompt":"synthetic prompt"}', requestStatus: 'AVAILABLE' }));
    aiInvocationApiMock.getAiInvocationDebug.mockResolvedValue(invocationDebug());
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
    window.history.replaceState({}, '', '/');
  });

  it('loads invocation list and opens detail drawer with safe/sensitive payload sections', async () => {
    const user = userEvent.setup();
    renderPage();

    const row = await screen.findByRole('row', { name: /agent_run/ });
    expect(within(row).getByText('AGENT_MODEL_TURN')).toBeInTheDocument();
    expect(within(row).getByText('成功')).toBeInTheDocument();
    expect(screen.getByPlaceholderText('输入 AI 调用 ID')).toBeInTheDocument();

    await user.click(within(row).getByRole('button', { name: /查看/ }));

    expect(await screen.findByText('AI 调用详情')).toBeInTheDocument();
    expect(screen.getByText('安全摘要')).toBeInTheDocument();
    expect(screen.getByText('请求信息')).toBeInTheDocument();
    expect(screen.getByText('响应结果')).toBeInTheDocument();
    expect(screen.getByText(/synthetic prompt/)).toBeInTheDocument();
    expect(screen.getByText(/"text": "done"/)).toBeInTheDocument();
    expect(aiInvocationApiMock.getAiInvocation).toHaveBeenCalledWith('5001');
  });

  it('explains cleared historical requests and does not mistake the response for the request', async () => {
    aiInvocationApiMock.getAiInvocation.mockResolvedValue(invocation({ result: '{"text":"done"}', requestStatus: 'REDACTED' }));
    window.history.replaceState({}, '', '/platform/ai/invocations?invocationId=5001');
    renderPage();
    expect(await screen.findByText(/请求正文已清除，无法恢复/)).toBeInTheDocument();
    expect(screen.getByText(/"text": "done"/)).toBeInTheDocument();
  });

  it('folds inline image data while keeping the complete request available', async () => {
    const user = userEvent.setup();
    aiInvocationApiMock.getAiInvocation.mockResolvedValue(invocation({
      request: '{"messages":[{"url":"data:image/png;base64,c3ludGhldGlj"}]}', requestStatus: 'AVAILABLE'
    }));
    window.history.replaceState({}, '', '/platform/ai/invocations?invocationId=5001');
    renderPage();
    expect(await screen.findByText(/图片数据已折叠，共 12 字符/)).toBeInTheDocument();
    expect(screen.queryByText(/c3ludGhldGlj/)).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '展开图片 Base64' }));
    expect(screen.getByText(/data:image\/png;base64,c3ludGhldGlj/)).toBeInTheDocument();
  });

  it('surfaces the backend list error instead of a generic failure', async () => {
    aiInvocationApiMock.listAiInvocations.mockRejectedValue(
      new ApiError('validation', 'AI feature is not configured', 422, 'AI_FEATURE_UNAVAILABLE')
    );

    renderPage();

    expect(await screen.findByText('AI feature is not configured')).toBeInTheDocument();
  });

  it('loads a single invocation by id without reusing stale list filters', async () => {
    const user = userEvent.setup();
    renderPage();

    await screen.findByRole('row', { name: /agent_run/ });
    await user.type(screen.getByPlaceholderText('输入 AI 调用 ID'), '5001');
    await user.click(screen.getByRole('button', { name: /查询/ }));

    await waitFor(() => expect(aiInvocationApiMock.getAiInvocation).toHaveBeenCalledWith('5001'));
    expect(aiInvocationApiMock.listAiInvocations).toHaveBeenCalledTimes(1);
  });

  it('reads the router query and resets just the invocation id', async () => {
    const user = userEvent.setup();
    window.history.replaceState({}, '', '/preview/#/platform/ai/invocations?invocationId=5001&source=studio');
    render(<HashRouter><AntdApp><AiInvocationsPage /></AntdApp></HashRouter>);
    const dialog = await screen.findByRole('dialog', { name: 'AI 调用详情' });
    expect(aiInvocationApiMock.getAiInvocation).toHaveBeenCalledWith('5001');
    await user.click(within(dialog).getAllByRole('button', { name: '关闭' }).at(-1)!);
    await user.click(screen.getByRole('button', { name: /^重\s*置$/ }));
    await waitFor(() => expect(aiInvocationApiMock.listAiInvocations).toHaveBeenCalledTimes(1));
    expect(window.location.hash).toBe('#/platform/ai/invocations?source=studio');
    expect(screen.getByPlaceholderText('输入 AI 调用 ID')).toHaveValue('');
  });

  it('opens the invocation passed by Agent Studio in the URL', async () => {
    window.history.replaceState({}, '', '/platform/ai/invocations?invocationId=5001');

    renderPage();

    await waitFor(() => expect(aiInvocationApiMock.getAiInvocation).toHaveBeenCalledWith('5001'));
    expect(screen.getByPlaceholderText('输入 AI 调用 ID')).toHaveValue('5001');
    expect(await screen.findByText('AI 调用详情')).toBeInTheDocument();
    expect(aiInvocationApiMock.listAiInvocations).not.toHaveBeenCalled();
  });
});

function renderPage() {
  render(
    <AntdApp>
      <BrowserRouter><AiInvocationsPage /></BrowserRouter>
    </AntdApp>
  );
}

function invocation(overrides: Record<string, unknown> = {}) {
  return {
    invocationId: '5001',
    invocationType: 'AGENT_MODEL_TURN',
    useCaseCode: null,
    bizType: 'agent_run',
    bizId: '6001',
    templateVersion: null,
    providerCode: 'oneapi',
    modelName: 'gpt-5.6',
    asyncJobId: '7001',
    providerRequestId: 'provider-1',
    providerErrorCode: null,
    resultSummaryPayload: '{"safeSummary":"done"}',
    result: null,
    status: 'SUCCEEDED',
    attemptCount: 1,
    leaseExpiresAt: null,
    nextAttemptAt: null,
    lastAttemptAt: '2026-08-29T08:00:00Z',
    retentionExpiresAt: '2026-09-05T08:00:00Z',
    createdAt: '2026-08-29T08:00:00Z',
    completedAt: '2026-08-29T08:00:20Z',
    updatedAt: '2026-08-29T08:00:20Z',
    ...overrides
  };
}

function invocationDebug(overrides: Record<string, unknown> = {}) {
  return {
    invocation: invocation(overrides),
    contextSnapshotPayload: '{"messageCount":1,"toolCount":0}',
    attempts: [{
      attemptId: '5101',
      attemptNo: 1,
      status: 'SUCCEEDED',
      providerRequestId: 'provider-1',
      safeErrorCode: null,
      summaryPayload: '{"safeSummary":"done"}',
      startedAt: '2026-08-29T08:00:00Z',
      finishedAt: '2026-08-29T08:00:20Z',
      durationMillis: 20000
    }]
  };
}
