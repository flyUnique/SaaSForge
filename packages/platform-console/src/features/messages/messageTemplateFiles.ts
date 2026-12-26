import { directUploadFile } from '../../shared/api/fileApi';
import type { MessageTemplatePayload } from '../../shared/api/notificationApi';
import type { PendingEmailTemplateFileUpload } from './messageManagementTypes';
import { toRecord } from './messageObjectValues';

export type UploadedEmailFiles = WeakMap<
  File,
  {
    templateId: string;
    kind: PendingEmailTemplateFileUpload['kind'];
    fileCode: string;
  }
>;

export async function withUploadedPendingEmailFiles(
  templateId: string,
  payload: MessageTemplatePayload,
  pendingFiles: PendingEmailTemplateFileUpload[],
  uploaded: UploadedEmailFiles = new WeakMap()
): Promise<MessageTemplatePayload> {
  const config = parseJsonObject(payload.configPayload);
  const email = toRecord(config.email) ?? {};
  const signature = toRecord(email.signature) ?? {};
  const inlineImages = objectArray(signature.inlineImages);
  const attachments = objectArray(email.attachments);

  // The initial draft omits local files, so insert each uploaded item before the next saved row.
  for (const pending of [...pendingFiles].sort((a, b) => a.index - b.index)) {
    let asset = uploaded.get(pending.file);
    if (!asset || asset.templateId !== templateId || asset.kind !== pending.kind) {
      const { fileCode } = await directUploadFile(pending.file, {
        filePurpose: 'notification_email_attachment',
        bizType: 'message_template',
        bizId: templateId,
        bizRole: pending.kind === 'SIGNATURE_IMAGE' ? 'email_signature_image' : 'email_attachment',
        visibility: 'INTERNAL',
        sensitivityLevel: 'INTERNAL'
      });
      asset = { templateId, kind: pending.kind, fileCode };
      uploaded.set(pending.file, asset);
    }
    if (pending.kind === 'SIGNATURE_IMAGE') {
      inlineImages.splice(pending.index, 0, {
        cid: pending.cid,
        fileCode: asset.fileCode
      });
    } else {
      attachments.splice(pending.index, 0, {
        source: 'STATIC_FILE',
        fileCode: asset.fileCode,
        displayName: pending.displayName ?? pending.file.name,
        required: pending.required
      });
    }
  }

  const nextSignature = {
    ...signature,
    ...(inlineImages.length > 0 ? { inlineImages } : {})
  };
  const nextEmail = {
    ...email,
    signature: nextSignature,
    ...(attachments.length > 0 ? { attachments } : {})
  };

  return {
    ...payload,
    configPayload: JSON.stringify({
      ...config,
      email: nextEmail
    })
  };
}

function parseJsonObject(value?: string): Record<string, unknown> {
  if (!value) {
    return {};
  }
  try {
    const parsed = JSON.parse(value) as unknown;
    return toRecord(parsed) ?? {};
  } catch {
    return {};
  }
}

function objectArray(value: unknown) {
  return Array.isArray(value) ? value.map(toRecord).filter((item) => item !== undefined) : [];
}
