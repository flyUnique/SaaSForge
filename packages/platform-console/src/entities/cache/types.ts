import type { MetadataScope } from '../metadata-change/types';
export type CacheMode = 'OFF' | 'LOCAL' | 'REDIS' | 'TIERED';
export type CachePolicy = { mode: CacheMode; localTtlSeconds: number; redisTtlSeconds: number; negativeTtlSeconds: number;
  maximumEntries: number; maximumWeightBytes: string; maximumEntryBytes: number; allowSourceFallback: boolean };
export type CacheScene = { code: string; displayName: string; resourceType: string | null; exactReadOnlyContent: boolean; allowedModes: CacheMode[]; maximumTtlSeconds: number; maximumEntries: number;
  maximumWeightBytes: string; maximumEntryBytes: number; allowNegative: boolean; redisAvailable: boolean; defaultPolicy: CachePolicy };
export type CachePolicyRecord = { id: string; metadataScope: MetadataScope; appId?: string; sceneCode: string; policy: CachePolicy;
  versionNo: string; draftRevisionId?: string; publishedRevisionId?: string; createdBy: string; createdAt: string; updatedBy: string; updatedAt: string };
export type CacheSaveResult = { metadataScope: MetadataScope; sceneCode: string; policyId?: string; policyVersion: string;
  savedRevision: string; metadataRevisionId: string; appliedRevision: string; configurationStatus: 'DRAFT' | 'APPLIED_LOCALLY' | 'PENDING'; failureCode?: string };
export type CacheRuntime = { clusterStatus: 'UNKNOWN'; observedNodes: Array<{ nodeId: string; current: boolean;
  observedAt: string; verifiedAt: string; appliedRevision: string; status: 'OFF' | 'APPLIED' | 'STALE'; failureCode?: string }> };

export type CachePolicyPublication = { sceneCode: string; versionNo: string; draftRevisionId?: string; publishedRevisionId?: string };
