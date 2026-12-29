import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { Alert, Button, Collapse, Form, Input, Select, Typography } from 'antd';
import { type ReactNode, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';

import type { AgentAlias, AgentDefinitionSummary, AgentRunSubmission } from '../../entities/agent/types';
import {
  createAgentThread, createAgentThreadRun, getAgentDefinition, getAgentThreadCreationReceipt, getAgentThreadRunReceipt
} from '../../shared/api/agentApi';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import { JsonObjectEditor, type JsonObjectEditorHandle } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { CreateWizardShell } from './CreateWizardShell';
import { getAuthSessionVersion, subscribeAuthSession } from '../../shared/api/authSessionStorage';
import {
  AgentSendRejected, agentContinuationBlocked, agentSendContent, forgetAgentSend, isAgentAdmissionRejection,
  forgetAgentThreadCreation, pendingMessageNotice, rememberAgentSend, rememberAgentThreadCreation, requireReceiptThread,
  requirePendingCreation, restoreAgentSend, restoreAgentThreadCreation, sameAgentMessage,
  submitAgentSend, type AgentRecoveryIssue, type AgentSendIntent, type AgentThreadCreationIntent
} from './agentSendConfirmation';
import { createIdempotencyKey } from './createIdempotencyKey';
import { useAgentPickerRetry } from './useAgentPickerRetry';
import { useAgentRecoveryInput } from './useAgentRecoveryInput';

export type RunCreateDrawerProps = {
  open: boolean;
  definitions: AgentDefinitionSummary[] | undefined;
  referencesFooter?: ReactNode;
  onClose: () => void;
  onThreadReady?: (threadId: string) => void;
  onCreated: (submission: AgentRunSubmission) => void | Promise<void>;
};
const DEFAULT_TEXT = '请说明当前任务目标，并列出下一步建议。';
type RunAttempt = AgentThreadCreationIntent & {
  threadId?: string; intent?: AgentSendIntent; submission?: AgentRunSubmission;
};
type RunAction = 'submit' | 'check' | 'retry' | 'open';

async function resolveThread(creation: AgentThreadCreationIntent, action: RunAction, isCurrent: () => boolean) {
  const request = { definitionId: creation.definitionId, aliasCode: creation.aliasCode, idempotencyKey: creation.threadKey };
  if (action !== 'submit') {
    const receipt = await getAgentThreadCreationReceipt(request);
    if (!isCurrent() || action !== 'retry' || receipt) return receipt;
    requirePendingCreation(creation);
  }
  // A denied lookup says nothing about whether the original creation was accepted.
  try { return (await createAgentThread(request)).threadId; }
  catch (error) {
    if (isAgentAdmissionRejection(error)) throw new AgentSendRejected(error);
    throw error;
  }
}

/** Initial selection preference only; readiness must come from current published alias details. */
export function preferredRunnableDefinition(definitions: AgentDefinitionSummary[]) {
  return definitions.find((definition) => definition.status === 'ACTIVE' && definition.lastReleaseNo > 0) ?? definitions[0];
}

export function RunCreateDrawer({ open, definitions, referencesFooter, onClose, onThreadReady, onCreated }: RunCreateDrawerProps) {
  const [form] = Form.useForm<{ definitionId: string; aliasCode?: string; text: string }>();
  const contentRef = useRef<JsonObjectEditorHandle>(null);
  const [error, setError] = useState<string>();
  const [notice, setNotice] = useState<string>();
  const [loadingError, setLoadingError] = useState<string>();
  const [recoveryIssue, setRecoveryIssue] = useState<AgentRecoveryIssue>();
  const [recoveryRevision, setRecoveryRevision] = useState(0);
  const [progress, setProgress] = useState<RunAction>();
  const submitting = !!progress;
  const editor = useEditorInteraction({ open, identity: undefined, busy: submitting, onClose });
  const [submitted, setSubmitted] = useState(false);
  const [loadingAliases, setLoadingAliases] = useState(false);
  const [contextRevision, setContextRevision] = useState(0);
  const [loadedDefinitionId, setLoadedDefinitionId] = useState<string>();
  const [aliases, setAliases] = useState<AgentAlias[]>([]);
  const [advancedContent, setAdvancedContent] = useState<Record<string, unknown>>({ text: DEFAULT_TEXT });
  const [jsonOpen, setJsonOpen] = useState(false);
  const [jsonMode, setJsonMode] = useState<'linked' | 'custom' | 'empty'>('linked');
  const customMessage = jsonOpen && jsonMode === 'custom';
  const definitionId = Form.useWatch('definitionId', form);
  const aliasCode = Form.useWatch('aliasCode', form);
  const message = Form.useWatch('text', form);
  const canReadDefinitions = definitions !== undefined;
  const preferred = useMemo(() => definitions && preferredRunnableDefinition(definitions), [definitions]);
  const preferredRef = useRef(preferred);
  preferredRef.current = preferred;
  const generation = useRef(0);
  const mutationBusy = useRef(false);
  const attempt = useRef<RunAttempt>();
  const hasAttempt = !!attempt.current;
  const createdThread = useRef<{ definitionId: string; aliasCode: string; id: string }>();
  const session = useSyncExternalStore(subscribeAuthSession, getAuthSessionVersion, getAuthSessionVersion);
  const input = useAgentRecoveryInput(open ? session : undefined, !!recoveryIssue);

  useEffect(() => {
    generation.current += 1;
    mutationBusy.current = false;
    attempt.current = undefined;
    createdThread.current = undefined;
    setProgress(undefined); setSubmitted(false); setError(undefined); setNotice(undefined); setJsonOpen(false);
    if (open) {
      const { issue, pending } = restoreAgentThreadCreation() ?? {};
      setRecoveryIssue(issue);
      attempt.current = pending;
      form.setFieldsValue({ definitionId: pending?.definitionId ?? preferredRef.current?.definitionId,
        aliasCode: pending?.aliasCode, text: pending?.text ?? DEFAULT_TEXT });
      setAdvancedContent(pending?.content ?? { text: pending?.text ?? DEFAULT_TEXT });
      setJsonOpen(pending?.content !== undefined);
      setJsonMode(pending?.content ? 'custom' : 'linked');
    }
    return () => { generation.current += 1; };
  }, [form, open, session, recoveryRevision]);

  useEffect(() => {
    if (open && !form.getFieldValue('definitionId') && preferred?.definitionId && !attempt.current) {
      form.setFieldsValue({ definitionId: preferred.definitionId });
    }
  }, [form, open, preferred?.definitionId]);

  useEffect(() => {
    setAliases([]); setLoadedDefinitionId(undefined); setLoadingError(undefined);
    if (!open || !definitionId || recoveryIssue || !canReadDefinitions || hasAttempt || attempt.current) {
      setLoadingAliases(false);
      return;
    }
    const controller = new AbortController();
    const { signal } = controller;
    setLoadingAliases(true);
    getAgentDefinition(definitionId, signal).then((detail) => {
      if (signal.aborted) return;
      const active = new Set(detail.releases.filter((release) => release.status === 'ACTIVE').map((release) => release.releaseId));
      const runnable = detail.definition.status === 'ACTIVE'
        ? detail.aliases.filter((alias) => alias.status === 'ACTIVE' && active.has(alias.releaseId)) : [];
      setAliases(runnable); setLoadedDefinitionId(definitionId);
      if (attempt.current) return;
      const existing = form.getFieldValue('aliasCode') as string | undefined;
      if (runnable.some(alias => alias.aliasCode === existing)) return;
      const next = runnable.find(alias => alias.aliasCode === 'prod')?.aliasCode ?? runnable[0]?.aliasCode;
      if (next !== existing) form.setFieldsValue({ aliasCode: next });
    }).catch((caught: unknown) => {
      if (!signal.aborted) setLoadingError(caught instanceof Error ? caught.message : '运行入口读取失败');
    }).finally(() => { if (!signal.aborted) setLoadingAliases(false); });
    return () => controller.abort();
  }, [open, definitionId, form, contextRevision, session, recoveryIssue, canReadDefinitions, hasAttempt]);

  const locked = submitting || hasAttempt || !!recoveryIssue || !canReadDefinitions;
  const pickerReady = loadedDefinitionId === definitionId && !loadingAliases;
  const ready = canReadDefinitions && (customMessage || !!message?.trim()) && pickerReady
    && aliases.some((alias) => alias.aliasCode === aliasCode);
  const entryPicker = useAgentPickerRetry(open ? definitionId : undefined, !loadingAliases && (!!loadingError || !!loadedDefinitionId),
    () => setContextRevision(value => value + 1));
  const pending = hasAttempt && !recoveryIssue && !submitted && progress !== 'submit';
  const primaryAction = submitted ? 'open' : pending ? 'check' : 'submit';
  async function handleSubmit(action: RunAction) {
    if (mutationBusy.current || recoveryIssue || (action === 'submit' ? !ready || !!attempt.current : !attempt.current)) return;
    if (action === 'open' && !attempt.current?.submission) return;
    const checkOnly = action === 'check';
    setError(undefined);
    setNotice(undefined);
    let current = attempt.current;
    if (!current) {
      const values = form.getFieldsValue(true);
      const text = values.text?.trim() ?? '';
      let content: Record<string, unknown> | undefined;
      if (customMessage) {
        try { content = contentRef.current?.validate(); }
        catch (caught) { setError(caught instanceof Error ? caught.message : '消息 JSON 无效'); return; }
        if (!content) { setError('请等待 JSON 编辑器就绪。'); return; }
      }
      if (!content && !text) { setError('请输入用户消息。'); return; }
      if (!values.definitionId || !values.aliasCode) { setError('请选择可运行的 Agent 入口'); return; }
      const previous = createdThread.current;
      current = { definitionId: values.definitionId, aliasCode: values.aliasCode, text, content,
        threadKey: createIdempotencyKey('agent-thread'),
        threadId: previous && previous.definitionId === values.definitionId && previous.aliasCode === values.aliasCode ? previous.id : undefined };
      attempt.current = current;
    }
    const token = generation.current;
    const session = getAuthSessionVersion();
    const isCurrent = () => generation.current === token && getAuthSessionVersion() === session;
    mutationBusy.current = true;
    setProgress(action);
    try {
      if (!current.threadId) {
        const saved = restoreAgentThreadCreation();
        if (saved?.issue || (saved?.pending && saved.pending.threadKey !== current.threadKey)) {
          setRecoveryIssue(saved.issue ?? { cause: new Error('核对记录已变化') });
          return;
        }
        if (action === 'submit' && !saved?.pending) {
          try { rememberAgentThreadCreation(current); }
          catch {
            attempt.current = undefined;
            setError('无法保存核对记录，本次未提交。请检查浏览器的会话存储后重试。');
            return;
          }
        }
        const id = await resolveThread(current, action, isCurrent);
        if (!isCurrent()) return;
        if (!id) { setNotice('暂未查到会话回执，原请求可能仍在处理中。'); return; }
        if (!checkOnly) requirePendingCreation(current);
        current.threadId = id;
        createdThread.current = { definitionId: current.definitionId, aliasCode: current.aliasCode, id };
      } else if (action === 'retry' && !current.intent) {
        requirePendingCreation(current);
      }
      const threadId = current.threadId;
      const target = `thread:${threadId}`;
      if (!current.submission) {
        // Reloading between the two storage writes can leave both valid records. Keep the original key.
        const first = !current.intent;
        let previous = current.intent;
        if (!previous) {
          const saved = restoreAgentSend(target);
          if (saved?.issue) { setRecoveryIssue(saved.issue); return; }
          previous = saved?.pending;
          if (previous && !sameAgentMessage(previous, current)) {
            if (!checkOnly) onThreadReady?.(threadId);
            setError('此会话还有其他消息待核对。请先关闭窗口并核对原消息。');
            return;
          }
        }
        if (checkOnly) {
          if (!previous) {
            setNotice('会话已创建，尚无消息提交记录。可按原请求重试以发送消息。');
            return;
          }
          const receipt = await getAgentThreadRunReceipt(threadId, previous.key);
          if (!isCurrent()) return;
          if (!receipt) { setNotice(pendingMessageNotice); return; }
          current.submission = requireReceiptThread(receipt, previous);
          if (first) forgetAgentThreadCreation(current);
          forgetAgentSend(target, previous);
        } else {
          const intent = previous ?? rememberAgentSend(target, { threadId, text: current.text, content: current.content });
          current.intent = intent;
          if (first) {
            onThreadReady?.(threadId);
            const remaining = forgetAgentThreadCreation(current);
            if (remaining) {
              setRecoveryIssue(remaining.issue ?? { cause: new Error('核对记录已变化') });
              return;
            }
          }
          current.submission = await submitAgentSend(target, intent, !!previous,
            () => isCurrent() ? getAgentThreadRunReceipt(threadId, intent.key) : Promise.resolve(null),
            () => {
              if (!isCurrent()) throw new Error('会话已变更');
              return createAgentThreadRun(threadId, { content: agentSendContent(intent), idempotencyKey: intent.key });
            });
          if (!isCurrent()) return;
          forgetAgentSend(target, intent);
        }
      }
      setSubmitted(true);
      try { await onCreated(current.submission); }
      catch { if (isCurrent()) setError('运行已提交，但刷新失败。可重新打开已提交运行。'); return; }
      if (isCurrent()) onClose();
    } catch (caught) {
      if (!isCurrent()) return;
      if (caught instanceof AgentSendRejected && current.threadId && current.intent) {
        setRecoveryIssue(forgetAgentSend(`thread:${current.threadId}`, current.intent)?.issue);
        attempt.current = undefined;
        if (agentContinuationBlocked(caught.response.code)) createdThread.current = undefined;
      } else if (!current.threadId && caught instanceof AgentSendRejected) {
        setRecoveryIssue(forgetAgentThreadCreation(current)?.issue);
        attempt.current = undefined;
        if (caught.response.status === 404 || caught.response.status === 409) setContextRevision((value) => value + 1);
      }
      setError(caught instanceof Error ? caught.message : checkOnly ? '提交结果查询失败' : '发起运行失败');
    } finally {
      if (isCurrent()) { mutationBusy.current = false; setProgress(undefined); }
    }
  }

  return <CreateWizardShell title="发起 Agent Run" open={open} steps={['发起运行']} current={0} submitting={submitting}
    error={error ?? loadingError}
    nextLoading={submitting && (submitted || progress !== 'retry')}
    finishText={submitted ? '打开已提交运行' : pending ? '查询提交结果' : '提交运行'}
    nextDisabled={!!recoveryIssue || (!hasAttempt && !ready)} onClose={() => void editor.close()} onNext={() => void handleSubmit(primaryAction)}>
    {recoveryIssue ? <SessionRecoveryWarning cause={recoveryIssue.cause} disabled={submitting}
      onRetry={() => setRecoveryRevision(value => value + 1)} /> : null}
    {!canReadDefinitions && <Alert type="info" message="当前账号无法读取 Agent 定义。"
      description={hasAttempt ? undefined : '请关闭窗口，联系管理员核对定义读取权限与数据范围。'} />}
    {pending ? <>
      <Typography.Text role="status">{notice ?? (progress === 'check' ? '正在查询提交结果…' : '提交结果尚未确认。')}</Typography.Text>
      <Typography.Paragraph type="secondary">查询只读取回执。重试会沿用原请求标识，未受理时会发送原消息。</Typography.Paragraph>
      <Button onClick={() => void handleSubmit('retry')} aria-label="按原请求重试"
        aria-busy={progress === 'retry'} aria-disabled={submitting} loading={progress === 'retry'}
        disabled={submitting && progress !== 'retry'}>按原请求重试</Button>
    </> : null}
    <Form onValuesChange={(changed) => {
      editor.markDirty();
      if (jsonMode === 'linked' && typeof changed.text === 'string') setAdvancedContent({ text: changed.text });
    }} scrollToFirstError={{ focus: true }} form={form} layout="vertical" disabled={locked}>
      <Form.Item label="Agent Definition" name="definitionId" rules={[{ required: true }]}>
        <Select aria-label="Agent Definition" onChange={() => form.setFieldValue('aliasCode', undefined)} options={definitions?.map((definition) => ({ value: definition.definitionId, label: `${definition.name} (${definition.code})` }))} />
      </Form.Item>
      <div ref={entryPicker.field}>
        <Form.Item label="运行入口" name="aliasCode">
          <Select loading={loadingAliases} disabled={locked || !pickerReady || !aliases.length}
            options={aliases.map(alias => ({ value: alias.aliasCode, label: alias.aliasCode }))} />
        </Form.Item>
        {loadingError ? <Button onClick={entryPicker.retry}>重试读取入口</Button> : null}
        {pickerReady && loadedDefinitionId && !aliases.length ? <Alert type="warning"
          message="没有可运行的已发布入口，请先发布版本并设置运行入口。"
          action={<Button onClick={entryPicker.retry}>重新读取入口</Button>} /> : null}
      </div>
      <Form.Item label="用户消息" name="text" required={!customMessage}
        extra={customMessage ? '将发送下方完整 JSON。收起后可改用上方文本，JSON 草稿会保留。' : undefined}>
        <Input.TextArea ref={input} disabled={locked || customMessage} autoSize={{ minRows: 4, maxRows: 8 }} />
      </Form.Item>
      <Collapse activeKey={jsonOpen ? ['json'] : []}
        onChange={(keys) => { if (!locked) setJsonOpen((Array.isArray(keys) ? keys : [keys]).includes('json')); }}
        items={[{ key: 'json', label: '高级：完整 JSON 消息', children: <JsonObjectEditor ref={contentRef} value={advancedContent} disabled={locked}
          onEdit={editor.markDirty} onDraftChange={draft => setJsonMode(draft && !Object.keys(draft).length ? 'empty' : 'custom')}
          addButtonLabel="新增字段" emptyText="使用上方文本作为 { text }" ariaLabelPrefix="用户消息 JSON" /> }]} />
    </Form>
    {referencesFooter}
  </CreateWizardShell>;
}
