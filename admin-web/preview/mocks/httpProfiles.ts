import type { CredentialKind } from '../../../packages/platform-console/src/entities/credential/types';
import type {
  HttpProfilePayload,
  HttpAuthType
} from '../../../packages/platform-console/src/entities/http-profile/types';
import type { HttpCallbackPayload } from '../../../packages/platform-console/src/shared/api/httpProfileApi';
import type { createCredentialsDemo } from './credentials';
import type { Enqueue } from './operations';
import { profileOrigin, targetPath } from './httpTarget';
import { checksum, contentDigest, MockFailure, pageOf, record, type DemoRequest } from './runtime';

type Credentials = Pick<
  ReturnType<typeof createCredentialsDemo>,
  'bindings' | 'requireTenant' | 'requireConnection' | 'signing'
>;
const type = 'HTTP_ENDPOINT_PROFILE';
const authKinds: Record<Exclude<HttpAuthType, 'NONE'>, CredentialKind> = {
  BASIC: 'USERNAME_PASSWORD',
  BEARER: 'BEARER_TOKEN',
  API_KEY: 'API_KEY',
  OAUTH2_CLIENT_CREDENTIALS: 'OAUTH2_CLIENT',
  OAUTH2_AUTHORIZATION_CODE: 'OAUTH2_CLIENT',
  HTTP_MESSAGE_SIGNATURE: 'SIGNING_KEY',
  AWS_SIGV4: 'AWS_ACCESS_KEY'
};
const restricted = new Set([
  'HOST',
  'CONTENT-LENGTH',
  'TRANSFER-ENCODING',
  'CONNECTION',
  'PROXY-CONNECTION',
  'UPGRADE',
  'TE',
  'TRAILER',
  'KEEP-ALIVE',
  'COOKIE',
  'PROXY-AUTHORIZATION'
]);
const sensitive = new Set([...restricted, 'AUTHORIZATION', 'X-API-KEY', 'X-AUTH-TOKEN', 'X-CSRF-TOKEN']);
function header(value: string, apiKey = false) {
  const name = value.trim().toUpperCase();
  if (
    !/^[!#$%&'*+.^_\x60|~0-9A-Z-]+$/.test(name) ||
    (apiKey ? restricted.has(name) || name === 'SET-COOKIE' || name.length > 128 : sensitive.has(name))
  )
    throw new MockFailure('请求头名称不可用');
  return name;
}
function makeProfile(id: string, input: HttpProfilePayload) {
  const now = new Date().toISOString();
  const { profileCode, profileName, allowedMethods, allowedPathPatterns, authOptions } = input;
  if (
    !profileCode ||
    profileCode.length > 128 ||
    !profileName ||
    profileName.length > 128 ||
    !allowedMethods.length ||
    !allowedPathPatterns.length ||
    !(Number(input.timeoutSeconds) >= 1 && Number(input.timeoutSeconds) <= 300)
  )
    throw new MockFailure('端点配置不完整');
  if (authOptions?.apiKeyHeader != null) header(authOptions.apiKeyHeader, true);
  if (authOptions?.signingKeyId != null && !/^[A-Za-z0-9._:/-]{1,128}$/.test(authOptions.signingKeyId))
    throw new MockFailure('签名 Key ID 无效');
  if (
    input.authType === 'AWS_SIGV4' &&
    ![authOptions?.awsRegion, authOptions?.awsService].every((value) => value && /^[a-z0-9-]{1,64}$/.test(value))
  )
    throw new MockFailure('AWS 参数无效');
  return {
    ...input,
    id,
    allowedHeaderNames: [...new Set(input.allowedHeaderNames.map((name) => header(name)))],
    timeoutSeconds: String(input.timeoutSeconds),
    enabled: true,
    versionNo: '1',
    createdAt: now,
    updatedAt: now
  };
}
type Profile = ReturnType<typeof makeProfile>;

function configure(credentials: Credentials, profile: Profile, current?: Profile) {
  const { id, baseUrl, allowPrivateNetwork, authType, credentialId, tlsCredentialId, oauthConnectionId } = profile;
  const targetOrigin = profileOrigin(baseUrl, allowPrivateNetwork);
  const consumer = { type, id };
  const auth =
    authType === 'NONE'
      ? undefined
      : authType === 'HTTP_MESSAGE_SIGNATURE'
        ? credentials.signing.requireKey(String(credentialId), type)
        : credentials.requireTenant(String(credentialId), authKinds[authType]);
  const tls = tlsCredentialId ? credentials.requireTenant(tlsCredentialId, 'CLIENT_CERTIFICATE') : undefined;
  if (auth && auth.kind === 'OAUTH2_CLIENT') credentials.requireConnection(auth.id, oauthConnectionId);
  const policy = (row: Profile) =>
    JSON.stringify([row.authType, row.oauthConnectionId, row.scopes?.slice().sort(), row.audience]);
  for (const [purpose, selected] of [
    ['HTTP_AUTH', auth],
    ['HTTP_TLS', tls]
  ] as const) {
    const previous = credentials.bindings.active(type, id, purpose);
    if (
      previous &&
      previous.credentialId === selected?.id &&
      previous.policyGeneration === selected.policyGeneration &&
      previous.targetOrigin === targetOrigin &&
      (purpose === 'HTTP_TLS' || (current && policy(current) === policy(profile)))
    )
      continue;
    if (previous) credentials.bindings.unbind(previous.id);
    if (selected)
      credentials.bindings.bind({
        credentialId: selected.id,
        policyGeneration: selected.policyGeneration,
        consumer,
        purpose,
        targetOrigin
      });
  }
}

function matchesPath(pattern: string, path: string) {
  if (!pattern.includes('*')) return pattern === path;
  const parts = pattern.split('*');
  const first = parts.shift()!,
    last = parts.pop()!;
  if (!path.startsWith(first) || !path.endsWith(last)) return false;
  let index = first.length;
  for (const part of parts) {
    const start = path.indexOf(part, index);
    if (start < 0) return false;
    index = start + part.length;
  }
  return index <= path.length - last.length;
}

export function createHttpProfiles(credentials: Credentials, enqueue: Enqueue) {
  const defaults: HttpProfilePayload = {
    profileName: 'Billing API',
    profileCode: 'billing-api',
    baseUrl: 'https://billing.example.com',
    allowedPathPatterns: ['/*'],
    allowedMethods: ['POST'],
    allowedHeaderNames: ['Content-Type', 'Idempotency-Key', 'X-Request-Id'],
    allowPrivateNetwork: false,
    authType: 'NONE',
    timeoutSeconds: 20
  };
  const profiles = [
    makeProfile('1', defaults),
    {
      ...makeProfile('2', {
        ...defaults,
        profileName: 'Notification API',
        profileCode: 'notification-api',
        baseUrl: 'https://notify.example.com',
        allowedMethods: ['GET', 'POST'],
        timeoutSeconds: 15
      }),
      enabled: false
    }
  ];
  const submitted = new Map<string, { fingerprint: string; jobId: string }>();

  function requireTarget(profile: Profile, path: string, method: string, headers: string[]) {
    const target = targetPath(path);
    if (
      !profile.enabled ||
      !profile.allowedMethods.some((value) => value === method) ||
      !profile.allowedPathPatterns.some((pattern) => matchesPath(pattern, target)) ||
      headers.some((name) => !profile.allowedHeaderNames.includes(header(name)))
    )
      throw new MockFailure('请求不符合端点的调用限制');
  }

  function notificationTarget(id: unknown, path: unknown) {
    const profile = record(profiles, (row) => row.id === id);
    if (typeof path !== 'string' || path.includes('?')) throw new MockFailure('回调路径无效');
    requireTarget(profile, path, 'POST', ['Content-Type', 'Idempotency-Key', 'X-Request-Id']);
    return {
      profileId: profile.id,
      profileVersion: profile.versionNo,
      origin: profileOrigin(profile.baseUrl, profile.allowPrivateNetwork),
      finalPath: new URL(profile.baseUrl).pathname.replace(/\/$/, '') + path
    };
  }

  async function invoke(profile: Profile, input: HttpCallbackPayload) {
    const { idempotencyKey, path, method, body, headers } = input;
    const [fingerprint, responseDigest] = await Promise.all([
      contentDigest([profile.id, path, method, headers, body]),
      checksum(new ArrayBuffer(0))
    ]);
    const prior = submitted.get(idempotencyKey);
    if (prior) {
      if (prior.fingerprint !== fingerprint) throw new MockFailure('调用参数已改变', 409);
      return { jobId: prior.jobId };
    }
    requireTarget(profile, path, method, Object.keys(headers));
    if (new TextEncoder().encode(body).length > 2 * 1024 * 1024) throw new MockFailure('请求不符合端点的调用限制');
    // The local job contains no header values or request body. It never makes an HTTP call.
    const result = { statusCode: 202, durationMillis: 35, responseDigest };
    const job = enqueue(
      'http-callback',
      'http_endpoint_profile',
      profile.id,
      {},
      'RUNNING',
      {
        profileId: profile.id,
        method
      },
      { finish: () => ({ result }) }
    );
    Object.assign(job, { ownerManaged: true, triggerMode: 'THREAD', priority: 0, maxAttempts: 1 });
    submitted.set(idempotencyKey, { jobId: job.jobId, fingerprint });
    return { jobId: job.jobId };
  }

  function handle({ path, method, body, params }: DemoRequest) {
    const [, resource, id, action] = path.split('/');
    if (resource !== 'http-endpoint-profiles') return;
    if (!id && method === 'GET') {
      const keyword = params.get('keyword')?.trim() ?? '';
      const status = params.get('status');
      return pageOf(
        profiles.filter(
          (row) =>
            (!status || status === (row.enabled ? 'ACTIVE' : 'DISABLED')) &&
            (row.profileName.includes(keyword) || row.profileCode.includes(keyword))
        ),
        params
      );
    }
    if (!id && method === 'POST') {
      if (profiles.some((row) => row.profileCode === body.profileCode)) throw new MockFailure('端点编码已存在');
      const item = makeProfile(String(profiles.length + 1), body as HttpProfilePayload);
      configure(credentials, item);
      profiles.unshift(item);
      return item;
    }
    const current = record(profiles, (row) => row.id === id);
    if (method === 'GET' && !action) return current;
    if (method === 'POST' && action === 'async-invocations') return invoke(current, body as HttpCallbackPayload);
    if (body.versionNo !== current.versionNo) throw new MockFailure('配置已更新', 409, 'HTTP_PROFILE_CONFLICT');
    const versionNo = String(Number(current.versionNo) + 1);
    let updated: Profile;
    if (method === 'POST' && (action === 'activate' || action === 'disable')) {
      updated = { ...current, enabled: action === 'activate', versionNo, updatedAt: new Date().toISOString() };
    } else if (method === 'PUT' && !action) {
      const next = makeProfile(id, { ...(body as HttpProfilePayload), profileCode: current.profileCode });
      configure(credentials, next, current);
      updated = { ...next, enabled: current.enabled, createdAt: current.createdAt, versionNo };
    } else return;
    profiles.splice(profiles.indexOf(current), 1);
    profiles.unshift(updated);
    return updated;
  }
  function requireScheduleProfile(id: unknown, previous?: unknown) {
    const profile = record(profiles, (row) => row.id === id);
    if (!profile.enabled && id !== previous) throw new MockFailure('请选择启用的 HTTP 端点');
    return profile.id;
  }
  return { handle, requireScheduleProfile, notificationTarget };
}
