import { App as AntdApp } from 'antd';
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { AgentApprovalPreview } from '../../entities/agent/types';
import { AgentApprovalDecisionDrawer } from './AgentApprovalDecisionDrawer';

const api = vi.hoisted(() => ({ getAgentApprovalPreview: vi.fn(), approveAgentApproval: vi.fn(), rejectAgentApproval: vi.fn() }));
vi.mock('../../shared/api/agentApi', () => api);

function preview(overrides: Partial<AgentApprovalPreview> = {}): AgentApprovalPreview {
  return {
    detail: { approval: { approvalId: '80', runId: '60', stepId: '61', toolCallId: '62', mode: 'DUAL',
      riskLevel: 'BUSINESS_MUTATION', status: 'PENDING', requiredDecisionCount: 2, acceptedDecisionCount: 0,
      createdAt: '2026-09-08T00:00:00Z', versionNo: '1' }, decisions: [] },
    capabilityCode: 'order.update', capabilityVersion: '1', requesterType: 'SYS_USER', requesterId: '9',
    arguments: { title: '待确认变更', password: '[MASKED]' }, argumentsAvailable: true,
    previewTruncated: false, canDecide: true, ...overrides
  };
}

function show(onDecided = vi.fn()) {
  return render(<AntdApp><AgentApprovalDecisionDrawer open approvalId="80" canDecide onClose={vi.fn()} onDecided={onDecided} /></AntdApp>);
}

describe('AgentApprovalDecisionDrawer', () => {
  afterEach(() => { cleanup(); vi.useRealTimers(); vi.resetAllMocks(); });

  it('blocks closing an in-flight decision and keeps its tracked attempt', async () => {
    api.getAgentApprovalPreview.mockResolvedValue(preview());
    api.approveAgentApproval.mockReturnValue(new Promise(() => undefined));
    const onClose = vi.fn();
    render(<AntdApp><AgentApprovalDecisionDrawer open approvalId="80" canDecide onClose={onClose} /></AntdApp>);
    await screen.findByText('order.update · v1');
    fireEvent.change(screen.getByLabelText('审批原因'), { target: { value: '已核对' } });
    fireEvent.click(screen.getByRole('button', { name: '批准执行' }));
    await waitFor(() => expect(api.approveAgentApproval).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole('button', { name: '关闭' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '关闭审批' })).toBeDisabled();
    expect(onClose).not.toHaveBeenCalled();
  });

  it('shows frozen arguments and truncation and explains why self approval is unavailable', async () => {
    api.getAgentApprovalPreview.mockResolvedValue(preview({ previewTruncated: true, canDecide: false,
      decisionUnavailableReason: 'AGENT_APPROVAL_SELF_DECISION_FORBIDDEN' }));
    show();
    expect(await screen.findByText(/待确认变更/)).toBeInTheDocument();
    expect(screen.getByText(/预览已截断/)).toBeInTheDocument();
    expect(screen.getByText(/不能审批自己发起的操作/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '批准执行' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '拒绝执行' })).toBeDisabled();
  });

  it('reloads another approver’s first vote in an open dual approval without losing the reason', async () => {
    const initial = preview();
    const updated = preview({ detail: { ...initial.detail,
      approval: { ...initial.detail.approval, acceptedDecisionCount: 1, versionNo: '2' } } });
    api.getAgentApprovalPreview.mockResolvedValueOnce(initial).mockResolvedValueOnce(updated);
    show();
    await screen.findByText('0 / 2');
    fireEvent.change(screen.getByLabelText('审批原因'), { target: { value: '保留审批原因' } });
    fireEvent.click(screen.getByRole('button', { name: '刷新审批' }));
    expect(await screen.findByText('1 / 2')).toBeVisible();
    expect(screen.getByLabelText('审批原因')).toHaveValue('保留审批原因');
    expect(api.approveAgentApproval).not.toHaveBeenCalled();
  });

  it('requires an editable reason and retries the same decision without duplicating after a refresh failure', async () => {
    api.getAgentApprovalPreview.mockResolvedValue(preview());
    api.approveAgentApproval.mockRejectedValueOnce(new Error('网络异常')).mockResolvedValue({ detail: preview().detail });
    const onDecided = vi.fn().mockRejectedValue(new Error('列表刷新失败'));
    show(onDecided);
    await screen.findByText('order.update · v1');
    expect(screen.getByRole('button', { name: '批准执行' })).toBeDisabled();
    fireEvent.change(screen.getByLabelText('审批原因'), { target: { value: '已核对订单修改范围' } });
    fireEvent.click(screen.getByRole('button', { name: '批准执行' }));
    await screen.findByText('网络异常');
    expect(screen.getByRole('button', { name: '刷新审批' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '拒绝执行' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '批准执行' }));
    await waitFor(() => expect(onDecided).toHaveBeenCalledTimes(1));
    const first = api.approveAgentApproval.mock.calls[0];
    expect(first?.[1]).toMatchObject({ safeReason: '已核对订单修改范围', decisionEventId: expect.any(String) });
    expect(api.approveAgentApproval.mock.calls[1]).toEqual(first);
    expect(await screen.findByText(/决定已提交，但列表刷新失败/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '批准执行' })).toBeDisabled();
    expect(api.approveAgentApproval).toHaveBeenCalledTimes(2);
  });

  it('disables the decision when a preview expires while the drawer remains open', async () => {
    vi.useFakeTimers();
    const current = preview();
    current.detail.approval.expiresAt = new Date(Date.now() + 1000).toISOString();
    api.getAgentApprovalPreview.mockResolvedValue(current);
    show();
    await act(async () => {});
    fireEvent.change(screen.getByLabelText('审批原因'), { target: { value: '核对完成' } });
    expect(screen.getByRole('button', { name: '批准执行' })).not.toBeDisabled();
    await act(async () => { await vi.advanceTimersByTimeAsync(1001); });
    expect(screen.getByRole('button', { name: '批准执行' })).toBeDisabled();
    expect(screen.getByText(/审批已过期/)).toBeInTheDocument();
  });

  it('keeps a completed approval readable and disables submitting a new decision', async () => {
    api.getAgentApprovalPreview.mockResolvedValue(preview());
    const onClose = vi.fn();
    const view = render(<AntdApp><AgentApprovalDecisionDrawer open approvalId="80" canDecide onClose={onClose} /></AntdApp>);
    await screen.findByText(/待确认变更/);
    fireEvent.change(screen.getByLabelText('审批原因'), { target: { value: '核对完成' } });
    expect(screen.getByRole('button', { name: '批准执行' })).toBeEnabled();
    view.rerender(<AntdApp><AgentApprovalDecisionDrawer open approvalId="80" approvalPending={false} canDecide onClose={onClose} /></AntdApp>);
    expect(screen.getByText(/待确认变更/)).toBeVisible();
    expect(screen.getByText('该操作已结束等待审批。')).toBeVisible();
    expect(screen.getByRole('button', { name: '批准执行' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '拒绝执行' })).toBeDisabled();
    expect(api.approveAgentApproval).not.toHaveBeenCalled();
  });

  it('can confirm the same unknown decision after its deadline without creating a new decision', async () => {
    vi.useFakeTimers();
    const current = preview();
    current.detail.approval.expiresAt = new Date(Date.now() + 1000).toISOString();
    api.getAgentApprovalPreview.mockResolvedValue(current);
    api.approveAgentApproval.mockRejectedValueOnce(new Error('响应丢失')).mockResolvedValue({ detail: current.detail });
    show();
    await act(async () => {});
    fireEvent.change(screen.getByLabelText('审批原因'), { target: { value: '核对完成' } });
    fireEvent.click(screen.getByRole('button', { name: '批准执行' }));
    await act(async () => {});
    await act(async () => { await vi.advanceTimersByTimeAsync(1001); });
    expect(screen.getByRole('button', { name: '批准执行' })).not.toBeDisabled();
    expect(screen.getByRole('button', { name: '拒绝执行' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '批准执行' }));
    await act(async () => {});
    expect(api.approveAgentApproval.mock.calls[1]).toEqual(api.approveAgentApproval.mock.calls[0]);
    await act(async () => { await vi.advanceTimersByTimeAsync(100); });
    expect(screen.getByText('审批决定已提交')).toBeVisible();
    expect(within(screen.getByRole('dialog')).queryByText('审批决定已提交')).not.toBeInTheDocument();
  });

  it('does not reveal an old response after switching approvals', async () => {
    let resolveOld!: (value: AgentApprovalPreview) => void;
    api.getAgentApprovalPreview.mockImplementation((id: string) => id === '80'
      ? new Promise<AgentApprovalPreview>((resolve) => { resolveOld = resolve; })
      : Promise.resolve(preview({ capabilityCode: 'current.tool' })));
    const view = show();
    view.rerender(<AntdApp><AgentApprovalDecisionDrawer open approvalId="81" canDecide onClose={vi.fn()} /></AntdApp>);
    await screen.findByText('current.tool · v1');
    resolveOld(preview({ capabilityCode: 'stale.tool' }));
    await waitFor(() => expect(screen.queryByText('stale.tool · v1')).not.toBeInTheDocument());
  });
});
