import type { ExecutionContext } from '../types/executionScope';
import { isInternalId } from '../utils/internalId';

export function parseExecutionContext(raw: Record<string, unknown>): ExecutionContext {
  if (raw.executionScope === 'PLATFORM' && raw.sourceAppId === null) {
    return { executionScope: 'PLATFORM', sourceAppId: null };
  }
  if (raw.executionScope === 'APP' && isInternalId(raw.sourceAppId)) {
    return { executionScope: 'APP', sourceAppId: raw.sourceAppId };
  }
  throw new Error('Invalid task execution context');
}
