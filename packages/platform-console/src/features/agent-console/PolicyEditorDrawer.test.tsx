import { App as AntdApp } from 'antd';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { PolicyEditorDrawer } from './PolicyEditorDrawer';

const agentApiMock = vi.hoisted(() => ({
  putAgentPolicy: vi.fn()
}));

vi.mock('../../shared/api/agentApi', () => agentApiMock);

const initialValues = {
  targetScope: 'TENANT' as const,
  scopeRefId: '',
  executionEnabled: false,
  maxModelTurns: 4,
  maxToolCalls: 8,
  maxWriteActions: 1,
  maxWallClockMillis: '300000',
  maxInputTokens: '16000',
  maxOutputTokens: '2000',
  maxOutputBytes: '65536',
  minimumRiskLevel: 'READ_ONLY' as const,
  minimumApprovalMode: 'NONE' as const,
  expectedVersion: '0'
};

describe('PolicyEditorDrawer', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it.each([
    ['最大模型轮次', 'maxModelTurns'],
    ['最大工具调用数', 'maxToolCalls'],
    ['最大写操作数', 'maxWriteActions']
  ])('requires a positive integer for %s before saving a policy', async (label, field) => {
    const user = userEvent.setup();
    agentApiMock.putAgentPolicy.mockResolvedValue({});
    const onClose = vi.fn();
    render(
      <AntdApp>
        <PolicyEditorDrawer
          open
          mode="edit"
          initialValues={initialValues}
          definitions={[]}
          capabilities={[]}
          loadDefinitionDetail={vi.fn()}
          onClose={onClose}
          onSaved={vi.fn().mockResolvedValue(undefined)}
        />
      </AntdApp>
    );
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    const input = screen.getByLabelText(label);

    for (const value of ['0', '1.5', '']) {
      await user.clear(input);
      if (value) await user.type(input, value);
      await user.click(screen.getByRole('button', { name: '完成' }));
      expect(await screen.findByText('请输入正整数')).toBeVisible();
      expect(input).toBeEnabled();
      expect(agentApiMock.putAgentPolicy).not.toHaveBeenCalled();
      expect(onClose).not.toHaveBeenCalled();
    }

    await user.type(input, '1');
    const stepper = within(input.closest('.ant-input-number') as HTMLElement);
    await user.click(stepper.getByRole('button', { name: 'Increase Value' }));
    expect(input).toHaveValue('2');
    await user.click(stepper.getByRole('button', { name: 'Decrease Value' }));
    expect(input).toHaveValue('1');
    fireEvent.keyDown(input, { key: 'ArrowUp', keyCode: 38 });
    expect(input).toHaveValue('2');
    fireEvent.keyDown(input, { key: 'ArrowDown', keyCode: 40 });
    expect(input).toHaveValue('1');
    await user.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(1));
    expect(agentApiMock.putAgentPolicy).toHaveBeenCalledWith('TENANT', undefined, expect.objectContaining({ [field]: 1 }));
  });

  it('checks duration and token and byte limits before saving a policy revision', async () => {
    const user = userEvent.setup();
    agentApiMock.putAgentPolicy.mockResolvedValue({});
    render(
      <AntdApp>
        <PolicyEditorDrawer open mode="edit" initialValues={initialValues} definitions={[]} capabilities={[]}
          loadDefinitionDetail={vi.fn()} onClose={vi.fn()} onSaved={vi.fn().mockResolvedValue(undefined)} />
      </AntdApp>
    );
    await user.click(screen.getByRole('button', { name: '下一步' }));
    const save = screen.getByRole('button', { name: '完成' });
    for (const [label, value] of [['最大耗时 ms', '0'], ['最大输入 Token', ''], ['最大输出 Token', '1.1'], ['最大输出字节', '9223372036854775808']]) {
      const field = screen.getByLabelText(label);
      fireEvent.change(field, { target: { value } });
      await user.click(save);
      await waitFor(() => expect(field).toHaveFocus());
      expect(agentApiMock.putAgentPolicy).not.toHaveBeenCalled();
      fireEvent.change(field, { target: { value: '1000' } });
    }
    await user.click(save);
    await waitFor(() => expect(agentApiMock.putAgentPolicy).toHaveBeenCalledTimes(1));
    expect(agentApiMock.putAgentPolicy.mock.calls[0][2]).toMatchObject({
      maxWallClockMillis: '1000', maxInputTokens: '1000', maxOutputTokens: '1000', maxOutputBytes: '1000'
    });
  });

  it('creates a tenant policy in two steps', async () => {
    agentApiMock.putAgentPolicy.mockResolvedValue({});
    render(
      <AntdApp>
        <PolicyEditorDrawer
          open
          mode="create"
          initialValues={initialValues}
          definitions={[]}
          capabilities={[{
            capabilityVersionId: '5001',
            metadataScope: 'TENANT',
            capabilityCode: 'saasforge.sandbox.run-code',
            capabilityVersion: 1,
            executionTarget: 'SANDBOX',
            status: 'ACTIVE',
            dataClassification: 'INTERNAL',
            requiredPermissions: [],
            allowedPrincipalTypes: ['SYS_USER'],
            allowedAuthenticationMethods: ['BEARER'],
            audiences: [],
            riskLevel: 'READ_ONLY',
            minimumApprovalMode: 'NONE',
            idempotencyMode: 'IDEMPOTENT',
            timeoutMillis: '30000',
            maxInputBytes: '1',
            maxOutputBytes: '1'
          }]}
          loadDefinitionDetail={vi.fn()}
          onClose={vi.fn()}
          onSaved={vi.fn().mockResolvedValue(undefined)}
        />
      </AntdApp>
    );
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(await screen.findByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.putAgentPolicy).toHaveBeenCalledWith('TENANT', undefined, expect.objectContaining({
      expectedVersion: '0'
    })));
    expect(screen.queryByLabelText('Scope Ref ID')).not.toBeInTheDocument();
  });
});
