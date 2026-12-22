import type { DirectoryKind, DirectoryTarget } from './directoryTypes';
import type { AgentCapabilityExecutionTarget } from './types';

export const lifecycleKinds = ['DEFINITION', 'CAPABILITY', 'MCP', 'ALIAS'] as const;
export const lifecycleActions = ['RETIRE', 'SECURITY_RETIRE', 'ABANDON', 'DELETE', 'UNBIND'] as const;
export type LifecycleAction = typeof lifecycleActions[number];
export type LifecycleVersion = {
  versionId: string; version: number; versionNo: string; contentHash: string;
  status: 'STAGED' | 'ACTIVE' | 'RETIRED' | 'ABANDONED';
  executionTarget?: AgentCapabilityExecutionTarget;
};
export type LifecycleIntent = DirectoryTarget & {
  action: LifecycleAction; versionId?: string; expectedVersionNo: string; idempotencyKey: string;
};

export function hasVersions(kind: DirectoryKind) {
  return kind === 'CAPABILITY' || kind === 'DEFINITION';
}

export function supportsAction(kind: DirectoryKind, action: LifecycleAction) {
  if (action === 'DELETE') return hasVersions(kind) || kind === 'MCP';
  if (action === 'UNBIND') return kind === 'ALIAS';
  return hasVersions(kind);
}
