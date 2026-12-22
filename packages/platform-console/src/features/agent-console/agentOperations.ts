import { ApiError } from '../../shared/api/httpClient';
import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { loadSessionRecoveryList, removeSessionRecovery, saveSessionRecovery } from '../../shared/api/sessionRecoveryStorage';
import type { Parser } from '../../shared/api/wire';
import { isAgentMutationRejected } from './mutationOutcome';

export class UnconfirmedAgentOperation extends Error {
  constructor(readonly lookupError: unknown) { super('操作结果待核对，请先查询操作结果。'); }
}

/** Persist only validated identifiers. Never replay an uncertain mutation on a network error. */
export function agentOperations<I extends { idempotencyKey: string }, R>(
  prefix: string,
  parse: Parser<I>,
  lookup: (intent: I) => Promise<R>,
  submit: (command: I & { reason: string }) => Promise<R>
) {
  function pending() {
    if (!getAuthSessionVersion()) return [];
    return loadSessionRecoveryList(prefix, 'pending', parse);
  }

  function record(intent: I, add: boolean) {
    if (!getAuthSessionVersion()) return;
    const remaining = pending().filter(item => item.idempotencyKey !== intent.idempotencyKey);
    if (add) remaining.push(parse(intent));
    if (remaining.length) saveSessionRecovery(prefix, 'pending', remaining);
    else removeSessionRecovery(prefix, 'pending');
  }

  function clearResolved(session: string | null, intent: I) {
    // A receipt remains authoritative if browser storage becomes unavailable after the write.
    // A leftover entry can be checked again without replaying the operation.
    try {
      if (session === getAuthSessionVersion()) record(intent, false);
    } catch {
      return;
    }
  }

  async function reconcile(intent: I) {
    const session = getAuthSessionVersion();
    const receipt = await lookup(intent);
    clearResolved(session, intent);
    return receipt;
  }

  async function execute(command: I & { reason: string }) {
    const session = getAuthSessionVersion();
    const intent = parse(command);
    record(intent, true);
    try {
      const receipt = await submit(command);
      clearResolved(session, intent);
      return receipt;
    } catch (error) {
      if (session !== getAuthSessionVersion()) throw error;
      // A conflicting retry can race a committed original write. Keep the original key
      // until we have verified that receipt, even if the reason was retyped differently.
      const keyConflict = error instanceof ApiError && error.status === 409 &&
        (error.code === 'AGENT_SKILL_OPERATION_KEY_CONFLICT' || error.code === 'AGENT_DIRECTORY_OPERATION_KEY_CONFLICT'
          || error.code === 'AGENT_LIFECYCLE_OPERATION_KEY_CONFLICT' || error.code === 'AGENT_DRAFT_DELETE_KEY_CONFLICT');
      if (isAgentMutationRejected(error) && !keyConflict) {
        clearResolved(session, intent);
        throw error;
      }
      try { return await reconcile(intent); }
      catch (lookupError) { throw new UnconfirmedAgentOperation(lookupError); }
    }
  }
  return { execute, reconcile, pending, forget: (intent: I) => record(intent, false) };
}
