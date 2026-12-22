import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { WrappedSmsCredentialSettings } from './WrappedSmsCredentialSettings';

const api = vi.hoisted(() => ({ list: vi.fn(), bind: vi.fn(), unbind: vi.fn() }));
vi.mock('../../shared/api/notificationApi', () => ({
  listWrappedSmsCredentials: api.list,
  bindWrappedSmsCredential: api.bind,
  unbindWrappedSmsCredential: api.unbind
}));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: 'wrapped-sms-fixture' }) }));
vi.mock('../credentials/CredentialSelect', () => ({
  CredentialSelect: ({ scope, kinds, onChange }: {
    scope: string;
    kinds: string[];
    onChange: (value: string) => void;
  }) => <button onClick={() => onChange('9007199254740997')}>{scope} {kinds.join(' ')}</button>
}));

const domestic = {
  route: 'ALIYUN_DOMESTIC',
  ownerScope: 'APP',
  providerId: '9007199254740993',
  policyRevision: '7',
  credentialId: undefined,
  bindingId: undefined,
  bindingVersion: undefined,
  canChange: true
};

beforeEach(() => { vi.resetAllMocks(); });

it('chooses only API Key material within the selected route owner and keeps the other route read-only', async () => {
  api.list.mockResolvedValue([
    domestic,
    { ...domestic, route: 'ALIYUN_GLOBAL', ownerScope: 'GLOBAL', credentialId: '301', canChange: false }
  ]);
  api.bind.mockResolvedValue({ ...domestic, credentialId: '9007199254740997', bindingId: '701', bindingVersion: '0' });
  render(<WrappedSmsCredentialSettings />);
  fireEvent.click(await screen.findByRole('button', { name: 'app API_KEY' }));
  fireEvent.click(screen.getByRole('button', { name: '绑定国内短信凭据' }));
  await waitFor(() => expect(api.bind).toHaveBeenCalledWith(domestic, '9007199254740997'));
  expect(await screen.findByText(/国内短信.*已绑定凭据 9007199254740997/)).toBeVisible();
  expect(screen.getByText(/国际短信.*已绑定凭据 301/)).toBeVisible();
  expect(screen.queryByRole('button', { name: /国际短信凭据|platform API_KEY/ })).toBeNull();
});
