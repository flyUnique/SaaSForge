import { Alert, Button, Card, Input, Select, Space } from 'antd';
import { useState } from 'react';
import type { ImDispatch, ImMember } from '../../entities/im/messages';
import type { ImHumanReply as HumanRequest } from '../../entities/im/requests';
import { prepareImAgUiHumanReply } from '../../shared/api/im/imAgUi';
import { isMutationRejected } from '../../shared/api/mutationOutcome';
import * as w from '../../shared/api/wire';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import { ImAttachmentPicker } from './ImAttachmentPicker';
import { clearImControl, rememberImControl } from './imControlRecovery';
import { imTextContent, parseImOutgoingContent } from './imHelpers';
import { imDispatchLabels, senderLabel } from './imUi';
import { useImControlRecovery } from './useImControlRecovery';
import { useImControlScope } from './useImControlScope';
import { useImAttachments } from './useImAttachments';

type ReplyProps = {
  id: string;
  dispatches: ImDispatch[];
  members: ReadonlyMap<string, ImMember>;
  onChanged: () => void;
};

function parseReply(value: unknown) {
  const body = w.record({ recipientDispatchId: w.id, messageKey: w.text, content: parseImOutgoingContent })(value);
  if (body.messageKey.length > 256) throw new w.WireContractError('human message key');
  return body;
}

export function ImHumanReply(props: ReplyProps) {
  const key = `human:${props.id}`;
  const { snapshot, issue, reload } = useImControlRecovery(key, parseReply);
  return <Card className="im-panel" size="small" title="人工回复（仅当前处理人）">
    {issue ? <SessionRecoveryWarning cause={issue.cause} onRetry={reload} />
      : <ReplyEditor {...props} storageKey={key} initial={snapshot} />}
  </Card>;
}

function ReplyEditor({ id, dispatches, members, onChanged, storageKey, initial }: ReplyProps & {
  storageKey: string; initial?: HumanRequest;
}) {
  const scope = useImControlScope();
  const attachments = useImAttachments(id, 'reply');
  const ready = attachments.items.flatMap(item => item.state === 'READY' && item.part ? [item.part] : []);
  const [target, setTarget] = useState(initial?.recipientDispatchId ?? '');
  const [text, setText] = useState(() => initial?.content.parts.map(part => part.text ?? '').join('') ?? '');
  const [pending, setPending] = useState(initial);
  const [storageError, setStorageError] = useState('');
  const selected = dispatches.find(entry => entry.id === target);
  const inactive = selected && members.get(selected.requestedBy)?.active === false;
  const unavailable = !selected || inactive || !!attachments.issue || !!storageError || scope.busy || scope.denied;
  const filesLocked = !!pending || !!attachments.issue || attachments.busy || scope.busy || !!storageError;
  const canSend = !unavailable && !filesLocked && (!!text.trim() || ready.length > 0)
    && attachments.items.every(item => item.state === 'READY');

  function forget() {
    setPending(undefined);
    try { clearImControl(storageKey); }
    catch { setStorageError('无法清除本地回复记录，请检查浏览器存储'); }
  }
  function send() {
    if (!scope.current() || unavailable || (!pending && !canSend)) return;
    const body = pending ?? {
      recipientDispatchId: target,
      messageKey: crypto.randomUUID(),
      content: { parts: [...(text.trim() ? imTextContent(text).parts : []), ...ready] }
    };
    const operation = prepareImAgUiHumanReply(id, body);
    try { rememberImControl(storageKey, body); }
    catch { scope.setError('无法保存回复请求，请检查浏览器存储后重试'); return; }
    setPending(body);
    void scope.run(operation.execute, () => {
      setText('');
      try { attachments.accepted(new Set(body.content.parts.flatMap(part => part.bizId ? [part.bizId] : []))); }
      catch { setStorageError('回复已被接收，无法清理本地附件记录，请检查浏览器存储'); }
      forget();
      onChanged();
    }, error => {
      if (!pending && isMutationRejected(error)) forget();
    });
  }
  return <Space direction="vertical" style={{ width: '100%' }}>
    {storageError && <Alert type="error" message={storageError} />}
    {scope.error && <Alert type="error" message={scope.error} />}
    <label className="im-field">回复输入
      <Select aria-label="回复输入" disabled={!!pending} value={target || undefined} onChange={(value = '') => setTarget(value)}
        style={{ width: '100%' }} showSearch optionFilterProp="label" placeholder="请选择已授权输入" notFoundContent="暂无可用选项" allowClear
        options={dispatches.map(entry => ({
          value: entry.id, disabled: members.get(entry.requestedBy)?.active === false,
          label: `${senderLabel(entry.requestedBy, members, 'USER')} · 输入 ${entry.messageId.slice(-6)} · ${imDispatchLabels[entry.state]}`
        }))} />
    </label>
    {target && !selected && <Alert type="warning" message="当前列表中没有原输入，请加载更多队列输入后核对" />}
    {inactive && <Alert type="warning" message="接收人已不在会话中，暂时无法回复" />}
    <label className="im-field">回复正文
      <Input.TextArea aria-label="人工回复正文" rows={4} placeholder="输入给所选消息发起人的回复" value={text}
        disabled={!!pending} onChange={event => setText(event.target.value)} maxLength={16000} />
    </label>
    {attachments.issue && <SessionRecoveryWarning cause={attachments.issue.cause} onRetry={attachments.reload} />}
    {attachments.error && <Alert type="error" message={attachments.error} />}
    {attachments.items.map(item => <Space key={item.draft.id} wrap>
      <span>{item.filename}</span>
      {item.state === 'UNKNOWN' && <Button disabled={filesLocked} onClick={() => void attachments.recover(item)}>查找已上传文件</Button>}
      {item.state !== 'UNKNOWN' && <Button disabled={filesLocked} onClick={() => void attachments.discard(item)}>
        {item.state === 'READY' ? '放弃附件' : '重试附件清理'}
      </Button>}
    </Space>)}
    <ImAttachmentPicker label="添加回复附件" disabled={filesLocked || attachments.items.length >= 4} onSelect={file => void attachments.upload(file)} />
    {pending && !scope.busy && <Alert type="warning" message="人工回复结果未知，保留原请求" />}
    <Button type="primary" loading={scope.busy} disabled={!scope.busy && (pending ? unavailable : !canSend)} onClick={send}>
      {pending && !scope.busy ? '重试原人工回复' : '发送人工回复'}
    </Button>
  </Space>;
}
