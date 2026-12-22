import { directUploadFile } from '../../shared/api/fileApi';
import type { MessageTemplatePayload } from '../../shared/api/notificationApi';
import type { PendingEmailTemplateFileUpload } from './messageManagementTypes';
import { toRecord } from './messageObjectValues';

export async function withUploadedPendingEmailFiles(
  templateId: string,
  payload: MessageTemplatePayload,
  pendingFiles: PendingEmailTemplateFileUpload[]
): Promise<MessageTemplatePayload> {
  const config = parseJsonObject(payload.configPayload);
  const email = toRecord(config.email) ?? {};
  const signature = toRecord(email.signature) ?? {};
  const inlineImages = objectArray(signature.inlineImages);
  const attachments = objectArray(email.attachments);

  for (const pending of pendingFiles) {
    const asset = await directUploadFile(pending.file, {
      filePurpose: 'notification_email_attachment',
      bizType: 'message_template',
      bizId: templateId,
      bizRole:
        pending.kind === 'SIGNATURE_IMAGE'
          ? 'email_signature_image'
          : 'email_attachment',
      visibility: 'INTERNAL',
      sensitivityLevel: 'INTERNAL'
    });
    if (pending.kind === 'SIGNATURE_IMAGE') {
      inlineImages[pending.index] = {
        cid: pending.cid,
        fileCode: asset.fileCode
      };
    } else {
      attachments[pending.index] = {
        source: 'STATIC_FILE',
        fileCode: asset.fileCode,
        displayName: pending.displayName ?? pending.file.name,
        required: pending.required
      };
    }
  }

  const nextSignature = {
    ...signature,
    ...(inlineImages.length > 0
      ? { inlineImages: compactObjects(inlineImages) }
      : {})
  };
  const nextEmail = {
    ...email,
    signature: nextSignature,
    ...(attachments.length > 0
      ? { attachments: compactObjects(attachments) }
      : {})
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

function objectArray(
  value: unknown
): Array<Record<string, unknown> | undefined> {
  return Array.isArray(value)
    ? value.map((item) => toRecord(item)).filter((item) => item !== undefined)
    : [];
}

function compactObjects(
  items: Array<Record<string, unknown> | undefined>
): Record<string, unknown>[] {
  return items.filter((item): item is Record<string, unknown> => Boolean(item));
}
