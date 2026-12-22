import type {
  ManagedFunctionInvocationMode,
  ManagedFunctionPlatform,
  ManagedFunctionRouteScope,
  ManagedFunctionSessionRoutingType,
  ManagedFunctionTransport
} from '../../../entities/managed-function/types';

export const transportOptions: { value: ManagedFunctionTransport; label: string }[] = [
  { value: 'LOCAL', label: 'LOCAL' },
  { value: 'DIRECT_HTTP', label: 'DIRECT_HTTP' },
  { value: 'ALIYUN_FC', label: 'ALIYUN_FC' },
  { value: 'TENCENT_SCF', label: 'TENCENT_SCF' },
  { value: 'HUAWEI_FUNCTIONGRAPH', label: 'HUAWEI_FUNCTIONGRAPH' }
];

export const platformOptions: { value: ManagedFunctionPlatform; label: string }[] = [
  { value: 'GENERIC', label: 'GENERIC' },
  { value: 'ALIYUN_FC', label: 'ALIYUN_FC' },
  { value: 'TENCENT_SCF', label: 'TENCENT_SCF' },
  { value: 'HUAWEI_FUNCTIONGRAPH', label: 'HUAWEI_FUNCTIONGRAPH' }
];

export const sessionRoutingOptions: { value: ManagedFunctionSessionRoutingType; label: string }[] = [
  { value: 'NONE', label: 'NONE' },
  { value: 'HEADER', label: 'HEADER' },
  { value: 'COOKIE', label: 'COOKIE' }
];

export const invocationModeOptions: { value: ManagedFunctionInvocationMode; label: string }[] = [
  { value: 'SYNC', label: 'SYNC' },
  { value: 'ASYNC', label: 'ASYNC' }
];

export const routeScopeOptions: { value: ManagedFunctionRouteScope; label: string }[] = [
  { value: 'GLOBAL', label: '全局共享' },
  { value: 'APP', label: 'App 共享' }
];

export function isProviderPlatform(platform?: ManagedFunctionPlatform) {
  return platform != null && platform !== 'GENERIC';
}

export function requiresEndpoint(transport?: ManagedFunctionTransport) {
  return transport === 'DIRECT_HTTP';
}

export function defaultTargetDraft() {
  return {
    code: '',
    platform: 'GENERIC' as ManagedFunctionPlatform,
    transport: 'DIRECT_HTTP' as ManagedFunctionTransport,
    invocationMode: 'SYNC' as ManagedFunctionInvocationMode,
    weight: 1,
    enabled: true,
    sessionRouting: {
      type: 'NONE' as ManagedFunctionSessionRoutingType
    },
    timeout: '60s' as const
  };
}
