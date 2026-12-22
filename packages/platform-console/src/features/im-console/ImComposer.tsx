import { ComposerPrimitive, useAui } from '@assistant-ui/react';
import { useImLocalDraftLifecycle } from './useImLocalDraftLifecycle';
import { Alert, Button, Space, Typography, Select } from 'antd';
import { PaperClipOutlined, SendOutlined } from '@ant-design/icons';
import { useEffect, useLayoutEffect, useRef, useState, type MutableRefObject } from 'react';
import type { ImAcceptance, ImContent } from '../../entities/im/messages';
import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import { isComposingKey } from '../../shared/utils/keyboard';
import { createIdempotencyKey } from '../agent-console/createIdempotencyKey';
import { isAgentMutationRejected } from '../agent-console/mutationOutcome';
import { createImPending, loadImPending, retryImPending, saveImPending, type ImPending } from './imOutbox';
import { imTextContent } from './imHelpers';
import { imAborted, imError } from './imUi';
import { useImAttachments } from './useImAttachments';
import { ImAttachmentPicker } from './ImAttachmentPicker';

type PendingView = { item: ImPending; state: 'SENDING' | 'RETRYING' | 'UNKNOWN' | 'REJECTED'; error?: string };
const pendingLabels = {
  SENDING: '正在提交', RETRYING: '正在重试', UNKNOWN: '发送结果未知', REJECTED: '发送已被拒绝'
} satisfies Record<PendingView['state'], string>;
function readPending(conversationId: string): { pending: PendingView[]; issue?: { cause: unknown } } {
  try { return { pending: loadImPending(conversationId).map(item => ({ item, state: 'UNKNOWN' })) }; }
  catch (cause) { return { pending: [], issue: { cause } }; }
}

export function ImComposer({ conversationId, initialDraft = '', onDraftChange, replyToId = null, onClearReply, onRestoreReply, onAccepted, submitFromRuntime }: {
  conversationId: string; initialDraft?: string; onDraftChange?: (text: string) => void; replyToId?: string | null; onClearReply?: () => void; onAccepted: (result: ImAcceptance) => void;
  onRestoreReply?: (id: string) => void;
  submitFromRuntime: MutableRefObject<(() => void) | undefined>;
}) {
  const aui = useAui();
  useImLocalDraftLifecycle();
  const messageInput = useRef<HTMLTextAreaElement>(null);
  const [text, setText] = useState(initialDraft); const textRef = useRef(initialDraft);
  const mountedDraft = useRef(initialDraft);
  const [visibility, setVisibility] = useState<'RECIPIENT' | 'PUBLIC'>('RECIPIENT');
  const [error, setError] = useState('');
  const [{ pending, issue }, setOutbox] = useState(() => readPending(conversationId));
  const pendingRef = useRef(pending); const inFlight = useRef(new Set<string>());
  const abort = useRef(new AbortController());
  const [version] = useState(getAuthSessionVersion);
  const current = () => !abort.current.signal.aborted && version === getAuthSessionVersion();
  const attachments = useImAttachments(conversationId);
  useEffect(() => { abort.current = new AbortController(); return () => abort.current.abort(); }, []);
  const lockedDrafts = new Set(pending.flatMap(({ item }) => item.request.content.parts.filter((p) => p.kind === 'ATTACHMENT').map((p) => p.bizId!)));
  const editable = issue ? [] : attachments.items.filter(item => !lockedDrafts.has(item.draft.id));
  const hasDraft = Boolean(text || replyToId || editable.length);
  const blocked = Boolean(issue || attachments.issue);
  const canSubmit = !blocked && !attachments.busy;
  const previous = useRef({ blocked, replyToId });
  useLayoutEffect(() => {
    const last = previous.current;
    previous.current = { blocked, replyToId };
    if ((last.blocked && !blocked) || last.replyToId !== replyToId) messageInput.current?.focus();
  }, [blocked, replyToId]);
  function reloadPending() {
    if (!current()) return;
    const next = readPending(conversationId);
    pendingRef.current = next.pending;
    setOutbox(next);
  }
  function writeDraft(value: string) {
    textRef.current = value;
    setText(value);
    aui.composer().setText(value);
    onDraftChange?.(value);
  }
  function restoreRejected(item: ImPending) {
    if (!current() || !canSubmit || textRef.current || replyToId || editable.length) return;
    const missing = item.request.content.parts.some(part => part.kind === 'ATTACHMENT' && !attachments.items.some(file =>
      file.state === 'READY' && file.draft.id === part.bizId && file.part?.fileCode === part.fileCode));
    if (missing || (item.request.replyToId && !onRestoreReply)) {
      setError('原附件或回复对象尚未恢复，已保留被拒绝的消息');
      return;
    }
    try {
      save(pendingRef.current.filter(entry => entry.item !== item));
      writeDraft(item.request.content.parts.filter(part => part.kind === 'TEXT').map(part => part.text).join('\n'));
      setVisibility(item.request.visibility);
      if (item.request.replyToId) onRestoreReply?.(item.request.replyToId);
      setError('');
      messageInput.current?.focus({ preventScroll: true });
    } catch (e) {
      setError(imError(e));
    }
  }
  function display(next: PendingView[]) {
    pendingRef.current = next;
    setOutbox({ pending: next });
  }
  function save(next: PendingView[]) {
    saveImPending(conversationId, next.map(entry => entry.item));
    display(next);
  }
  function update(item: ImPending, state: PendingView['state'], detail?: string) {
    // Recovery stores immutable request bodies. Local status changes must not rewrite those bodies.
    display(pendingRef.current.map(entry => entry.item.request.messageKey === item.request.messageKey ? { item, state, error: detail } : entry));
  }
  async function execute(item: ImPending, retryButton?: HTMLElement) {
    const key = item.request.messageKey;
    if (issue || attachments.issue || inFlight.current.has(key) || !current()) return;
    const wasUnknown = pendingRef.current.find((entry) => entry.item.request.messageKey === key)?.state === 'UNKNOWN';
    inFlight.current.add(key);
    if (wasUnknown) update(item, 'RETRYING');
    try {
      const result = await retryImPending(item, abort.current.signal);
      if (!current()) return;
      // Remove attachment metadata only after durable acceptance; never call discard here.
      attachments.accepted(new Set(item.request.content.parts.filter((p) => p.kind === 'ATTACHMENT').map((p) => p.bizId!)));
      save(pendingRef.current.filter((entry) => entry.item.request.messageKey !== key));
      if (retryButton === document.activeElement) messageInput.current?.focus();
      onAccepted(result);
    } catch (e) {
      if (current() && !imAborted(e)) update(item, !wasUnknown && isAgentMutationRejected(e) ? 'REJECTED' : 'UNKNOWN', imError(e));
    } finally { inFlight.current.delete(key); }
  }
  function submit() {
    const parts: ImContent['parts'] = textRef.current.trim() ? imTextContent(textRef.current).parts : [];
    const ready = editable.filter((item) => item.state === 'READY' && item.part);
    parts.push(...ready.map((item) => item.part!));
    if (!current() || !canSubmit || !parts.length) return;
    try {
      const item = createImPending(conversationId, { messageKey: createIdempotencyKey('im-message'), content: { parts }, visibility, replyToId });
      save([...pendingRef.current, { item, state: 'SENDING' }]);
      // Submitted text remains visible in the immutable pending card; the input is a separate draft.
      writeDraft('');
      setError('');
      onClearReply?.();
      messageInput.current?.focus({ preventScroll: true });
      void execute(item);
    } catch (e) {
      aui.composer().setText(textRef.current);
      setError(imError(e));
    }
  }
  useLayoutEffect(() => {
    submitFromRuntime.current = submit;
    return () => { submitFromRuntime.current = undefined; };
  });
  useEffect(() => { aui.composer().setText(mountedDraft.current); }, [aui]);
  const send = <Button aria-label="发送" title="Ctrl / ⌘ + Enter 发送" icon={<SendOutlined aria-hidden="true" />}
    type="primary" disabled={!canSubmit || (!text.trim() && !editable.some(item => item.state === 'READY'))}
    onClick={text.trim() ? undefined : submit}>发送</Button>;

  return <ComposerPrimitive.Root className="im-composer" aria-label="发送消息">
    <div className="im-composer-fields">
      {issue && <SessionRecoveryWarning cause={issue.cause} onRetry={reloadPending} />}
      {!issue && attachments.issue && <SessionRecoveryWarning cause={attachments.issue.cause} onRetry={attachments.reload} />}
      {error && <Alert type="error" message={error} />}
      {pending.map(({ item, state, error: detail }) => <div className="im-pending" key={item.request.messageKey} role="status">
        <Typography.Text strong>{pendingLabels[state]}</Typography.Text>
        {item.request.content.parts.map((part, index) => <p key={index}>{part.text ?? part.filename}</p>)}
        {detail && <p>{detail}</p>}
        {(state === 'UNKNOWN' || state === 'RETRYING') && <Button disabled={blocked}
          loading={state === 'RETRYING'} aria-busy={state === 'RETRYING'}
          onClick={event => { void execute(item, event.currentTarget); }}>重试原请求</Button>}
        {state === 'REJECTED' && <>
          <Button disabled={hasDraft || !canSubmit} onClick={() => restoreRejected(item)}>返回草稿修改</Button>
          {hasDraft && <p>请先处理当前草稿，再恢复这条消息。</p>}
        </>}
      </div>)}
      {replyToId && <Space wrap><span role="status">回复消息 · {replyToId.slice(-6)}</span><Button onClick={onClearReply}>取消回复</Button></Space>}
      <ComposerPrimitive.Input ref={messageInput} aria-label="消息" className="ant-input" value={text} minRows={2} maxRows={5}
        cancelOnEscape={false} addAttachmentOnPaste={false} submitMode="none" placeholder="输入消息，支持 Markdown…" aria-keyshortcuts="Control+Enter Meta+Enter" onKeyDown={event => {
        if (event.key !== 'Enter' || !(event.ctrlKey || event.metaKey) || event.altKey || event.shiftKey) return;
        if (isComposingKey(event.nativeEvent) || event.repeat) return;
        event.preventDefault();
        if (!canSubmit) return;
        if (textRef.current.trim()) aui.composer().send();
        else submit();
      }} onChange={(e) => { textRef.current = e.target.value; setText(e.target.value); onDraftChange?.(e.target.value); }} />
      <div className="im-composer-tools"><label className="im-field">可见范围 <Select aria-label="可见范围" value={visibility} onChange={(value = '') => setVisibility(value as 'RECIPIENT' | 'PUBLIC')} style={{ width: '100%' }} showSearch optionFilterProp="label" placeholder="请选择" notFoundContent="暂无可用选项" options={[({ value: "RECIPIENT", label: `仅自己与当前接管人员` }), ({ value: "PUBLIC", label: `会话成员可见` })]} /></label>
      <details className="im-visibility-help"><summary>谁可以看到消息？</summary><p className="im-help">公开仅改变这条输入的可见范围。Agent 私密回复不会自动转发给其他成员。运行中或待审批时，可继续发送独立消息排队。</p></details></div>
      {attachments.error && <Alert type="error" message={attachments.error} />}
      {editable.map((item) => <Space key={item.draft.id} wrap>
        <span>{item.filename}</span>
        {item.state === 'UNKNOWN' && <><span>上传结果未知</span><span>此附件未加入新消息，请保留原草稿继续查找</span><Button disabled={attachments.busy} onClick={() => { void attachments.recover(item); }}>查找已上传文件</Button></>}
        {item.state === 'DISCARD_UNKNOWN' && <><span>附件丢弃结果未知，暂不可发送</span><Button disabled={attachments.busy} onClick={() => { void attachments.discard(item); }}>重试原附件丢弃</Button></>}
        {item.state === 'DELETED_PENDING' && <><span>附件已不可发送，物理清理待完成</span><Button disabled={attachments.busy} onClick={() => { void attachments.discard(item); }}>重试附件清理</Button></>}
        {item.state === 'READY' && <Button disabled={attachments.busy} aria-label={`放弃附件 ${item.filename}`} onClick={() => { void attachments.discard(item); }}>放弃附件</Button>}
      </Space>)}
      <div className="im-composer-footer"><span className="im-composer-hint">Markdown · Ctrl / ⌘ + Enter 发送 · Enter 换行</span>
        <ImAttachmentPicker label="添加附件" icon={<PaperClipOutlined aria-hidden="true" />} disabled={!canSubmit} onSelect={file => void attachments.upload(file)} />
        {text.trim() ? <ComposerPrimitive.Send asChild>{send}</ComposerPrimitive.Send> : send}
      </div>
    </div>
  </ComposerPrimitive.Root>;
}
