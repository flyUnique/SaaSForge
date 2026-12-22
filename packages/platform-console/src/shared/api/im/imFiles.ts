import { parseDraft, parsePart, type ImAttachmentDraft, type ImContent } from '../../../entities/im/messages';
import { safeContentUrl } from '../../utils/safeContentUrl';
import { createFileAccessUrl, directUploadFile, listFilesByBizRef, type FileAccessAction, type FileAsset } from '../fileApi';

/** Draft creation is separate so a possibly accepted upload can be recovered using its original binding. */
export function uploadImAttachment(draft: ImAttachmentDraft, file: File, signal?: AbortSignal) {
  const d = parseDraft(draft);
  return directUploadFile(file, { filePurpose: 'IM_ATTACHMENT', bizType: d.bizType, bizId: d.bizId, bizRole: d.bizRole, visibility: d.visibility, sensitivityLevel: d.sensitivityLevel }, signal);
}
export function findImDraftFiles(draft: ImAttachmentDraft, signal?: AbortSignal) {
  const d = parseDraft(draft);
  return listFilesByBizRef({ bizType: d.bizType, bizId: d.bizId, bizRole: d.bizRole }, signal);
}
export function imAttachmentPart(draft: ImAttachmentDraft, file: FileAsset): ImContent['parts'][number] {
  const d = parseDraft(draft);
  if (file.status !== 'AVAILABLE') throw new Error('Attachment upload is not available');
  return parsePart({ kind: 'ATTACHMENT', text: null, fileCode: file.fileCode, fileId: null, bizType: d.bizType, bizId: d.bizId, referenceId: null, filename: file.originalFilename });
}
/** These destinations open as links, with no request headers or API credentials forwarded. */
export async function accessImAttachment(part: ImContent['parts'][number], action: FileAccessAction, signal?: AbortSignal) {
  const p = parsePart(part);
  if (p.kind !== 'ATTACHMENT' || !p.fileCode || !p.bizType || !p.bizId) throw new Error('Not an attachment');
  const grant = await createFileAccessUrl(p.fileCode, { action, bizType: p.bizType, bizId: p.bizId }, signal);
  if (grant.fileCode !== p.fileCode || grant.action !== action || !safeContentUrl(grant.url)
    || grant.method !== 'GET' || Object.keys(grant.headers).length) {
    throw new Error(action === 'PREVIEW' ? '附件预览授权无效，请重新预览' : '附件下载授权无效，请重试');
  }
  return grant;
}
