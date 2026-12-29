import { flushSync } from 'react-dom';
import { createRoot } from 'react-dom/client';
import ReactMarkdown from 'react-markdown';
import {
  emailSignatureMode,
  emailAttachmentSource
} from '../../../packages/platform-console/src/features/messages/messageTemplateConfig';
import { toRecord } from '../../../packages/platform-console/src/features/messages/messageObjectValues';
import { sanitizeEmailHtml } from '../../../packages/platform-console/src/features/messages/sanitizeEmailHtml';
import type { createFilesDemo } from './files';
import type { createNotificationAccounts } from './notificationAccounts';
import { MockFailure, type Fields } from './runtime';

export type DescribeUpload = ReturnType<typeof createFilesDemo>['describeUpload'];
type SignatureAccount = ReturnType<typeof createNotificationAccounts>['signatureAccount'];

const imageTypes = new Set(['image/png', 'image/jpeg', 'image/gif', 'image/webp']);
const maxAttachmentBytes = 15 * 1024 * 1024;

export function renderFragment(template: unknown, variables: Fields = {}) {
  let rendered = String(template ?? '');
  for (const [key, value] of Object.entries(variables)) {
    rendered = rendered.split('{{' + key + '}}').join(String(value));
  }
  return rendered;
}

function records(value: unknown): Fields[] {
  return Array.isArray(value) ? value.map(toRecord).filter((item): item is Fields => item !== undefined) : [];
}

function html(content: string) {
  return sanitizeEmailHtml(content)?.innerHTML ?? '';
}

function emailBody(content: string, format: unknown) {
  if (format === 'PLAIN_TEXT') return content;
  if (format === 'MARKDOWN') {
    const markdown = (
      <ReactMarkdown
        skipHtml
        disallowedElements={['img']}
        components={{
          a: ({ href, children }) =>
            href && /^https?:\/\//i.test(href) ? <a href={href}>{children}</a> : <>{children}</>
        }}
      >
        {content}
      </ReactMarkdown>
    );
    // Use the browser renderer in an isolated element. The server renderer requires Node streams.
    const container = document.createElement('div');
    const root = createRoot(container);
    try {
      flushSync(() => root.render(markdown));
      return html(container.innerHTML);
    } finally {
      root.unmount();
    }
  }
  return html(content);
}

function text(value: unknown) {
  return typeof value === 'string' && value.trim() ? value : '';
}

function resolveAttachment(
  rule: Fields,
  templateId: string,
  variables: Fields,
  describe: DescribeUpload,
  staticFile: DescribeUpload
) {
  const context = emailAttachmentSource(rule.source) === 'CONTEXT_FILE';
  const binding = toRecord(rule.binding);
  const fileCode = text(context ? variables[String(rule.variableName)] : rule.fileCode);
  const bizType = context ? text(variables[String(binding?.bizTypeField)]) : 'message_template';
  const bizId = context ? text(variables[String(binding?.bizIdField)]) : templateId;
  const bizRole = context ? text(binding?.bizRole) : 'email_attachment';
  const missing = !fileCode || !bizType || !bizId || !bizRole;
  const lookup = context ? describe : staticFile;
  const file = missing ? undefined : lookup(fileCode, { bizType, bizId, bizRole });
  const displayName = text(rule.displayName);
  if (file) return { ...file, filename: displayName || file.filename, resolutionStatus: 'RESOLVED' };
  if (rule.required !== false) {
    if (missing) throw new MockFailure('缺少必填邮件附件 ' + rule.variableName, 400, 'EMAIL_ATTACHMENT_REQUIRED');
    throw new MockFailure('无法解析必填邮件附件', 400, 'EMAIL_ATTACHMENT_FORBIDDEN');
  }
  return {
    filename: displayName || '未命名附件',
    resolutionStatus: 'SKIPPED',
    errorCode: missing ? 'EMAIL_ATTACHMENT_CONTEXT_MISSING' : 'EMAIL_ATTACHMENT_FORBIDDEN'
  };
}

export function createEmailRenderer(
  describe: DescribeUpload,
  signatureAccount: SignatureAccount,
  sharedFile: DescribeUpload = describe
) {
  function images(items: unknown, bizType: string, bizId: string, bizRole: string, lookup: DescribeUpload = describe) {
    return records(items).map((item) => {
      const file = lookup(text(item.fileCode), { bizType, bizId, bizRole });
      const contentType = file?.contentType.split(';')[0].trim().toLowerCase();
      if (!file || !contentType || !imageTypes.has(contentType))
        throw new MockFailure('无法解析邮件内联图片', 400, 'EMAIL_INLINE_IMAGE_FORBIDDEN');
      return { ...file, contentType, cid: item.cid };
    });
  }
  return (item: Fields, body: string, variables: Fields = {}) => {
    const id = String(item.id);
    const staticFile = item.tenantId === null ? sharedFile : describe;
    const config = toRecord(JSON.parse(String(item.configPayload || '{}')));
    const email = toRecord(config?.email);
    const signature = toRecord(email?.signature);
    const mode = emailSignatureMode(signature?.mode) ?? 'NONE';
    const plain = item.contentFormat === 'PLAIN_TEXT';
    let content = emailBody(body, item.contentFormat);
    let suffix = '';
    let inlineImages: ReturnType<typeof images> = [];
    if (mode === 'TEMPLATE_CUSTOM') {
      suffix = renderFragment(signature?.contentTemplate, variables);
      if (!plain)
        inlineImages = images(signature?.inlineImages, 'message_template', id, 'email_signature_image', staticFile);
    } else if (mode === 'ACCOUNT_DEFAULT') {
      const smtp = signatureAccount();
      if (!smtp) throw new MockFailure('未配置启用的邮箱账号', 400, 'EMAIL_SIGNATURE_REQUIRED');
      const defaults = toRecord(smtp.signature);
      const fragment = text(plain ? defaults?.textTemplate : defaults?.htmlTemplate);
      if (!fragment) throw new MockFailure('当前正文格式缺少邮箱账号默认签名', 400, 'EMAIL_SIGNATURE_REQUIRED');
      const { senderName, senderAddress, providerCode } = smtp.account;
      suffix = renderFragment(fragment, {
        senderName: senderName ?? '',
        senderAddress: senderAddress ?? '',
        providerCode
      });
      if (!plain)
        inlineImages = images(
          defaults?.inlineImages,
          'message_channel_account',
          String(smtp.account.id),
          'email_signature_image'
        );
    }
    if (!plain) {
      suffix = html(suffix);
      inlineImages.unshift(...images(email?.inlineImages, 'message_template', id, 'email_inline_image', staticFile));
    }
    if (suffix.trim())
      content += plain ? '\n\n' + suffix : '<div class="saasforge-email-signature">' + suffix + '</div>';
    let size = 0;
    const attachments = records(email?.attachments).map((rule) => {
      const resolved = resolveAttachment(rule, id, variables, describe, staticFile);
      if ('sizeBytes' in resolved) size += Number(resolved.sizeBytes);
      if (size > maxAttachmentBytes)
        throw new MockFailure('邮件附件总大小超过 15 MB', 400, 'EMAIL_ATTACHMENT_LIMIT_EXCEEDED');
      return resolved;
    });
    return {
      body: content,
      contentFormat: plain ? 'PLAIN_TEXT' : 'HTML',
      emailSignatureMode: mode,
      inlineImages,
      attachments
    };
  };
}
