import { internalId as id, optionalInternalId as optionalId, versionString } from './strictValues';
import { metadataScopeField, requireCurrentMetadataFields } from './metadataScopeContract';
import type {
  PublishSandboxProfileConfigPayload,
  PublishSandboxProviderRouteConfigPayload,
  PublishSandboxTemplateConfigPayload,
  SandboxConfigActorType,
  SandboxConfigCatalog,
  SandboxConfigScope,
  SandboxProfileConfig,
  SandboxProviderRouteConfig,
  SandboxTemplateConfig
} from '../../entities/sandbox-config/types';
import type {
  SandboxProviderDescriptor,
  SandboxRouteCheckRequest,
  SandboxRouteCheckResult
} from '../../entities/sandbox-config/types';
import { requestJson } from './httpClient';

const sandboxConfigScopes = ['GLOBAL', 'APP'] as const;
const sandboxConfigActorTypes = ['SYS_USER', 'SYSTEM'] as const;

export async function listSandboxProviders(): Promise<
  SandboxProviderDescriptor[]
> {
  const value = await requestJson<unknown>('/sandbox/config/providers');
  if (!Array.isArray(value)) throw new Error('执行服务目录响应无效');
  return value.map((entry) => {
    const raw = object(entry, '执行服务描述无效');
    if (!Array.isArray(raw.routeFields))
      throw new Error('执行服务字段描述无效');
    return {
      providerCode: text(raw.providerCode, '执行服务编码无效'),
      protocolVersion: text(raw.protocolVersion, '执行协议无效'),
      allowedScopes: array(raw.allowedScopes, '执行服务作用域无效').map(
        (value) =>
          enumValue<SandboxConfigScope>(
            value,
            sandboxConfigScopes,
            '执行服务作用域无效'
          )
      ),
      initialRouteSnapshot: text(raw.initialRouteSnapshot, '初始路由无效'),
      supportedOperations: Array.isArray(raw.supportedOperations)
        ? raw.supportedOperations.map((value) =>
            text(value, '执行服务能力无效')
          )
        : [],
      routeFields: raw.routeFields.map((field) => {
        const item = object(field, '执行服务字段无效');
        return {
          name: text(item.name, '字段名称无效'),
          label: text(item.label, '字段标签无效'),
          required: booleanValue(item.required, '字段规则无效'),
          options:
            item.options == null
              ? []
              : array(item.options, '字段选项无效').map((option) =>
                  text(option, '字段选项无效')
                )
        };
      })
    };
  });
}

export function validateSandboxProviderRoute(
  payload: SandboxRouteCheckRequest
): Promise<SandboxRouteCheckResult> {
  return checkProviderRoute('validate', payload);
}

export function testSandboxProviderConnection(
  payload: SandboxRouteCheckRequest
): Promise<SandboxRouteCheckResult> {
  return checkProviderRoute('test-connection', payload);
}

async function checkProviderRoute(
  action: 'validate' | 'test-connection',
  payload: SandboxRouteCheckRequest
): Promise<SandboxRouteCheckResult> {
  const raw = object(
    await requestJson<unknown>(`/sandbox/config/provider-routes/${action}`, {
      method: 'POST',
      body: JSON.stringify(payload)
    }),
    '配置校验响应无效'
  );
  return {
    valid: booleanValue(raw.valid, '配置校验结果无效'),
    healthy:
      raw.healthy == null
        ? null
        : booleanValue(raw.healthy, '连接探测结果无效'),
    safeMessage: text(raw.safeMessage, '配置校验信息无效')
  };
}

export async function listSandboxConfigCatalog(): Promise<SandboxConfigCatalog> {
  return parseCatalog(await requestJson<unknown>('/sandbox/config/catalog'));
}

export async function publishSandboxTemplateConfig(
  code: string,
  version: number,
  payload: PublishSandboxTemplateConfigPayload
): Promise<SandboxTemplateConfig> {
  requireCurrentMetadataFields(payload);
  return parseTemplate(
    await requestJson<unknown>(templatePath(code, version), {
      method: 'PUT',
      body: JSON.stringify(payload)
    })
  );
}

export async function publishSandboxProfileConfig(
  code: string,
  version: number,
  payload: PublishSandboxProfileConfigPayload
): Promise<SandboxProfileConfig> {
  requireCurrentMetadataFields(payload);
  return parseProfile(
    await requestJson<unknown>(profilePath(code, version), {
      method: 'PUT',
      body: JSON.stringify(payload)
    })
  );
}

export async function publishSandboxProviderRouteConfig(
  code: string,
  version: number,
  payload: PublishSandboxProviderRouteConfigPayload
): Promise<SandboxProviderRouteConfig> {
  requireCurrentMetadataFields(payload);
  return parseProviderRoute(
    await requestJson<unknown>(providerRoutePath(code, version), {
      method: 'PUT',
      body: JSON.stringify(payload)
    })
  );
}

function templatePath(code: string, version: number) {
  return `/sandbox/config/templates/${encodeURIComponent(code)}/versions/${version}`;
}

function profilePath(code: string, version: number) {
  return `/sandbox/config/profiles/${encodeURIComponent(code)}/versions/${version}`;
}

function providerRoutePath(code: string, version: number) {
  return `/sandbox/config/provider-routes/${encodeURIComponent(code)}/versions/${version}`;
}

function parseCatalog(value: unknown): SandboxConfigCatalog {
  const raw = object(value, 'Invalid sandbox config catalog');
  if (
    !Array.isArray(raw.templates) ||
    !Array.isArray(raw.profiles) ||
    !Array.isArray(raw.providerRoutes)
  ) {
    throw new Error('Invalid sandbox config catalog');
  }
  return {
    templates: raw.templates.map(parseTemplate),
    profiles: raw.profiles.map(parseProfile),
    providerRoutes: raw.providerRoutes.map(parseProviderRoute)
  };
}

function parseTemplate(value: unknown): SandboxTemplateConfig {
  const raw = object(value, 'Invalid sandbox template config');
  return {
    ...parseCommon(raw, 'Invalid sandbox template config'),
    templateSnapshot: text(
      raw.templateSnapshot,
      'Invalid sandbox template config'
    ),
    enabled: booleanValue(raw.enabled, 'Invalid sandbox template config')
  };
}

function parseProfile(value: unknown): SandboxProfileConfig {
  const raw = object(value, 'Invalid sandbox profile config');
  return {
    ...parseCommon(raw, 'Invalid sandbox profile config'),
    ttlSeconds: id(raw.ttlSeconds, 'Invalid sandbox profile config'),
    networkAllowed: booleanValue(
      raw.networkAllowed,
      'Invalid sandbox profile config'
    ),
    backgroundProcessAllowed: booleanValue(
      raw.backgroundProcessAllowed,
      'Invalid sandbox profile config'
    ),
    enabled: booleanValue(raw.enabled, 'Invalid sandbox profile config')
  };
}

function parseProviderRoute(value: unknown): SandboxProviderRouteConfig {
  const raw = object(value, 'Invalid sandbox provider route config');
  return {
    ...parseCommon(raw, 'Invalid sandbox provider route config'),
    routeDigest:
      raw.routeDigest == null
        ? undefined
        : text(raw.routeDigest, 'Invalid sandbox provider route digest'),
    templateScope: enumValue<SandboxConfigScope>(
      raw.templateScope,
      sandboxConfigScopes,
      'Invalid sandbox provider route template metadataScope'
    ),
    templateAppId: optionalId(
      raw.templateAppId,
      'Invalid sandbox provider route template app'
    ),
    templateCode: text(
      raw.templateCode,
      'Invalid sandbox provider route template code'
    ),
    templateVersion: integer(
      raw.templateVersion,
      'Invalid sandbox provider route template version'
    ),
    templateDigest: text(
      raw.templateDigest,
      'Invalid sandbox provider route template digest'
    ),
    providerCode: text(
      raw.providerCode,
      'Invalid sandbox provider route config'
    ),
    protocolVersion: text(
      raw.protocolVersion,
      'Invalid sandbox provider route config'
    ),
    routeSnapshot: text(
      raw.routeSnapshot,
      'Invalid sandbox provider route config'
    ),
    enabled: booleanValue(raw.enabled, 'Invalid sandbox provider route config')
  };
}

function parseCommon(raw: Record<string, unknown>, message: string) {
  return {
    digest: raw.digest == null ? undefined : text(raw.digest, message),
    id: id(raw.id, message),
    metadataScope: metadataScopeField(raw, sandboxConfigScopes),
    appId: optionalId(raw.appId, message),
    code: text(raw.code, message),
    version: integer(raw.version, message),
    publishedAt: text(raw.publishedAt, message),
    createdAt: text(raw.createdAt, message),
    updatedAt: text(raw.updatedAt, message),
    versionNo: versionString(raw.versionNo, message),
    createdByType: enumValue<SandboxConfigActorType>(
      raw.createdByType,
      sandboxConfigActorTypes,
      message
    ),
    createdById: optionalId(raw.createdById, message),
    updatedByType: enumValue<SandboxConfigActorType>(
      raw.updatedByType,
      sandboxConfigActorTypes,
      message
    ),
    updatedById: optionalId(raw.updatedById, message)
  };
}

function object(value: unknown, message: string): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(message);
  }
  return value as Record<string, unknown>;
}

function array(value: unknown, message: string): unknown[] {
  if (!Array.isArray(value)) {
    throw new Error(message);
  }
  return value;
}

function text(value: unknown, message: string): string {
  if (typeof value !== 'string' || !value.trim()) {
    throw new Error(message);
  }
  return value;
}





function integer(value: unknown, message: string): number {
  const parsed = typeof value === 'number' ? value : Number.NaN;
  if (!Number.isInteger(parsed) || !Number.isSafeInteger(parsed)) {
    throw new Error(message);
  }
  return parsed;
}

function booleanValue(value: unknown, message: string): boolean {
  if (typeof value === 'boolean') {
    return value;
  }
  throw new Error(message);
}

function enumValue<T extends string>(
  value: unknown,
  candidates: readonly T[],
  message: string
): T {
  if (typeof value !== 'string' || !candidates.includes(value as T)) {
    throw new Error(message);
  }
  return value as T;
}
