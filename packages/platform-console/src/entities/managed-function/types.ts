import type { MetadataScope } from '../../shared/api/metadataScopeContract';
export const managedFunctionTransports = [
  'LOCAL',
  'DIRECT_HTTP',
  'ALIYUN_FC',
  'TENCENT_SCF',
  'HUAWEI_FUNCTIONGRAPH'
] as const;

export type ManagedFunctionTransport = (typeof managedFunctionTransports)[number];

export const managedFunctionPlatforms = [
  'GENERIC',
  'ALIYUN_FC',
  'TENCENT_SCF',
  'HUAWEI_FUNCTIONGRAPH'
] as const;

export type ManagedFunctionPlatform = (typeof managedFunctionPlatforms)[number];

export const managedFunctionSessionRoutingTypes = ['NONE', 'HEADER', 'COOKIE'] as const;

export type ManagedFunctionSessionRoutingType = (typeof managedFunctionSessionRoutingTypes)[number];

export type ManagedFunctionSessionRouting = {
  type: ManagedFunctionSessionRoutingType;
  keyName?: string;
};

export const managedFunctionInvocationModes = ['SYNC', 'ASYNC'] as const;

export type ManagedFunctionInvocationMode = (typeof managedFunctionInvocationModes)[number];

export const managedFunctionRouteScopes = ['GLOBAL', 'APP'] as const;

export type ManagedFunctionRouteScope = Extract<MetadataScope, 'GLOBAL' | 'APP'>;

export type ManagedFunctionRouteSummary = {
  functionCode: string;
  metadataScope: ManagedFunctionRouteScope;
  routeConfigVersion: string;
  updatedAt: string;
  versionNo: string;
};

export type ManagedFunctionRouteTarget = {
  code: string;
  platform: ManagedFunctionPlatform;
  transport: ManagedFunctionTransport;
  invocationMode: ManagedFunctionInvocationMode;
  weight: number;
  enabled: boolean;
  controlPlaneProfileCode?: string;
  region?: string;
  functionName?: string;
  qualifier?: string;
  endpoint?: string;
  sessionRouting: ManagedFunctionSessionRouting;
  timeout: string;
};

export type ManagedFunctionRoute = ManagedFunctionRouteSummary & {
  targets: ManagedFunctionRouteTarget[];
};

export type ManagedFunctionRouteTargetPayload = {
  code: string;
  platform: ManagedFunctionPlatform;
  transport: ManagedFunctionTransport;
  invocationMode: ManagedFunctionInvocationMode;
  weight: number;
  enabled: boolean;
  controlPlaneProfileCode?: string;
  region?: string;
  functionName?: string;
  qualifier?: string;
  endpoint?: string;
  sessionRouting: ManagedFunctionSessionRouting;
  timeout: string;
};

export type PublishManagedFunctionRoutePayload = {
  /** Desired functionCode after publish; may differ from path code when renaming. */
  functionCode?: string;
  metadataScope: ManagedFunctionRouteScope;
  routeConfigVersion: string;
  expectedVersionNo: string;
  targets: ManagedFunctionRouteTargetPayload[];
};
