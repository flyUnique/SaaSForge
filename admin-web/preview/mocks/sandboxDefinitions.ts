import { checksum, MockFailure, type Fields } from './runtime';

const encoder = new TextEncoder();

// SandboxConfigurationDigests excludes publication state, row versions and actor information.
async function digest(kind: string, fields: unknown[]) {
  const framed = ['sandbox-' + kind + '-config', ...fields]
    .map((value) => String(value ?? ''))
    .map((part) => encoder.encode(part).byteLength + ':' + part + '\n')
    .join('');
  return 'sha256:' + (await checksum(encoder.encode(framed).buffer));
}

export async function templateDefinition(identity: unknown[], source: unknown) {
  let templateSnapshot: string;
  try {
    const parsed = JSON.parse(String(source));
    const { runtimeContract, runtimeFamily } = parsed;
    if (
      Object.keys(parsed).length !== 2 ||
      typeof runtimeContract !== 'string' ||
      !/^[a-zA-Z][a-zA-Z0-9._-]*$/.test(runtimeContract) ||
      !['GENERIC', 'PYTHON', 'NODE', 'BROWSER'].includes(runtimeFamily)
    )
      throw new Error();
    templateSnapshot = JSON.stringify({ runtimeContract, runtimeFamily });
  } catch {
    throw new MockFailure('请输入有效的模板运行契约');
  }
  return { templateSnapshot, digest: await digest('template', [...identity, templateSnapshot]) };
}

export async function profileDefinition(identity: unknown[], body: Fields) {
  const { networkAllowed, backgroundProcessAllowed } = body;
  const ttlSeconds = String(body.ttlSeconds);
  if (!/^[1-9]\d*$/.test(ttlSeconds) || ttlSeconds.length > 19 || BigInt(ttlSeconds) > 9223372036854775807n)
    throw new MockFailure('有效期必须为正整数秒');
  if (typeof networkAllowed !== 'boolean' || typeof backgroundProcessAllowed !== 'boolean')
    throw new MockFailure('请明确网络和后台进程权限');
  return {
    ttlSeconds,
    networkAllowed,
    backgroundProcessAllowed,
    digest: await digest('profile', [...identity, ttlSeconds, networkAllowed, backgroundProcessAllowed])
  };
}

export function canonicalRouteSnapshot(snapshot: unknown) {
  const source = String(snapshot);
  if (encoder.encode(source).byteLength > 64 * 1024)
    throw new MockFailure('Sandbox configuration must be a bounded JSON object');
  try {
    const fields = JSON.parse(source);
    // Provider snapshots are a flat map of string fields.
    return JSON.stringify(fields, Object.keys(fields).sort());
  } catch {
    throw new MockFailure('Sandbox configuration must be a bounded JSON object');
  }
}

export async function routeDefinition(identity: unknown[], body: Fields, template: Fields) {
  const { providerCode, protocolVersion } = body;
  const routeSnapshot = canonicalRouteSnapshot(body.routeSnapshot);
  const routeDigest = await digest('provider-route', [
    ...identity,
    template.metadataScope,
    template.appId,
    template.code,
    template.version,
    template.digest,
    providerCode,
    protocolVersion,
    routeSnapshot
  ]);
  return {
    templateCode: template.code,
    templateVersion: template.version,
    templateScope: template.metadataScope,
    templateAppId: template.appId,
    templateDigest: template.digest,
    routeDigest,
    digest: routeDigest,
    providerCode,
    protocolVersion,
    routeSnapshot
  };
}
