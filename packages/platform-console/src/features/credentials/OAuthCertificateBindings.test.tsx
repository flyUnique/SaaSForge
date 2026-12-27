import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import type { CredentialBindingSummary, OAuthRegistration } from '../../entities/credential/types';
import { listCredentialBindings } from '../../shared/api/credentialApi';
import { OAuthCertificateBindings } from './OAuthCertificateBindings';

vi.mock('../../shared/api/credentialApi', () => ({ listCredentialBindings: vi.fn(), bindOAuthTls: vi.fn() }));
vi.mock('./CredentialSelect', () => ({
  CredentialSelect: ({ onChange }: { onChange: (id: string) => void }) => <>
    <button onClick={() => onChange('301')}>Certificate A</button>
    <button onClick={() => onChange('302')}>Certificate B</button>
  </>
}));
afterEach(() => { cleanup(); vi.resetAllMocks(); });

const registration: OAuthRegistration = {
  id: '42', versionNo: '1', policyGeneration: '1',
  configuration: {
    issuer: 'https://provider.invalid', clientId: 'example', grantType: 'CLIENT_CREDENTIALS',
    clientAuthentication: 'CLIENT_SECRET_BASIC', endpoints: { token: 'https://provider.invalid/token' },
    allowedScopes: [], allowedAudiences: [],
    tokenPolicy: { timeoutSeconds: 5, maximumResponseBytes: 65536, allowPrivateNetwork: false, certificateBoundAccessTokens: false },
    authorizationPolicy: { responseMode: 'QUERY', supportsIssuerParameter: false, audienceParameter: 'NONE', parameters: {} }
  }
};
const binding: CredentialBindingSummary = {
  id: '51', status: 'ACTIVE', versionNo: '1', purpose: 'OAUTH_TOKEN_TLS',
  consumer: { type: 'OAUTH_CLIENT_REGISTRATION', id: '42' }, targetOrigin: 'https://provider.invalid:443'
};

it('keeps the second certificate selected when the first lookup returns late and excludes stale bindings', async () => {
  let resolveFirst!: (rows: CredentialBindingSummary[]) => void;
  vi.mocked(listCredentialBindings)
    .mockReturnValueOnce(new Promise(resolve => { resolveFirst = resolve; }))
    .mockResolvedValueOnce([
      { ...binding, id: '52', status: 'UNBOUND' },
      { ...binding, id: '53', targetOrigin: 'https://other.invalid:443' },
      { ...binding, id: '54', consumer: { ...binding.consumer, id: '43' } },
      { ...binding, id: '55', purpose: 'OAUTH_REVOCATION_TLS' },
      { ...binding, id: '56' }
    ]);
  const onTokenId = vi.fn();
  render(<OAuthCertificateBindings registration={registration} pending={false} run={action => action()} onTokenId={onTokenId} />);
  fireEvent.click(screen.getByText('Certificate A'));
  expect(screen.getByRole('button', { name: '建立 Token 证书绑定' })).toBeDisabled();
  fireEvent.click(screen.getByText('Certificate B'));
  expect(await screen.findByText('Token 证书已绑定 · 56')).toBeVisible();
  await act(async () => resolveFirst([binding]));
  expect(screen.queryByText('Token 证书已绑定 · 51')).not.toBeInTheDocument();
  expect(onTokenId).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: '填入已有绑定 ID' }));
  expect(onTokenId).toHaveBeenCalledWith('56');
});
