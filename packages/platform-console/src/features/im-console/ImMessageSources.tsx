import { Alert, Button, Typography } from 'antd';
import { useEffect, useState } from 'react';
import type { ImCitation, ImContent } from '../../entities/im/messages';
import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { imApi } from '../../shared/api/im/imApi';
import { accessImAttachment } from '../../shared/api/im/imFiles';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { useAbortableTask } from '../../shared/hooks/useAbortableTask';
import { imDenied } from './imUi';
import { useImControlScope } from './useImControlScope';

export function ImAttachmentPreview({ part }: { part: ImContent['parts'][number] }) {
  const [url, setUrl] = useState<string>();
  const task = useAbortableTask();
  function preview() {
    const version = getAuthSessionVersion();
    setUrl(undefined);
    void task.run(signal => accessImAttachment(part, 'PREVIEW', signal), grant => {
      if (version === getAuthSessionVersion()) setUrl(grant.url);
    });
  }
  return <div className="im-attachment-preview">
    <Button className="im-preview-button" onClick={preview} loading={task.busy}
      title={part.filename ?? undefined} aria-label={`预览附件 ${part.filename}`}>
      预览附件 <span className="im-preview-filename">{part.filename}</span>
    </Button>
    <div aria-live="polite">
      {url && <a href={url} target="_blank" rel="noopener noreferrer" aria-label={`打开授权附件 ${part.filename}`}>打开授权附件</a>}
    </div>
    {task.error && <Alert type="error" message={task.error} />}
  </div>;
}

export function ImCitationSource({ conversationId, referenceId, index }: { conversationId: string; referenceId: string; index: number }) {
  const [trigger, setTrigger] = useState<HTMLElement>();
  const close = () => setTrigger(undefined);
  return <>
    <Button aria-haspopup="dialog" onClick={event => setTrigger(event.currentTarget)}>查看引用 {index + 1}</Button>
    {trigger && <DetailDrawer rootClassName="im-workbench im-drawer" title="引用来源" open onClose={close}
      returnFocusTo={() => trigger} footer={<Button onClick={close}>关闭引用</Button>}>
      <CitationContent conversationId={conversationId} referenceId={referenceId} />
    </DetailDrawer>}
  </>;
}

function CitationContent({ conversationId, referenceId }: { conversationId: string; referenceId: string }) {
  const scope = useImControlScope();
  const [citation, setCitation] = useState<ImCitation>();
  useEffect(() => {
    void scope.run(async signal => {
      const result = await imApi.citation(conversationId, referenceId, signal);
      if (result.id !== referenceId) throw new Error('引用与当前来源不匹配，请重新打开');
      return result;
    }, setCitation, error => {
      if (imDenied(error)) scope.setError('来源已不可访问，历史消息正文仍保留');
    });
    // Each selected source mounts a new view, with its own abort signal.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  return <>
    {scope.busy && <p role="status">加载来源中</p>}
    {scope.error && <Alert type="warning" message={scope.error} />}
    {citation && <><Typography.Title level={5}>{citation.title}</Typography.Title><p style={{ whiteSpace: 'pre-wrap' }}>{citation.text}</p></>}
  </>;
}
