import type {
  Credential,
  CredentialConnection,
  OAuthRegistration
} from '../../../packages/platform-console/src/entities/credential/types';
import { advance, MockFailure, record, type DemoRequest } from './runtime';
import type { createVisibleBindings } from './credentialBindings';

export const authorizationOrigin = 'https://authorization.invalid';

export function createAuthorization(bindings: ReturnType<typeof createVisibleBindings>) {
  const registrations = new Map<string, OAuthRegistration>();
  registrations.set('504', {
    id: '40',
    versionNo: '1',
    policyGeneration: '1',
    callbackUri: authorizationOrigin + '/callback',
    configuration: {
      issuer: authorizationOrigin,
      clientId: 'demo',
      grantType: 'AUTHORIZATION_CODE',
      clientAuthentication: 'CLIENT_SECRET_BASIC',
      endpoints: { token: authorizationOrigin + '/token', authorization: authorizationOrigin + '/authorize' },
      allowedScopes: ['read'],
      allowedAudiences: ['demo'],
      tokenPolicy: {
        timeoutSeconds: 30,
        maximumResponseBytes: 65536,
        allowPrivateNetwork: false,
        certificateBoundAccessTokens: false
      },
      authorizationPolicy: {
        responseMode: 'QUERY',
        supportsIssuerParameter: false,
        audienceParameter: 'NONE',
        parameters: {}
      }
    }
  });
  const connections: CredentialConnection[] = [
    {
      id: '1',
      credentialId: '504',
      code: 'demo-authorization',
      status: 'READY',
      generation: '1',
      versionNo: '1',
      consentScopes: ['read'],
      consentAudiences: ['demo'],
      primaryAudience: 'demo'
    }
  ];
  let sequence = 800;
  const attempts = new Map<
    string,
    { attemptId: string; connectionId: string; status: string; expiresAt: string; channel: BroadcastChannel }
  >();

  function requireConnection(credentialId: string, connectionId: unknown) {
    const registration = registrations.get(credentialId);
    if (!registration) throw new MockFailure('请先保存 OAuth 配置');
    if (registration.configuration.grantType === 'CLIENT_CREDENTIALS') {
      if (connectionId) throw new MockFailure('客户端凭据模式无需授权连接');
      return;
    }
    if (
      !connections.some((row) => row.credentialId === credentialId && row.id === connectionId && row.status === 'READY')
    ) {
      throw new MockFailure('请选择此凭据下已授权的 OAuth 连接');
    }
  }

  function configure(credential: Credential, { path, method, body }: DemoRequest) {
    const id = credential.id;
    const registration = registrations.get(id);
    if (path.endsWith('/oauth-registration')) {
      if (method === 'GET') return registration ?? null;
      if (method !== 'PUT') return;
      const configuration = body.configuration as OAuthRegistration['configuration'];
      const bindingId = configuration.tokenPolicy.tlsBindingId;
      if (bindingId) {
        const binding = bindings.find(bindingId);
        if (
          !binding ||
          binding.status !== 'ACTIVE' ||
          binding.consumer.id !== registration?.id ||
          binding.purpose !== 'OAUTH_TOKEN_TLS' ||
          binding.targetOrigin !== new URL(configuration.endpoints.token).origin
        ) {
          throw new MockFailure('请选择当前客户端与 Token 目标一致的有效证书绑定');
        }
      }
      const updated = {
        id: registration?.id ?? String(++sequence),
        versionNo: registration ? advance(registration.versionNo, body.registrationVersionNo) : '1',
        policyGeneration: String(Number(credential.policyGeneration) + 1),
        configuration,
        callbackUri: authorizationOrigin + '/callback'
      };
      credential.versionNo = advance(credential.versionNo, body.versionNo);
      credential.policyGeneration = updated.policyGeneration;
      registrations.set(id, updated);
      connections
        .filter((row) => row.credentialId === id && row.status !== 'REVOKED')
        .forEach((row) => {
          row.status = 'REAUTH_REQUIRED';
        });
      return updated;
    }
    if (path.endsWith('/oauth-connections')) {
      if (method === 'GET') return connections.filter((row) => row.credentialId === id);
      if (method !== 'POST') return;
      if (connections.some((row) => row.credentialId === id && row.code === body.code))
        throw new MockFailure('连接编码重复');
      const created: CredentialConnection = {
        id: String(++sequence),
        credentialId: id,
        code: String(body.code),
        status: 'PENDING_AUTHORIZATION',
        generation: '1',
        versionNo: '1',
        consentScopes: body.scopes as string[],
        consentAudiences: body.audiences as string[],
        primaryAudience: body.primaryAudience as string | undefined
      };
      connections.unshift(created);
      return created;
    }
  }

  function handle({ path, method, body }: DemoRequest) {
    const [, segment, category, id, action] = path.split('/');
    if (segment === 'credential-bindings') {
      if (method === 'DELETE') {
        const entry = bindings.find(category);
        if (!entry || entry.consumer.type !== 'OAUTH_CLIENT_REGISTRATION' || entry.status !== 'ACTIVE')
          throw new MockFailure('证书绑定已失效');
        advance(entry.versionNo, body.versionNo);
        bindings.unbind(category);
        return null;
      }
      if (method === 'POST') {
        const binding = bindings.bind({
          credentialId: String(body.credentialId),
          purpose: String(body.purpose),
          consumer: { type: String(body.consumerType), id: String(body.consumerId) },
          targetOrigin: new URL(String(body.target)).origin
        });
        return { ...binding, scheme: body.scheme, bindingGeneration: '1' };
      }
    }
    if (segment !== 'credential-oauth') return;
    if (category === 'authorizations' && method === 'GET') {
      const attempt = attempts.get(id);
      if (!attempt) throw new MockFailure('演示授权已结束');
      if (attempt.status === 'PENDING' && Date.parse(attempt.expiresAt) < Date.now()) {
        attempt.status = 'EXPIRED';
        attempt.channel.close();
      }
      return { ...attempt, channel: undefined };
    }
    if (category !== 'connections' || method !== 'POST') return;
    const connection = record(connections, (item) => item.id === id);
    if (action === 'revoke') {
      connection.versionNo = advance(connection.versionNo, body.versionNo);
      connection.status = 'REVOKED';
      return { remoteStatus: 'SUCCEEDED' };
    }
    if (action === 'authorizations') {
      const attemptId = String(++sequence);
      const key = crypto.randomUUID();
      const expiresAt = new Date(Date.now() + 300000).toISOString();
      const channel = new BroadcastChannel(key);
      const attempt = { attemptId, connectionId: id, status: 'PENDING', expiresAt, channel };
      const version = registrations.get(connection.credentialId)?.versionNo;
      attempts.set(attemptId, attempt);
      channel.onmessage = ({ data }) => {
        const valid =
          Date.now() < Date.parse(expiresAt) &&
          connection.status !== 'REVOKED' &&
          registrations.get(connection.credentialId)?.versionNo === version;
        attempt.status = valid && data === 'approve' ? 'SUCCEEDED' : 'FAILED';
        if (attempt.status === 'SUCCEEDED') {
          connection.status = 'READY';
          connection.generation = String(Number(connection.generation) + 1);
          connection.versionNo = String(Number(connection.versionNo) + 1);
        }
        channel.close();
      };
      return { attemptId, authorizationUrl: authorizationOrigin + '/' + key, expiresAt };
    }
  }
  return {
    configure,
    handle,
    requireConnection,
    close: () => attempts.forEach(({ channel }) => channel.close())
  };
}

// The client requires HTTPS authorization URLs. Keep both the popup and the
// "open again" link on this Vite origin, even when the server uses HTTP.
export function installAuthorizationWindow() {
  const open = window.open.bind(window);
  const localUrl = (value: string) => {
    const url = new URL(value, location.href);
    if (url.origin !== authorizationOrigin) return value;
    return new URL('./consent.html#' + url.pathname.slice(1), location.href).href;
  };
  window.open = (url, target, features) => open(url ? localUrl(String(url)) : url, target, features);
  function onLink(event: MouseEvent) {
    const anchor = event.target instanceof Element && event.target.closest('a[href]');
    if (!(anchor instanceof HTMLAnchorElement) || anchor.origin !== authorizationOrigin) return;
    event.preventDefault();
    open(localUrl(anchor.href), '_blank', 'noopener,noreferrer');
  }
  document.addEventListener('click', onLink, true);
  document.addEventListener('auxclick', onLink, true);
}
