import type { SandboxProviderDescriptor } from '../../../packages/platform-console/src/entities/sandbox-config/types';
import { MockFailure, type Fields } from './runtime';

// OpenSandboxSandboxProvider.routeFields and OpenSandboxProviderBindingCodec validate the same snapshot.
export const openSandbox: SandboxProviderDescriptor = {
  providerCode: 'opensandbox',
  protocolVersion: 'opensandbox-1.0.19-server-v0.2.2-runtime-v2',
  allowedScopes: ['APP', 'GLOBAL'],
  initialRouteSnapshot: JSON.stringify({ authMode: 'NONE' }),
  supportedOperations: [
    'SANDBOX_CREATE',
    'SANDBOX_PAUSE',
    'SANDBOX_RESUME',
    'SANDBOX_RENEW',
    'SANDBOX_KILL',
    'PROCESS_START',
    'FILE_READ',
    'FILE_WRITE',
    'PORT_EXPOSE'
  ],
  routeFields: [
    { name: 'apiBaseUri', label: 'OpenSandbox Server URL', required: true, options: [] },
    { name: 'authMode', label: '控制面鉴权方式', required: true, options: ['NONE', 'API_KEY'] },
    { name: 'credentialRef', label: 'API Key 凭据引用（API_KEY 时必填）', required: false, options: [] },
    { name: 'runtimeProfile', label: 'Runtime Profile', required: true, options: [] },
    { name: 'runtimeImageDigest', label: 'Runtime 镜像摘要', required: true, options: [] },
    { name: 'runtimePort', label: 'Runtime 端口', required: true, options: [] },
    { name: 'namespace', label: 'Runtime Namespace', required: true, options: [] }
  ]
};

export const localOpenSandboxRoute = JSON.stringify({
  apiBaseUri: 'http://127.0.0.1:18088',
  authMode: 'NONE',
  runtimeProfile: 'default',
  runtimeImageDigest: 'sha256:' + 'a'.repeat(64),
  runtimePort: '8080',
  namespace: 'preview'
});

function validateEndpoint(value: string, auth: string) {
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    throw new MockFailure('apiBaseUri must be an absolute HTTP(S) URI');
  }
  if (!/^https?:\/\/[^/]/i.test(value) || /[?#\\\s]/.test(value) || url.username || url.password) {
    throw new MockFailure('apiBaseUri must be an absolute HTTP(S) URI without credentials, query or fragment');
  }
  if (/%(2f|5c)/i.test(url.pathname)) throw new MockFailure('OpenSandbox control path contains an encoded separator');
  const local = ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname);
  if (!local && url.protocol === 'http:') throw new MockFailure('OpenSandbox HTTP routes must use a loopback host');
  if (!local && auth === 'NONE') throw new MockFailure('OpenSandbox no-auth routes must use a loopback host');
}

export function validateOpenSandbox(body: Fields) {
  if (body.providerCode !== openSandbox.providerCode || body.protocolVersion !== openSandbox.protocolVersion)
    throw new MockFailure('Provider 未启用或协议版本不匹配');
  let route: Record<string, string>;
  try {
    route = JSON.parse(String(body.routeSnapshot));
    if (!route || typeof route !== 'object' || Array.isArray(route)) throw new Error();
  } catch {
    throw new MockFailure('请输入有效的执行路由配置');
  }
  for (const field of openSandbox.routeFields) {
    if (field.required && !route[field.name]?.trim())
      throw new MockFailure('OpenSandbox route is missing ' + field.name);
  }
  validateEndpoint(route.apiBaseUri, route.authMode);
  if (route.authMode === 'API_KEY') {
    if (route.credentialRef !== 'managed-control') throw new MockFailure('请选择路由凭据');
  } else if (route.authMode !== 'NONE' || route.credentialRef || body.credentialId) {
    throw new MockFailure('请检查控制面鉴权方式');
  }
  for (const name of ['runtimeProfile', 'namespace']) {
    if (!/^[A-Za-z0-9][A-Za-z0-9._:/-]{0,255}$/.test(route[name])) throw new MockFailure(name + ' is invalid');
  }
  if (!/^sha256:[0-9a-f]{64}$/.test(route.runtimeImageDigest))
    throw new MockFailure('runtimeImageDigest must be a sha256 digest');
  if (!/^\+?\d+$/.test(route.runtimePort) || Number(route.runtimePort) < 1 || Number(route.runtimePort) > 65535)
    throw new MockFailure('runtimePort must be a valid port');
  return route.authMode === 'API_KEY';
}
