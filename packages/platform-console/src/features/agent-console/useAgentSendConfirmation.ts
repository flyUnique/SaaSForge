import { useCallback, useEffect, useLayoutEffect, useRef, useState, useSyncExternalStore } from 'react';
import { getAuthSessionVersion, subscribeAuthSession } from '../../shared/api/authSessionStorage';
import type { ApiError } from '../../shared/api/httpClient';
import { useAgentRecoveryInput } from './useAgentRecoveryInput';
import {
  AgentSendRejected, forgetAgentSend, pendingMessageNotice, rememberAgentSend, requireReceiptThread, restoreAgentSend,
  submitAgentSend, type AgentRecoveryIssue, type AgentSendInput, type AgentSendIntent
} from './agentSendConfirmation';

type Options<Result extends { threadId: string }> = {
  target?: string;
  canRetry: boolean;
  preparing?: boolean;
  focusResult: () => void;
  readReceipt: (intent: AgentSendIntent) => Promise<Result | null>;
  post: (intent: AgentSendIntent) => Promise<Result>;
  onAccepted: (result: Result, intent: AgentSendIntent) => void;
  onRejected?: (error: ApiError, intent: AgentSendIntent) => void;
};

type SendScope = {
  target: string;
  session: string | null;
  intent?: AgentSendIntent;
  issue?: AgentRecoveryIssue;
  busy: boolean;
};
type SendView = {
  target?: string;
  session?: string | null;
  issue?: AgentRecoveryIssue;
  pending?: AgentSendIntent;
  activity?: 'send' | 'check' | 'retry';
  error?: string;
  notice?: string;
};

export function useAgentSendConfirmation<Result extends { threadId: string }>(options: Options<Result>) {
  const { target } = options;
  const session = useSyncExternalStore(subscribeAuthSession, getAuthSessionVersion, getAuthSessionVersion);
  const [revision, setRevision] = useState(0);
  const callbacks = useRef(options);
  callbacks.current = options;
  const active = useRef<SendScope>();
  const [view, setView] = useState<SendView>({});
  const actionsRef = useRef<HTMLDivElement>(null);
  const focusAfterSend = useRef<{ scope: SendScope; doc: Document }>();

  const resolve = useCallback(async (scope: SendScope, action: 'check' | 'retry' | AgentSendInput) => {
    const current = () => active.current === scope && callbacks.current.target === scope.target
      && getAuthSessionVersion() === scope.session;
    if (!current() || scope.busy || scope.issue) return;
    const options = callbacks.current;
    const retry = action === 'retry';
    if (retry && !options.canRetry) return;
    if (typeof action === 'string' ? !scope.intent : !!scope.intent) return;
    scope.busy = true;
    let error: string | undefined;
    let notice: string | undefined;
    const update = () => setView({ target: scope.target, session: scope.session, pending: scope.intent,
      activity: scope.busy ? (typeof action === 'string' ? action : 'send') : undefined, issue: scope.issue, error, notice });
    const clear = (intent: AgentSendIntent) => {
      const remaining = forgetAgentSend(scope.target, intent);
      scope.intent = remaining?.pending;
      scope.issue = remaining?.issue;
      const controls = actionsRef.current;
      if (!remaining && controls?.contains(controls.ownerDocument.activeElement)) {
        focusAfterSend.current = { scope, doc: controls.ownerDocument };
      }
    };
    update();
    try {
      if (typeof action !== 'string') {
        const saved = restoreAgentSend(scope.target);
        if (saved) {
          scope.intent = saved.pending;
          scope.issue = saved.issue;
          if (saved.pending) error = '核对记录已变化，请先核对原消息。';
          return;
        }
        scope.intent = rememberAgentSend(scope.target, action);
        update();
      }
      const intent = scope.intent;
      if (!intent) return;
      const readReceipt = () => current() ? options.readReceipt(intent) : Promise.resolve(null);
      const result = action === 'check'
        ? await readReceipt()
        : await submitAgentSend(scope.target, intent, retry, readReceipt, () => {
          if (!current()) throw new Error('会话已变更');
          if (retry && !callbacks.current.canRetry) throw new Error('当前只能查询消息回执，请稍后重试。');
          return options.post(intent);
        });
      if (action === 'check' && !result) notice = pendingMessageNotice;
      if (current() && result) {
        requireReceiptThread(result, intent);
        clear(intent);
        callbacks.current.onAccepted(result, intent);
      }
    } catch (caught) {
      if (!current()) return;
      if (caught instanceof AgentSendRejected && scope.intent) {
        const rejected = scope.intent;
        clear(rejected);
        callbacks.current.onRejected?.(caught.response, rejected);
      }
      error = caught instanceof Error ? caught.message : '发送结果暂时无法确认';
    } finally {
      scope.busy = false;
      if (current()) update();
    }
  }, []);

  useEffect(() => {
    if (!target) return;
    const { pending, issue } = restoreAgentSend(target) ?? {};
    const scope: SendScope = { target, session, busy: false, intent: pending, issue };
    active.current = scope;
    setView({ target, session, pending, issue });
    if (pending) void resolve(scope, 'check');
    return () => { if (active.current === scope) active.current = undefined; };
  }, [target, session, resolve, revision]);

  const visible = target && view.target === target && view.session === session ? view : undefined;
  const inputRef = useAgentRecoveryInput(target, !!visible?.issue);
  useLayoutEffect(() => {
    const focus = focusAfterSend.current;
    if (!focus || options.preparing || visible?.activity) return;
    focusAfterSend.current = undefined;
    if (!visible || visible.issue || active.current !== focus.scope || focus.doc.activeElement !== focus.doc.body) return;
    if (visible.pending) {
      actionsRef.current?.querySelector<HTMLButtonElement>('button:enabled')?.focus();
      return;
    }
    inputRef.current?.focus();
    if (focus.doc.activeElement === focus.doc.body) callbacks.current.focusResult();
  }, [inputRef, options.preparing, visible]);
  return {
    ...visible,
    busy: !!visible?.activity,
    pending: visible?.activity === 'send' ? undefined : visible?.pending,
    actionsRef,
    inputRef,
    rememberFocus(trigger: HTMLElement) {
      const doc = trigger.ownerDocument;
      if (active.current && trigger === doc.activeElement) focusAfterSend.current = { scope: active.current, doc };
    },
    reload: () => setRevision(value => value + 1),
    send: (input: AgentSendInput) => active.current && resolve(active.current, input),
    retry: () => active.current && resolve(active.current, 'retry'),
    confirm: () => active.current && resolve(active.current, 'check')
  };
}
