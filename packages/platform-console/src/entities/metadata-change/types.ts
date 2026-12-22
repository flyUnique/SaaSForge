import type { MetadataScope } from '../../shared/api/metadataScopeContract';
export type { MetadataScope } from '../../shared/api/metadataScopeContract';
export type MetadataIdentity = { scope: MetadataScope; resourceType: string; resourceKey: string; appId?: string; tenantId?: string };
export type MetadataSnapshot = { schemaVersion: number; canonicalJson: string; digest: string };
export type MetadataRevision = {
  id: string; identity: MetadataIdentity & { appId?: string }; versionNo: string; predecessorId?: string;
  operation?: 'CREATE' | 'UPDATE' | 'DELETE' | 'RESTORE' | 'BASELINE'; snapshot?: MetadataSnapshot; restoredFromRevisionId?: string;
  changedBy?: string; entryAppId?: string; entryTenantId?: string; changedAt?: string; current: boolean; canRestore: boolean;
  versionLabel?: string; lifecycle?: string; effective?: boolean; contentRevision?: string; restoreUnavailableReason?: string;
};
export type MetadataComparison = { leftId: string; rightId: string; compatible: boolean;
  differences: Array<{ path: string; beforeJson?: string; afterJson?: string }> };

/** Resource-owned labels and formatting. Paths use JSON Pointer, e.g. /settings/ttl. */
export type MetadataFieldPresentation = {
  path: string;
  label: string;
  formatValue?: (value: unknown) => string;
  /** Overview only; comparisons retain full values unless formatValue explicitly formats them. */
  summarizeValue?: (value: unknown) => string;
};
export type MetadataVersionPresentation = {
  resourceLabel?: string;
  description?: string;
  fields?: readonly MetadataFieldPresentation[];
  lifecycleLabels?: Readonly<Record<string, string>>;
  restoreUnavailableMessages?: Readonly<Record<string, string>>;
};
