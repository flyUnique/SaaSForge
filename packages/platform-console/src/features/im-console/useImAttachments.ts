import { useEffect, useRef, useState } from 'react';
import { parseDraft, parsePart, type ImAttachmentDraft, type ImContent } from '../../entities/im/messages';
import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { loadSessionRecoveryList, removeSessionRecovery, saveSessionRecovery } from '../../shared/api/sessionRecoveryStorage';
import { imApi } from '../../shared/api/im/imApi';
import { findImDraftFiles, imAttachmentPart, uploadImAttachment } from '../../shared/api/im/imFiles';
import * as w from '../../shared/api/wire';
import { imAborted, imError } from './imUi';

type Attachment = { draft: ImAttachmentDraft; filename: string; part: ImContent['parts'][number] | null; state: 'UNKNOWN' | 'READY' | 'DELETED_PENDING' | 'DISCARD_UNKNOWN' };
const parseAttachment = w.record({ draft: parseDraft, filename: w.text, part: w.nullable(parsePart), state: w.oneOf(['UNKNOWN', 'READY', 'DELETED_PENDING', 'DISCARD_UNKNOWN'] as const) });
const prefix = 'saasforge.im.attachments';
function readAttachments(name: string, conversationId: string): { items: Attachment[]; issue?: { cause: unknown } } {
  try {
    const seen = new Set<string>();
    const items = loadSessionRecoveryList(prefix, name, value => {
      const item = parseAttachment(value);
      const { draft, part, state } = item;
      if (draft.conversationId !== conversationId || seen.has(draft.id) || (state === 'UNKNOWN') !== (part === null)
        || (part && (part.kind !== 'ATTACHMENT' || part.bizType !== draft.bizType || part.bizId !== draft.bizId))) {
        throw new w.WireContractError('attachment draft binding');
      }
      seen.add(draft.id);
      return item;
    });
    return { items };
  } catch (cause) { return { items: [], issue: { cause } }; }
}

export function useImAttachments(conversationId: string, origin: 'native' | 'reply' = 'native') {
  const [version] = useState(getAuthSessionVersion);
  const name = origin === 'reply' ? `reply:${conversationId}` : conversationId;
  const [error, setError] = useState('');
  const [{ items, issue }, setState] = useState(() => readAttachments(name, conversationId));
  const itemsRef = useRef(items); const [busy, setBusy] = useState(false); const busyRef = useRef(false);
  const abort = useRef(new AbortController());
  useEffect(() => { abort.current = new AbortController(); return () => abort.current.abort(); }, []);
  const current = () => !abort.current.signal.aborted && getAuthSessionVersion() === version;
  function reload() {
    if (!current() || busyRef.current) return;
    const next = readAttachments(name, conversationId);
    itemsRef.current = next.items;
    setState(next);
  }
  function save(next: Attachment[]) {
    if (!current() || issue) return;
    if (next.length) saveSessionRecovery(prefix, name, next);
    else removeSessionRecovery(prefix, name);
    itemsRef.current = next;
    setState({ items: next });
  }
  async function perform(action: () => Promise<void>) {
    if (issue || busyRef.current || !current()) return;
    busyRef.current = true; setBusy(true); setError('');
    try { await action(); } catch (e) { if (current() && !imAborted(e)) setError(imError(e)); }
    finally { busyRef.current = false; if (current()) setBusy(false); }
  }
  function update(item: Attachment) { save(itemsRef.current.map((old) => old.draft.id === item.draft.id ? item : old)); }
  return { items, busy, error, issue, reload,
    upload: (file: File) => perform(async () => {
      const draft = await (origin === 'reply' ? imApi.replyAttachmentDraft : imApi.attachmentDraft)(conversationId, abort.current.signal);
      if (!current()) return;
      if (draft.conversationId !== conversationId || itemsRef.current.some(item => item.draft.id === draft.id)) {
        throw new Error('附件草稿与当前会话不匹配，请重新添加附件');
      }
      const item: Attachment = { draft, filename: file.name, part: null, state: 'UNKNOWN' };
      save([...itemsRef.current, item]); // Original binding survives an interrupted upload or reload.
      const asset = await uploadImAttachment(draft, file, abort.current.signal);
      if (current()) update({ ...item, filename: asset.originalFilename, part: imAttachmentPart(draft, asset), state: 'READY' });
    }),
    recover: (item: Attachment) => perform(async () => {
      const files = await findImDraftFiles(item.draft, abort.current.signal);
      if (!current()) return;
      const available = files.filter((file) => file.status === 'AVAILABLE');
      if (available.length !== 1) throw new Error(available.length ? '发现多份文件，请保留草稿并联系管理员核对' : '尚未找到可用文件，请稍后再次查找');
      update({ ...item, filename: available[0].originalFilename, part: imAttachmentPart(item.draft, available[0]), state: 'READY' });
    }),
    discard: (item: Attachment) => perform(async () => {
      update({ ...item, state: item.state === 'DELETED_PENDING' ? 'DELETED_PENDING' : 'DISCARD_UNKNOWN' });
      const result = await (origin === 'reply' ? imApi.discardReplyAttachment : imApi.discardAttachment)(
        item.draft.id, { fileCode: item.part?.fileCode ?? null }, abort.current.signal);
      if (!current()) return;
      if (result.draftId !== item.draft.id || result.fileCode !== item.part?.fileCode) {
        throw new Error('清理回执与当前附件不匹配，已保留原记录');
      }
      if (result.cleanupComplete) save(itemsRef.current.filter((old) => old.draft.id !== item.draft.id));
      else update({ ...item, state: 'DELETED_PENDING' });
    }),
    accepted: (draftIds: Set<string>) => {
      const next = itemsRef.current.filter(item => !draftIds.has(item.draft.id));
      if (next.length !== itemsRef.current.length) save(next);
    }
  };
}
