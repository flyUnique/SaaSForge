import { App, Input } from 'antd';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { MessageChannelAccountModal } from './MessageChannelAccountModal';

vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => ({ rolesSet: new Set(), permissionsSet: new Set(), isAuthenticated: false })
}));

vi.mock('../../features/credentials/CredentialSelect', () => ({
  CredentialSelect: ({ label, value, onChange, scope, kinds }: {
    label: string; value?: string; onChange?: (value: string) => void; scope: string; kinds: string[];
  }) => <Input aria-label={label} value={value} onChange={event => onChange?.(event.target.value)}
    data-scope={scope} data-kind={kinds[0]} />
}));

describe('DingTalk notification account', () => {
  const account = {
    id: '17', channel: 'DINGTALK', providerCode: 'ops', accountName: 'Ops', priority: 0, status: 'ENABLED',
    configPayload: '{}', atAll: false, credentialConfigured: true, createdAt: '', updatedAt: '', versionNo: '14',
    dingTalkConfiguration: {
      endpoint: 'https://oapi.dingtalk.com/robot/send', tokenCredentialId: '32', signingCredentialId: '37',
      tokenBindingId: '42', signingBindingId: '47', policyRevision: '3'
    }
  } as const;

  it('renames with the owner CAS and leaves the existing credential identity untouched', async () => {
    const submit = vi.fn();
    render(<App><MessageChannelAccountModal open saving={false} account={account} onCancel={() => {}} onSubmit={submit} /></App>);
    fireEvent.change(await screen.findByLabelText('账号名称'), { target: { value: 'Incident room' } });
    fireEvent.click(screen.getByRole('button', { name: /^保\s*存$/ }));
    await waitFor(() => expect(submit).toHaveBeenCalledOnce());
    const sent = submit.mock.calls[0][0];
    expect(sent).toMatchObject({ accountName: 'Incident room', expectedVersion: '14' });
    expect(sent).not.toHaveProperty('configPayload');
    expect(sent).not.toHaveProperty('dingTalkSelection');
  });

  it.each(['{"ref":9007199254740993}', '{"items":[2,"keep"]}', '{"key":1,"key":2}', '{bad'])(
    'does not overwrite unsupported stored configuration on a rename (%s)', async configPayload => {
      const submit = vi.fn();
      render(<App><MessageChannelAccountModal open saving={false} account={{ ...account, configPayload }}
        onCancel={() => {}} onSubmit={submit} /></App>);
      await screen.findByText(/本次保存将保留原配置/);
      expect(screen.queryByRole('button', { name: '新增配置项' })).not.toBeInTheDocument();
      fireEvent.change(screen.getByLabelText('账号名称'), { target: { value: 'Updated' } });
      fireEvent.click(screen.getByRole('button', { name: /^保\s*存$/ }));
      await waitFor(() => expect(submit).toHaveBeenCalledOnce());
      expect(submit.mock.calls[0][0]).toMatchObject({ accountName: 'Updated', expectedVersion: '14' });
      expect(submit.mock.calls[0][0]).not.toHaveProperty('configPayload');
    }
  );

  it('submits the edited configuration only when it is explicitly changed', async () => {
    const submit = vi.fn();
    render(<App><MessageChannelAccountModal open saving={false} account={{ ...account, configPayload: '{"mode":"alpha"}' }}
      onCancel={() => {}} onSubmit={submit} /></App>);
    fireEvent.change(await screen.findByLabelText('通道账号配置值 1'), { target: { value: 'beta' } });
    fireEvent.click(screen.getByRole('button', { name: /^保\s*存$/ }));
    await waitFor(() => expect(submit).toHaveBeenCalledWith(expect.objectContaining({ configPayload: '{"mode":"beta"}' })));
  });

  it('selects typed tenant references and explicitly clears optional signing', async () => {
    const submit = vi.fn();
    render(<App><MessageChannelAccountModal open saving={false} account={account} onCancel={() => {}} onSubmit={submit} /></App>);
    fireEvent.click(await screen.findByLabelText('更改机器人目标或凭据'));
    const token = await screen.findByLabelText('访问令牌凭据');
    expect(token).toHaveAttribute('data-scope', 'tenant');
    expect(token).toHaveAttribute('data-kind', 'API_KEY');
    const signing = screen.getByRole('textbox', { name: '签名凭据' });
    expect(signing).toHaveAttribute('data-kind', 'SIGNING_KEY');
    fireEvent.change(token, { target: { value: '33' } });
    fireEvent.change(signing, { target: { value: '' } });
    fireEvent.click(screen.getByRole('button', { name: /^保\s*存$/ }));
    await waitFor(() => expect(submit).toHaveBeenCalledOnce());
    const sent = submit.mock.calls[0][0];
    expect(sent).toMatchObject({
      expectedVersion: '14', dingTalkSelection: { endpoint: account.dingTalkConfiguration.endpoint, tokenCredentialId: '33' }
    });
    expect(sent.dingTalkSelection.signingCredentialId).toBeFalsy();
    expect(sent).not.toHaveProperty('webhookUrl');
    expect(sent).not.toHaveProperty('signingSecret');
  });
});
