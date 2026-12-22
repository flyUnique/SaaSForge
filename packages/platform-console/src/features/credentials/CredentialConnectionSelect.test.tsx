import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { CredentialConnectionSelect } from './CredentialConnectionSelect';

const state = vi.hoisted(() => ({ list: vi.fn(), allowed: true, all: true, switching: false, tenant: '9' }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({
  sessionVersion: 'fixed', isSwitchingTenant: state.switching, rolesSet: new Set(),
  me: { app: { appId: '2' }, tenant: { tenantId: state.tenant, tenantType: 'ADMIN' }, principal: { principalId: '1' },
    dataScopes: [{ resourceCode: 'credential:record', scopeType: state.all ? 'ALL' : 'SELF' }] }
}) }));
vi.mock('../permissions/usePermission', () => ({ usePermission: () => state.allowed }));
vi.mock('../../shared/api/credentialApi', () => ({ listCredentialConnections: state.list }));

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
  Object.assign(state, { allowed: true, all: true, switching: false, tenant: '9' });
});

const connection = { id: '801', credentialId: '301', code: 'internal', status: 'READY' };
it.each(['read', 'scope', 'disabled', 'switch'])('avoids OAuth option reads when blocked by %s', reason => {
  state.allowed = reason !== 'read';
  state.switching = reason === 'switch';
  state.all = reason !== 'scope';
  state.list.mockResolvedValue([]);
  render(<CredentialConnectionSelect credentialId="301" value="801" disabled={reason === 'disabled'} />);
  expect(screen.getByRole('combobox', { name: 'OAuth 授权连接' })).toBeDisabled();
  expect(state.list).not.toHaveBeenCalled();
  if (reason !== 'disabled') expect(screen.queryByText('801')).not.toBeInTheDocument();
});

it('aborts a replaced tenant, ignores late responses and cannot select an unready connection', async () => {
  let finish!: (items: unknown) => void;
  state.list.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }))
    .mockResolvedValue([{ ...connection, code: 'current', status: 'REVOKED' }]);
  const onChange = vi.fn();
  const view = render(<CredentialConnectionSelect credentialId="301" onChange={onChange} />);
  state.tenant = '10';
  view.rerender(<CredentialConnectionSelect credentialId="301" onChange={onChange} />);
  await waitFor(() => expect(state.list).toHaveBeenCalledTimes(2));
  expect(state.list.mock.calls[0][1].aborted).toBe(true);
  await act(async () => finish([connection]));
  await userEvent.click(screen.getByRole('combobox', { name: 'OAuth 授权连接' }));
  expect(screen.queryByText(/internal/)).not.toBeInTheDocument();
  const option = await screen.findByText(/current/);
  expect(option.closest('.ant-select-item-option')).toHaveClass('ant-select-item-option-disabled');
  expect(option.closest('[role=option]')).toHaveAttribute('aria-disabled', 'true');
  expect(screen.getByRole('combobox')).not.toHaveAttribute('aria-activedescendant');
  fireEvent.click(option);
  expect(onChange).not.toHaveBeenCalled();
});

it.each(['keyboard', 'mouse'])('retries only the current credential by %s after a failed read', async action => {
  state.list.mockRejectedValueOnce(new Error('unavailable')).mockResolvedValueOnce([connection]);
  render(<CredentialConnectionSelect credentialId="301" />);
  const input = screen.getByRole('combobox', { name: 'OAuth 授权连接' });
  await userEvent.click(input);
  const retry = await screen.findByRole('button', { name: /重\s*试/ });
  expect(retry.closest('[role=listbox]')).toBeNull();
  expect(input).not.toHaveAttribute('aria-activedescendant');
  fireEvent.keyDown(input, { key: 'PageDown', keyCode: 229, isComposing: true });
  expect(state.list).toHaveBeenCalledOnce();
  if (action === 'mouse') await userEvent.click(retry);
  else fireEvent.keyDown(input, { key: 'PageDown', keyCode: 34 });
  expect(await screen.findByText('internal · READY')).toBeInTheDocument();
  expect(state.list).toHaveBeenCalledTimes(2);
});
