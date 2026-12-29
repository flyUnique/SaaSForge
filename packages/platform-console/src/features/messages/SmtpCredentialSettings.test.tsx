import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { SmtpCredentialSettings } from './SmtpCredentialSettings';

const api = vi.hoisted(() => ({ get: vi.fn(), bind: vi.fn() }));
vi.mock('../../shared/api/notificationApi', () => ({
  getSmtpCredentialSelection: api.get,
  bindSmtpCredential: api.bind
}));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: 'smtp-fixture' }) }));
vi.mock('../credentials/CredentialSelect', () => ({
  CredentialSelect: ({ scope, kinds, onChange }: {
    scope: string;
    kinds: string[];
    onChange: (value: string) => void;
  }) => <button onClick={() => onChange('9007199254740997')}>{scope} {kinds.join(' ')}</button>
}));

const appSelection = {
  ownerScope: 'APP',
  connectionId: '9007199254740993',
  connectionRevision: '2',
  credentialId: undefined,
  canSelect: true
};

beforeEach(() => { vi.resetAllMocks(); });

it('selects username and password material in the connection owner and submits its exact revision', async () => {
  api.get.mockResolvedValue(appSelection);
  api.bind.mockResolvedValue({ ...appSelection, credentialId: '9007199254740997', canSelect: false });
  render(<SmtpCredentialSettings />);
  fireEvent.click(await screen.findByRole('button', { name: 'app USERNAME_PASSWORD' }));
  fireEvent.click(screen.getByRole('button', { name: '绑定 SMTP 凭据' }));
  await waitFor(() => expect(api.bind).toHaveBeenCalledWith(appSelection, '9007199254740997'));
  expect(await screen.findByText(/已绑定凭据 9007199254740997/)).toBeVisible();
  expect(screen.queryByRole('button', { name: '绑定 SMTP 凭据' })).toBeNull();
});

it('shows a permitted platform reference without offering the unauthorized binding action', async () => {
  api.get.mockResolvedValue({ ...appSelection, ownerScope: 'GLOBAL', credentialId: '301', canSelect: false });
  render(<SmtpCredentialSettings />);
  expect(await screen.findByText(/平台连接修订 2.*已绑定凭据 301/)).toBeVisible();
  expect(screen.queryByRole('button', { name: /USERNAME_PASSWORD|绑定 SMTP 凭据/ })).toBeNull();
});

it('reconciles an interrupted write with the same binding and revision instead of writing twice', async () => {
  const bound = { ...appSelection, credentialId: '9007199254740997', canSelect: false };
  api.get.mockResolvedValueOnce(appSelection).mockResolvedValueOnce(bound);
  api.bind.mockRejectedValueOnce(new Error('response lost'));
  render(<SmtpCredentialSettings />);
  fireEvent.click(await screen.findByRole('button', { name: 'app USERNAME_PASSWORD' }));
  fireEvent.click(screen.getByRole('button', { name: '绑定 SMTP 凭据' }));
  expect(await screen.findByText(/已绑定凭据 9007199254740997/)).toBeVisible();
  expect(screen.queryByText(/绑定失败/)).toBeNull();
  expect(api.bind).toHaveBeenCalledTimes(1);
});

it('requires a fresh selection after the server changes the connection during a save', async () => {
  api.get.mockResolvedValueOnce(appSelection).mockResolvedValueOnce({ ...appSelection, connectionRevision: '3' });
  api.bind.mockRejectedValueOnce(new Error('stale'));
  render(<SmtpCredentialSettings />);
  fireEvent.click(await screen.findByRole('button', { name: 'app USERNAME_PASSWORD' }));
  fireEvent.click(screen.getByRole('button', { name: '绑定 SMTP 凭据' }));
  expect(await screen.findByText(/连接修订 3 · 待绑定/)).toBeVisible();
  expect(screen.getByRole('button', { name: '绑定 SMTP 凭据' })).toBeDisabled();
  expect(screen.getByText(/连接已变更/)).toBeVisible();
});

it('offers a read retry while the outcome is unknown and restores the authoritative binding', async () => {
  api.get.mockResolvedValueOnce(appSelection).mockRejectedValueOnce(new Error('unavailable'))
    .mockResolvedValueOnce({ ...appSelection, credentialId: '309', canSelect: false });
  api.bind.mockRejectedValueOnce(new Error('unknown'));
  render(<SmtpCredentialSettings />);
  fireEvent.click(await screen.findByRole('button', { name: 'app USERNAME_PASSWORD' }));
  fireEvent.click(screen.getByRole('button', { name: '绑定 SMTP 凭据' }));
  const retry = await screen.findByRole('button', { name: /重\s*试/ });
  expect(screen.queryByRole('button', { name: '绑定 SMTP 凭据' })).toBeNull();
  fireEvent.click(retry);
  expect(await screen.findByText(/已绑定凭据 309/)).toBeVisible();
  expect(api.bind).toHaveBeenCalledTimes(1);
});
