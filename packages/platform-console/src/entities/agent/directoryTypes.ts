import type { AgentMetadataScope } from './types';

export const directoryKinds = ['DEFINITION', 'ALIAS', 'CAPABILITY', 'SKILL', 'MCP'] as const;
export type DirectoryKind = typeof directoryKinds[number];
export type DirectoryAction = 'ENABLE' | 'DISABLE';
export type DirectoryTarget = {
  resourceType: DirectoryKind;
  metadataScope: AgentMetadataScope;
  resourceId: string;
};
export type DirectoryItem = DirectoryTarget & {
  name: string;
  code: string;
  versionNo: string;
  status: 'ACTIVE' | 'DISABLED';
  definitionId?: string;
  releaseId?: string;
};
export type DirectoryImpact = DirectoryItem & {
  action: DirectoryAction;
  activeVersions: string;
  activeAliases: string;
  inFlightRuns: string;
  hasOtherImpact: boolean;
  allowed: boolean;
};
export type DirectoryIntent = DirectoryTarget & {
  action: DirectoryAction;
  expectedVersionNo: string;
  idempotencyKey: string;
};
export type DirectoryReceipt = DirectoryTarget & {
  idempotencyKey: string;
  operationId: string;
  action: DirectoryAction;
  status: DirectoryItem['status'];
  versionNo: string;
  occurredAt: string;
};
export function nextDirectoryAction(item: DirectoryItem): DirectoryAction {
  return item.status === 'ACTIVE' ? 'DISABLE' : 'ENABLE';
}
