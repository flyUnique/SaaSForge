import type { MetadataScope } from '../../shared/api/metadataScopeContract';
export type SandboxConfigScope = Extract<MetadataScope, 'GLOBAL' | 'APP'>;

export type SandboxProviderDescriptor = {
  providerCode: string;
  protocolVersion: string;
  allowedScopes: SandboxConfigScope[];
  routeFields: {
    name: string;
    label: string;
    required: boolean;
    options: string[];
  }[];
  initialRouteSnapshot: string;
  supportedOperations: string[];
};

export type SandboxRouteCheckRequest = {
  metadataScope: SandboxConfigScope;
  templateScope: SandboxConfigScope;
  templateCode: string;
  templateVersion: number;
  providerCode: string;
  protocolVersion: string;
  routeSnapshot: string;
  credentialId?: string;
  routeId?: string;
};

export type SandboxRouteCheckResult = {
  valid: boolean;
  healthy: boolean | null;
  safeMessage: string;
};

export type SandboxConfigActorType = 'SYS_USER' | 'SYSTEM';

export type SandboxConfigBase = {
  digest?: string;
  id: string;
  metadataScope: SandboxConfigScope;
  appId?: string;
  code: string;
  version: number;
  publishedAt: string;
  createdAt: string;
  updatedAt: string;
  versionNo: string;
  createdByType: SandboxConfigActorType;
  createdById?: string;
  updatedByType: SandboxConfigActorType;
  updatedById?: string;
};

export type SandboxTemplateConfig = SandboxConfigBase & {
  templateSnapshot: string;
  enabled: boolean;
};

export type SandboxProfileConfig = SandboxConfigBase & {
  ttlSeconds: string;
  networkAllowed: boolean;
  backgroundProcessAllowed: boolean;
  enabled: boolean;
};

export type SandboxProviderRouteConfig = SandboxConfigBase & {
  routeDigest?: string;
  templateScope: SandboxConfigScope;
  templateAppId?: string;
  templateCode: string;
  templateVersion: number;
  templateDigest: string;
  providerCode: string;
  protocolVersion: string;
  routeSnapshot: string;
  enabled: boolean;
};

export type SandboxConfigCatalog = {
  templates: SandboxTemplateConfig[];
  profiles: SandboxProfileConfig[];
  providerRoutes: SandboxProviderRouteConfig[];
};

export type PublishSandboxTemplateConfigPayload = {
  metadataScope: SandboxConfigScope;
  templateSnapshot: string;
  enabled: boolean;
  expectedVersionNo: string;
};

export type PublishSandboxProfileConfigPayload = {
  metadataScope: SandboxConfigScope;
  ttlSeconds: string;
  networkAllowed: boolean;
  backgroundProcessAllowed: boolean;
  enabled: boolean;
  expectedVersionNo: string;
};

export type PublishSandboxProviderRouteConfigPayload = {
  metadataScope: SandboxConfigScope;
  templateScope: SandboxConfigScope;
  templateCode: string;
  templateVersion: number;
  providerCode: string;
  protocolVersion: string;
  routeSnapshot: string;
  credentialId?: string;
  enabled: boolean;
  expectedVersionNo: string;
};
