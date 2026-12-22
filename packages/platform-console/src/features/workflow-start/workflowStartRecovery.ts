import type { WorkflowStartRequest } from '../../shared/api/workflowManualStartApi';
import { validStartCode, validStartVersion } from '../../shared/utils/workflowStartValidation';

export type PendingStart = Pick<WorkflowStartRequest, 'requestId' | 'flowCode' | 'version'>;
type Recovery = PendingStart | 'invalid' | 'unavailable' | undefined;

const requestIdPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

// An unreadable record is not proof that the last launch failed.
export function pendingStart(key: string): Recovery {
  let raw: string | null;
  try { raw = sessionStorage.getItem(key); }
  catch { return 'unavailable'; }
  if (raw === null) return undefined;
  try {
    const item: unknown = JSON.parse(raw);
    if (item && typeof item === 'object'
        && 'requestId' in item && typeof item.requestId === 'string' && requestIdPattern.test(item.requestId)
        && 'flowCode' in item && validStartCode(item.flowCode)
        && 'version' in item && validStartVersion(item.version)) {
      return { requestId: item.requestId, flowCode: item.flowCode, version: item.version };
    }
  } catch { return 'invalid'; }
  return 'invalid';
}

function sameStart(a: PendingStart, b: PendingStart) {
  return a.requestId === b.requestId && a.flowCode === b.flowCode && a.version === b.version;
}

// Keep only the lookup coordinates. Parameters and the confirmation binding stay in memory.
export function rememberStart(key: string, { requestId, flowCode, version }: PendingStart) {
  const previous = pendingStart(key);
  const next = { requestId, flowCode, version };
  if (typeof previous === 'string' || (previous && !sameStart(previous, next))) return false;
  try {
    sessionStorage.setItem(key, JSON.stringify(next));
    return true;
  } catch { return false; }
}

export function clearStart(key: string, expected: PendingStart | 'invalid') {
  const record = pendingStart(key);
  if (!record) return true;
  if (typeof record === 'string' || expected === 'invalid') {
    if (record !== expected) return false;
  } else if (!sameStart(record, expected)) return false;
  try { sessionStorage.removeItem(key); return true; }
  catch { return false; }
}
