import { metadataScopeField } from './metadataScopeContract';
import { versionString } from './strictValues';
import type {
  ManagedFunctionInvocationMode,
  ManagedFunctionPlatform,
  ManagedFunctionRoute,
  ManagedFunctionRouteScope,
  ManagedFunctionRouteSummary,
  ManagedFunctionRouteTarget,
  ManagedFunctionSessionRouting,
  ManagedFunctionSessionRoutingType,
  ManagedFunctionTransport,
  PublishManagedFunctionRoutePayload
} from '../../entities/managed-function/types';
import {
  managedFunctionInvocationModes,
  managedFunctionPlatforms,
  managedFunctionRouteScopes,
  managedFunctionSessionRoutingTypes,
  managedFunctionTransports
} from '../../entities/managed-function/types';
import { requestJson } from './httpClient';

export async function listManagedFunctionRoutes(): Promise<ManagedFunctionRouteSummary[]> {
  const raw = await requestJson<unknown>('/managed-functions/routes');
  if (!Array.isArray(raw)) {
    throw new Error('Invalid managed function route list');
  }
  return raw.map(parseRouteSummary);
}

export async function getManagedFunctionRoute(functionCode: string): Promise<ManagedFunctionRoute> {
  return parseRoute(await requestJson<unknown>(routePath(functionCode)));
}

export async function publishManagedFunctionRoute(
  functionCode: string,
  payload: PublishManagedFunctionRoutePayload
): Promise<ManagedFunctionRoute> {
  return parseRoute(await requestJson<unknown>(routePath(functionCode), {
    method: 'PUT',
    body: JSON.stringify({
      functionCode: payload.functionCode ?? functionCode,
      metadataScope: payload.metadataScope,
      routeConfigVersion: payload.routeConfigVersion,
      expectedVersionNo: payload.expectedVersionNo,
      targets: payload.targets.map((target) => ({
        code: target.code,
        platform: target.platform,
        transport: target.transport,
        invocationMode: target.invocationMode,
        weight: target.weight,
        enabled: target.enabled,
        controlPlaneProfileCode: target.controlPlaneProfileCode,
        region: target.region,
        functionName: target.functionName,
        qualifier: target.qualifier,
        endpoint: target.endpoint,
        sessionRouting: target.sessionRouting,
        timeout: target.timeout
      }))
    })
  }));
}

export async function deleteManagedFunctionRoute(
  functionCode: string,
  expectedVersionNo: string
): Promise<void> {
  const params = new URLSearchParams({ expectedVersionNo });
  await requestJson<unknown>(`${routePath(functionCode)}?${params}`, {
    method: 'DELETE'
  });
}

function routePath(functionCode: string) {
  return `/managed-functions/routes/${encodeURIComponent(functionCode)}`;
}

function parseRouteSummary(value: unknown): ManagedFunctionRouteSummary {
  const raw = object(value, 'Invalid managed function route summary');
  return {
    functionCode: text(raw.functionCode, 'Invalid managed function route summary'),
    metadataScope: metadataScopeField(raw, managedFunctionRouteScopes),
    routeConfigVersion: text(raw.routeConfigVersion, 'Invalid managed function route summary'),
    updatedAt: text(raw.updatedAt, 'Invalid managed function route summary'),
    versionNo: versionString(raw.versionNo, 'Invalid managed function route summary')
  };
}

function parseRoute(value: unknown): ManagedFunctionRoute {
  const raw = object(value, 'Invalid managed function route');
  const summary = parseRouteSummary(raw);
  if (!Array.isArray(raw.targets)) {
    throw new Error('Invalid managed function route');
  }
  return {
    ...summary,
    targets: raw.targets.map(parseTarget)
  };
}

function parseTarget(value: unknown): ManagedFunctionRouteTarget {
  const raw = object(value, 'Invalid managed function route target');
  return {
    code: text(raw.code, 'Invalid managed function route target'),
    platform: enumValue(raw.platform, managedFunctionPlatforms, 'Invalid managed function route target'),
    transport: enumValue(raw.transport, managedFunctionTransports, 'Invalid managed function route target'),
    invocationMode: enumValue(
      raw.invocationMode,
      managedFunctionInvocationModes,
      'Invalid managed function route target'
    ),
    weight: numberValue(raw.weight, 'Invalid managed function route target'),
    enabled: booleanValue(raw.enabled, 'Invalid managed function route target'),
    controlPlaneProfileCode: optionalText(raw.controlPlaneProfileCode),
    region: optionalText(raw.region),
    functionName: optionalText(raw.functionName),
    qualifier: optionalText(raw.qualifier),
    endpoint: optionalEndpoint(raw.endpoint),
    sessionRouting: parseSessionRouting(raw.sessionRouting),
    timeout: normalizeTimeout(text(raw.timeout, 'Invalid managed function route target'))
  };
}

function parseSessionRouting(value: unknown): ManagedFunctionSessionRouting {
  const raw = object(value, 'Invalid managed function session routing');
  const type = enumValue(
    raw.type,
    managedFunctionSessionRoutingTypes,
    'Invalid managed function session routing'
  );
  const keyName = optionalText(raw.keyName);
  if ((type === 'HEADER' || type === 'COOKIE') && !keyName) {
    throw new Error('Invalid managed function session routing');
  }
  if (type === 'NONE' && keyName) {
    throw new Error('Invalid managed function session routing');
  }
  return { type, keyName };
}

function optionalEndpoint(value: unknown): string | undefined {
  if (value == null) {
    return undefined;
  }
  if (typeof value === 'string') {
    return optionalText(value);
  }
  throw new Error('Invalid managed function route target');
}

/** Convert ISO-8601 Duration (PT60S) to short form (60s) for form editing. */
export function normalizeTimeout(value: string): string {
  const trimmed = value.trim();
  const iso = /^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$/i.exec(trimmed);
  if (!iso) {
    return trimmed;
  }
  const hours = iso[1] ? Number(iso[1]) : 0;
  const minutes = iso[2] ? Number(iso[2]) : 0;
  const seconds = iso[3] ? Number(iso[3]) : 0;
  if (hours > 0 && minutes === 0 && seconds === 0) {
    return `${hours}h`;
  }
  if (minutes > 0 && hours === 0 && seconds === 0) {
    return `${minutes}m`;
  }
  if (seconds > 0 && hours === 0 && minutes === 0) {
    return Number.isInteger(seconds) ? `${seconds}s` : `${seconds}s`;
  }
  return trimmed;
}

function object(value: unknown, message: string): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(message);
  }
  return value as Record<string, unknown>;
}

function text(value: unknown, message: string): string {
  if (typeof value !== 'string' || !value.trim()) {
    throw new Error(message);
  }
  return value;
}

function optionalText(value: unknown): string | undefined {
  if (value == null || value === '') {
    return undefined;
  }
  return text(value, 'Invalid managed function route target');
}

function numberValue(value: unknown, message: string): number {
  if (typeof value === 'number' && Number.isFinite(value)) {
    return value;
  }
  throw new Error(message);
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

export type {
  ManagedFunctionTransport,
  ManagedFunctionInvocationMode,
  ManagedFunctionPlatform,
  ManagedFunctionRouteScope,
  ManagedFunctionSessionRoutingType
};
