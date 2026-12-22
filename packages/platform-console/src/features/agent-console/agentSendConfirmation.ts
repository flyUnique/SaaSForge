import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { ApiError } from '../../shared/api/httpClient';
import { loadSessionRecovery, removeSessionRecovery, saveSessionRecovery } from '../../shared/api/sessionRecoveryStorage';
import { objectValue } from '../../shared/api/strictValues';
import { id, long, oneOf, string, text } from '../../shared/api/wire';
import { createIdempotencyKey } from './createIdempotencyKey';

export type AgentSendInput = { text: string; content?: Record<string, unknown>; threadId?: string; draftVersion?: string };
export type AgentSendIntent = Readonly<AgentSendInput & { key: string }>;
export type AgentThreadCreationIntent = Pick<AgentSendInput, 'text' | 'content'> & {
  definitionId: string; aliasCode: string; threadKey: string;
};

type Receipt = { threadId: string };

export const pendingMessageNotice = '暂未查到消息回执，原请求可能仍在处理中。';

const storagePrefix = 'saasforge.agent.pending-send';
const replayPrefix = 'saasforge.agent.pending-replay';
const threadCreationPrefix = 'saasforge.agent.pending-thread-creation';
const threadCreationTarget = 'console';
const preAdmissionStatuses = new Set([400, 401, 403, 404, 409, 413, 422]);

export class AgentSendRejected extends Error {
  constructor(readonly response: ApiError) {
    super(response.message);
  }
}

export function isAgentAdmissionRejection(caught: unknown): caught is ApiError {
  return caught instanceof ApiError && !!caught.code && caught.status !== undefined
    && preAdmissionStatuses.has(caught.status);
}

export type AgentRecoveryIssue = { cause: unknown };
type Recovery<T> = { pending?: T; issue?: AgentRecoveryIssue };

function parseMessage(value: Record<string, unknown>) {
  const content = value.content === undefined ? undefined : objectValue(value.content);
  return { text: content && Object.keys(content).length ? string(value.text) : text(value.text), content };
}

function parseIntent(target: string, raw: unknown): AgentSendIntent {
  const value = objectValue(raw);
  const message = { key: text(value.key), ...parseMessage(value) };
  const threadId = value.threadId === undefined ? undefined : id(value.threadId);
  if (target.startsWith('preview:')) {
    id(target.slice('preview:'.length));
    if (message.content) throw new Error('预览请求只能包含文本消息');
    return { ...message, threadId, draftVersion: long(value.draftVersion) };
  }
  if (!threadId || target !== `thread:${threadId}` || value.draftVersion !== undefined) {
    throw new Error('待确认的 Agent 请求与当前会话不匹配');
  }
  return { ...message, threadId };
}

function parseCreation(raw: unknown): AgentThreadCreationIntent {
  const value = objectValue(raw);
  return { definitionId: id(value.definitionId), aliasCode: text(value.aliasCode), threadKey: text(value.threadKey),
    ...parseMessage(value) };
}

/** A late response may only clear the operation it acknowledged. Leave any replacement available for review. */
function reconcile<T>(prefix: string, target: string, parse: (value: unknown) => T, acknowledged?: (pending: T) => boolean): Recovery<T> | undefined {
  if (!getAuthSessionVersion()) return;
  try {
    const pending = loadSessionRecovery(prefix, target, parse);
    if (pending === undefined) return;
    if (!acknowledged?.(pending)) return { pending };
    removeSessionRecovery(prefix, target);
  } catch (cause) {
    return { issue: { cause } };
  }
}

export function restoreAgentThreadCreation() {
  return reconcile(threadCreationPrefix, threadCreationTarget, parseCreation);
}

export type ReplayIntent = { key: string; mode: 'REPLAY' | 'FORK' };

/** Only the original key and mode survive closing the editor. Never persist the replacement input. */
export function rememberAgentReplay(target: string, runId: string, mode: ReplayIntent['mode']): ReplayIntent {
  const intent = { key: createIdempotencyKey(`debug-replay:${runId}:request`), mode };
  if (getAuthSessionVersion()) saveSessionRecovery(replayPrefix, target, intent);
  return intent;
}

export function reconcileAgentReplay(target: string, runId: string, acknowledged?: ReplayIntent) {
  return reconcile<ReplayIntent>(replayPrefix, target, raw => {
    const value = objectValue(raw);
    const key = text(value.key);
    if (!key.startsWith(`debug-replay:${runId}:request-`)) throw new Error('重放核对记录与当前运行不匹配');
    return { key, mode: oneOf(['REPLAY', 'FORK'] as const)(value.mode) };
  }, stored => stored.key === acknowledged?.key && stored.mode === acknowledged.mode);
}

export function rememberAgentThreadCreation({ definitionId, aliasCode, threadKey, text, content }: AgentThreadCreationIntent) {
  if (getAuthSessionVersion()) saveSessionRecovery(threadCreationPrefix, threadCreationTarget, { definitionId, aliasCode, threadKey, text, content });
}

export function sameAgentMessage(left: AgentSendInput, right: AgentSendInput) {
  return left.text === right.text && JSON.stringify(left.content) === JSON.stringify(right.content);
}

function sameCreation(stored: AgentThreadCreationIntent, expected: AgentThreadCreationIntent) {
  return stored.threadKey === expected.threadKey && stored.definitionId === expected.definitionId &&
    stored.aliasCode === expected.aliasCode && sameAgentMessage(stored, expected);
}

export function requirePendingCreation(expected: AgentThreadCreationIntent) {
  if (!getAuthSessionVersion()) return;
  const stored = restoreAgentThreadCreation()?.pending;
  if (!stored || !sameCreation(stored, expected)) {
    throw new Error('会话核对记录已变化，请重新打开发起窗口核对。');
  }
}

export function forgetAgentThreadCreation(expected: AgentThreadCreationIntent) {
  return reconcile(threadCreationPrefix, threadCreationTarget, parseCreation, stored => sameCreation(stored, expected));
}

export function restoreAgentSend(target: string) {
  return reconcile(storagePrefix, target, raw => parseIntent(target, raw));
}

export function rememberAgentSend(target: string, input: AgentSendInput) {
  const intent = parseIntent(target, JSON.parse(JSON.stringify({ ...input, key: createIdempotencyKey('agent-run') })));
  if (getAuthSessionVersion()) saveSessionRecovery(storagePrefix, target, intent);
  return intent;
}

function sameSend(stored: AgentSendIntent, expected: AgentSendIntent) {
  return stored.key === expected.key && stored.threadId === expected.threadId &&
    stored.draftVersion === expected.draftVersion && sameAgentMessage(stored, expected);
}

export function forgetAgentSend(target: string, expected: AgentSendIntent) {
  return reconcile(storagePrefix, target, raw => parseIntent(target, raw), stored => sameSend(stored, expected));
}

export function agentSendContent(intent: AgentSendIntent) {
  return intent.content ?? { text: intent.text };
}

export function requireReceiptThread<Result extends Receipt>(result: Result, intent: AgentSendIntent) {
  if (intent.threadId !== undefined && result.threadId !== intent.threadId) {
    throw new Error('受理回执与原会话不匹配');
  }
  return result;
}

export async function submitAgentSend<Result extends Receipt>(
  target: string, intent: AgentSendIntent, retry: boolean, readReceipt: () => Promise<Result | null>, post: () => Promise<Result>
): Promise<Result> {
  if (retry) {
    const session = getAuthSessionVersion();
    const receipt = await readReceipt();
    if (receipt) return requireReceiptThread(receipt, intent);
    if (getAuthSessionVersion() !== session) throw new Error('会话已变更');
    if (session) {
      const stored = restoreAgentSend(target)?.pending;
      if (!stored || !sameSend(stored, intent)) throw new Error('消息核对记录已变化，请重新打开会话核对。');
    }
  }
  try {
    const result = await post();
    return requireReceiptThread(result, intent);
  } catch (caught) {
    const rejected = isAgentAdmissionRejection(caught);
    if (retry || !rejected) {
      let receipt: Result | null;
      try {
        receipt = await readReceipt();
      } catch {
        throw caught;
      }
      if (receipt) return requireReceiptThread(receipt, intent);
    }
    if (rejected) throw new AgentSendRejected(caught);
    throw caught;
  }
}

export function agentContinuationBlocked(code?: string) {
  return code === 'AGENT_SESSION_EXECUTION_BLOCKED' || code === 'AGENT_SESSION_SOURCE_UNAVAILABLE';
}
