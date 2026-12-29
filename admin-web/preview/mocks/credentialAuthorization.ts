import type {
  Credential,
  CredentialConnection,
  CredentialMaterial,
  OAuthRegistration
} from '../../../packages/platform-console/src/entities/credential/types';
import {
  oauthAudienceError,
  oauthScopeError,
  validOAuthText
} from '../../../packages/platform-console/src/entities/credential/oauthPolicy';
import {
  credentialEndpoint,
  credentialOrigin
} from '../../../packages/platform-console/src/features/credentials/credentialEndpoint';
import { advance, MockFailure, nextRevision, record, type DemoRequest } from './runtime';
import { isCredentialActive, requireActiveCredential, type createVisibleBindings } from './credentialBindings';
import { canonicalJsonValue } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';

export const authorizationOrigin = 'https://authorization.invalid';

function callbackUri(id: string) {
  return `${authorizationOrigin}/api/v1/credential-oauth/callback/${id}`;
}

// The service compares scope and audience sets, independent of ordering in the editor.
function configurationKey(configuration: OAuthRegistration['configuration']) {
  return canonicalJsonValue({
    ...configuration,
    allowedScopes: [...new Set(configuration.allowedScopes)].sort(),
    allowedAudiences: [...new Set(configuration.allowedAudiences)].sort()
  });
}

export function createAuthorization(
  bindings: ReturnType<typeof createVisibleBindings>,
  credentials: Credential[],
  onPolicyChanged: (credential: Credential) => void
) {
  // Only keep the authentication method. Never retain client secrets or key material.
  const methods = new Map<string, OAuthRegistration['configuration']['clientAuthentication']>([
    ['504', 'CLIENT_SECRET_BASIC']
  ]);
  const registrations = new Map<string, OAuthRegistration>();
  const demoRegistration = '40';
  registrations.set('504', {
    id: demoRegistration,
    versionNo: '1',
    policyGeneration: '1',
    callbackUri: callbackUri(demoRegistration),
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

  function endAttempts(connectionId: string) {
    for (const attempt of attempts.values()) {
      if (attempt.connectionId !== connectionId || attempt.status !== 'PENDING') continue;
      attempt.status = 'FAILED';
      attempt.channel.close();
    }
  }

  function changeStatus(connection: CredentialConnection, status: CredentialConnection['status']) {
    endAttempts(connection.id);
    connection.status = status;
    connection.generation = nextRevision(connection.generation);
    connection.versionNo = nextRevision(connection.versionNo);
  }

  function replace(id: string, material: CredentialMaterial) {
    if (material.kind !== 'OAUTH2_CLIENT') return;
    const registration = registrations.get(id);
    if (registration && registration.configuration.clientAuthentication !== material.authentication)
      throw new MockFailure('客户端认证方式与已注册的配置不一致');
    methods.set(id, material.authentication);
  }

  function credentialChanged(credential: Credential, rotated: boolean) {
    if (credential.kind === 'OAUTH2_CLIENT') {
      for (const connection of connections) {
        if (connection.credentialId !== credential.id || connection.status === 'REVOKED') continue;
        if (credential.status === 'REVOKED') changeStatus(connection, 'REVOKED');
        else endAttempts(connection.id);
      }
    }
    if (credential.kind === 'CLIENT_CERTIFICATE' && (rotated || credential.status === 'REVOKED')) {
      for (const [id, registration] of registrations) {
        const tls = bindings.find(registration.configuration.tokenPolicy.tlsBindingId);
        if (tls?.credentialId !== credential.id || tls.status !== 'ACTIVE') continue;
        for (const connection of connections) {
          if (connection.credentialId === id && connection.status !== 'REVOKED')
            changeStatus(connection, 'REAUTH_REQUIRED');
        }
      }
    }
  }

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
      if (credential.status !== 'ACTIVE') throw new MockFailure('当前凭据不可用');
      const versionNo = advance(credential.versionNo, body.versionNo);
      const registrationVersion = advance(registration?.versionNo ?? '0', body.registrationVersionNo);
      const configuration = body.configuration as OAuthRegistration['configuration'];
      const { allowedScopes, allowedAudiences, authorizationPolicy } = configuration;
      const error =
        oauthScopeError(allowedScopes) ?? oauthAudienceError(allowedAudiences, authorizationPolicy.audienceParameter);
      if (error) throw new MockFailure(error);
      if (
        !validOAuthText(configuration.clientId) ||
        Object.values(authorizationPolicy.parameters).some((value) => !validOAuthText(value)) ||
        (authorizationPolicy.assertionKeyId !== undefined && !validOAuthText(authorizationPolicy.assertionKeyId, 128))
      ) {
        throw new MockFailure('请检查客户端标识、回调参数和 Key ID');
      }
      if (configuration.grantType === 'CLIENT_CREDENTIALS' && configuration.clientAuthentication === 'NONE')
        throw new MockFailure('客户端凭据模式需要客户端认证');
      if (configuration.clientAuthentication !== methods.get(id))
        throw new MockFailure('客户端认证方式与凭据材料不一致');
      const {
        timeoutSeconds,
        maximumResponseBytes,
        fixedTtlSeconds,
        tlsBindingId: bindingId,
        certificateBoundAccessTokens
      } = configuration.tokenPolicy;
      if (
        !Number.isInteger(timeoutSeconds) ||
        timeoutSeconds < 1 ||
        timeoutSeconds > 30 ||
        !Number.isInteger(maximumResponseBytes) ||
        maximumResponseBytes < 1 ||
        maximumResponseBytes > 262144 ||
        (fixedTtlSeconds != null && (!/^[1-9]\d*$/.test(fixedTtlSeconds) || Number(fixedTtlSeconds) > 31622400))
      )
        throw new MockFailure('Token 超时、响应上限或有效期限无效');
      if (certificateBoundAccessTokens && !bindingId) throw new MockFailure('请先建立 Token 证书绑定');
      if (bindingId) {
        const binding = bindings.find(bindingId);
        if (
          !binding ||
          binding.status !== 'ACTIVE' ||
          binding.consumer.id !== registration?.id ||
          binding.purpose !== 'OAUTH_TOKEN_TLS' ||
          binding.targetOrigin !== credentialOrigin(credentialEndpoint(configuration.endpoints.token, 1024))
        ) {
          throw new MockFailure('请选择当前客户端与 Token 目标一致的有效证书绑定');
        }
        const certificate = requireActiveCredential(credentials, binding.credentialId, 'CLIENT_CERTIFICATE');
        if (binding.policyGeneration !== certificate.policyGeneration) throw new MockFailure('证书绑定已失效');
      }
      if (registration && configurationKey(configuration) === configurationKey(registration.configuration))
        return registration;
      const registrationId = registration?.id ?? String(++sequence);
      const updated = {
        id: registrationId,
        versionNo: registration ? registrationVersion : '0',
        policyGeneration: registration ? nextRevision(credential.policyGeneration) : credential.policyGeneration,
        configuration,
        callbackUri: callbackUri(registrationId)
      };
      registrations.set(id, updated);
      if (!registration) return updated;
      credential.versionNo = versionNo;
      credential.policyGeneration = updated.policyGeneration;
      credential.updatedAt = new Date().toISOString();
      onPolicyChanged(credential);
      connections
        .filter((row) => row.credentialId === id && row.status !== 'REVOKED')
        .forEach((row) => changeStatus(row, 'REAUTH_REQUIRED'));
      return updated;
    }
    if (path.endsWith('/oauth-connections')) {
      if (method === 'GET') return connections.filter((row) => row.credentialId === id);
      if (method !== 'POST') return;
      if (credential.status !== 'ACTIVE' || registration?.configuration.grantType !== 'AUTHORIZATION_CODE')
        throw new MockFailure('当前凭据不能创建授权连接');
      const scopes = body.scopes as string[];
      const audiences = body.audiences as string[];
      if (
        scopes.some((value) => !registration.configuration.allowedScopes.includes(value)) ||
        audiences.some((value) => !registration.configuration.allowedAudiences.includes(value)) ||
        (body.primaryAudience && !audiences.includes(String(body.primaryAudience)))
      )
        throw new MockFailure('请检查授权范围与主要受众');
      if (connections.some((row) => row.credentialId === id && row.code === body.code))
        throw new MockFailure('连接编码重复');
      const created: CredentialConnection = {
        id: String(++sequence),
        credentialId: id,
        code: String(body.code),
        status: 'PENDING_AUTHORIZATION',
        generation: '1',
        versionNo: '0',
        consentScopes: scopes,
        consentAudiences: audiences,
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
        const certificate = requireActiveCredential(credentials, body.credentialId, 'CLIENT_CERTIFICATE');
        const [owner, registration] = record(Array.from(registrations), ([, item]) => item.id === body.consumerId);
        const client = record(credentials, (item) => item.id === owner);
        const purpose = String(body.purpose);
        const endpoints = registration.configuration.endpoints;
        const endpoint =
          purpose === 'OAUTH_TOKEN_TLS'
            ? endpoints.token
            : purpose === 'OAUTH_REVOCATION_TLS'
              ? endpoints.revocation
              : undefined;
        if (
          !endpoint ||
          client.status !== 'ACTIVE' ||
          client.policyGeneration !== registration.policyGeneration ||
          body.consumerType !== 'OAUTH_CLIENT_REGISTRATION' ||
          body.scheme !== 'TLS_CLIENT_CERTIFICATE'
        ) {
          throw new MockFailure('请检查客户端与证书绑定用途');
        }
        const targetOrigin = credentialOrigin(credentialEndpoint(endpoint, 1024));
        if (targetOrigin !== credentialOrigin(credentialEndpoint(String(body.target), 1024)))
          throw new MockFailure('请选择已注册的目标地址');
        const previous = bindings
          .forConsumer(body.consumerType, registration.id)
          .filter((row) => row.purpose === purpose && row.targetOrigin === targetOrigin);
        if (previous.some((row) => row.status === 'ACTIVE')) throw new MockFailure('该端点已有有效的证书绑定', 409);
        const binding = bindings.bind({
          credentialId: certificate.id,
          policyGeneration: certificate.policyGeneration,
          purpose,
          consumer: { type: body.consumerType, id: registration.id },
          targetOrigin
        });
        return { ...binding, scheme: body.scheme, bindingGeneration: String(previous.length + 1) };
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
    const registration = registrations.get(connection.credentialId);
    if (!registration) throw new MockFailure('请先保存 OAuth 配置');
    const versionNo = advance(connection.versionNo, body.versionNo);
    if (action === 'revoke') {
      if (connection.status === 'REVOKED') return { remoteStatus: 'ALREADY_REVOKED' };
      const remoteStatus = !body.requestRemote
        ? 'NOT_REQUESTED'
        : !registration.configuration.endpoints.revocation
          ? 'UNSUPPORTED'
          : connection.status !== 'READY'
            ? 'NO_REFRESH_TOKEN'
            : 'PREPARED';
      changeStatus(connection, 'REVOKED');
      return { remoteStatus };
    }
    if (action === 'authorizations') {
      const credential = requireActiveCredential(credentials, connection.credentialId, 'OAUTH2_CLIENT');
      if (connection.status === 'REVOKED' || registration.configuration.grantType !== 'AUTHORIZATION_CODE')
        throw new MockFailure('当前连接不可授权');
      const config = registration.configuration;
      if (
        connection.consentScopes.some((value) => !config.allowedScopes.includes(value)) ||
        connection.consentAudiences.some((value) => !config.allowedAudiences.includes(value)) ||
        (connection.consentAudiences.length && !connection.primaryAudience) ||
        (config.authorizationPolicy.audienceParameter !== 'RESOURCE' && connection.consentAudiences.length > 1)
      )
        throw new MockFailure('当前连接超出客户端的授权范围');
      changeStatus(connection, 'PENDING_AUTHORIZATION');
      const materialVersion = credential.currentVersion;
      const attemptId = String(++sequence);
      const key = crypto.randomUUID();
      const expiresAt = new Date(Date.now() + 600000).toISOString();
      const channel = new BroadcastChannel(key);
      const attempt = { attemptId, connectionId: id, status: 'PENDING', expiresAt, channel };
      const version = registration.versionNo;
      attempts.set(attemptId, attempt);
      channel.onmessage = ({ data }) => {
        const valid =
          Date.now() < Date.parse(expiresAt) &&
          attempt.status === 'PENDING' &&
          isCredentialActive(credential) &&
          credential.currentVersion === materialVersion &&
          connection.versionNo === versionNo &&
          registrations.get(connection.credentialId)?.versionNo === version;
        attempt.status = valid && data === 'approve' ? 'SUCCEEDED' : 'FAILED';
        if (attempt.status === 'SUCCEEDED') {
          connection.status = 'READY';
          connection.versionNo = nextRevision(connection.versionNo);
        }
        channel.close();
      };
      return { attemptId, authorizationUrl: authorizationOrigin + '/' + key, expiresAt };
    }
  }
  return {
    configure,
    replace,
    credentialChanged,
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
