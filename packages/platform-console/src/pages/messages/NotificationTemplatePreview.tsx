import DOMPurify from 'dompurify';
import type {
  UponSanitizeAttributeHookEvent,
  UponSanitizeElementHookEvent
} from 'dompurify';
import { useCallback, useEffect, useMemo, useState } from 'react';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import { safeContentUrl } from '../../shared/utils/safeContentUrl';

import type {
  MessageChannel,
  MessageContentFormat
} from '../../shared/api/notificationApi';
import { renderPreviewTemplate } from './notificationPreviewModel';
import './NotificationTemplatePreview.css';

type InlineImage = { cid: string; filename: string; previewUrl?: string };

export type NotificationTemplatePreviewProps = {
  channel: MessageChannel;
  contentFormat: MessageContentFormat;
  subject?: string;
  body: string;
  variables?: Record<string, string>;
  emailSignature?: {
    content?: string;
    inlineImages?: InlineImage[];
  };
  attachments?: Array<{
    filename: string;
    contentType?: string;
    resolutionStatus?: string;
    errorCode?: string;
  }>;
};

const safeHtmlTags = [
  'p', 'br', 'span', 'div',
  'b', 'strong', 'i', 'em', 'u',
  'ul', 'ol', 'li',
  'h1', 'h2', 'h3', 'h4', 'h5', 'h6',
  'blockquote', 'pre', 'code', 'hr',
  'table', 'thead', 'tbody', 'tr', 'td', 'th',
  'a', 'img'
];

const safeHtmlAttributes = new Set([
  'href',
  'src',
  'alt',
  'style',
  'width',
  'height',
  'role',
  'cellpadding',
  'cellspacing',
  'border',
  'colspan',
  'rowspan'
]);

const safeStyleProperties = new Set([
  'background',
  'background-color',
  'border',
  'border-bottom',
  'border-collapse',
  'border-left',
  'border-radius',
  'border-right',
  'border-top',
  'color',
  'display',
  'font-family',
  'font-size',
  'font-weight',
  'height',
  'line-height',
  'margin',
  'margin-bottom',
  'margin-left',
  'margin-right',
  'margin-top',
  'max-width',
  'padding',
  'padding-bottom',
  'padding-left',
  'padding-right',
  'padding-top',
  'text-align',
  'text-decoration',
  'vertical-align',
  'width'
]);

const cidImageSource = /^cid:[A-Za-z0-9._-]{1,80}$/;
const safeNumericAttribute = /^\d{1,4}$/;
const unsafeStyleValue = /(?:url\s*\(|expression\s*\(|javascript:|[<>])/i;

DOMPurify.addHook('uponSanitizeElement', (node: Node, data: UponSanitizeElementHookEvent) => {
  if (data.tagName === 'img' && node instanceof HTMLImageElement && !cidImageSource.test(node.getAttribute('src') ?? '')) {
    node.remove();
  }
});

DOMPurify.addHook('uponSanitizeAttribute', (_node: Element, data: UponSanitizeAttributeHookEvent) => {
  if (data.attrName === 'src' && !cidImageSource.test(data.attrValue)) {
    data.keepAttr = false;
    return;
  }
  if (['width', 'height', 'cellpadding', 'cellspacing', 'border'].includes(data.attrName)) {
    data.keepAttr = safeNumericAttribute.test(data.attrValue);
    data.forceKeepAttr = data.keepAttr;
    return;
  }
  if (data.attrName !== 'style') {
    return;
  }
  const style = sanitizeInlineStyle(data.attrValue);
  if (!style) {
    data.keepAttr = false;
    return;
  }
  data.attrValue = style;
});

export function NotificationTemplatePreview({
  channel,
  contentFormat,
  subject,
  body,
  variables = {},
  emailSignature,
  attachments = []
}: NotificationTemplatePreviewProps) {
  const renderedSubject = renderPreviewTemplate(subject ?? '', variables);
  const renderedBody = renderPreviewTemplate(body, variables);
  const renderedSignature = renderPreviewTemplate(emailSignature?.content ?? '', variables);
  const emailSignatureContentFormat: MessageContentFormat =
    contentFormat === 'PLAIN_TEXT' ? 'PLAIN_TEXT' : 'HTML';

  if (channel === 'HTTP_CALLBACK') {
    return (
      <section className="notification-preview" aria-label="HTTP 回调预览">
        <PreviewHeader label="HTTP 回调预览" meta={contentFormat} />
        {renderedSubject ? <strong className="notification-preview__title">{renderedSubject}</strong> : null}
        <div className="notification-preview__plain">{renderedBody}</div>
      </section>
    );
  }

  if (channel === 'EMAIL') {
    return (
      <section className="notification-preview notification-preview--email" aria-label="邮件预览">
        <PreviewHeader label="邮件预览" />
        <div className="notification-preview__email-subject">
          <span>主题</span>
          <strong>{renderedSubject || '（无主题）'}</strong>
        </div>
        <div className="notification-preview__email-body">
          <PreviewContent
            content={renderedBody}
            contentFormat={contentFormat}
            iframeTitle="邮件正文预览"
          />
          {renderedSignature ? (
            <div className="notification-preview__signature">
              <span className="notification-preview__section-label">签名</span>
              <PreviewContent
                content={renderedSignature}
                contentFormat={emailSignatureContentFormat}
                inlineImages={emailSignature?.inlineImages}
                iframeTitle="邮件签名预览"
              />
            </div>
          ) : null}
        </div>
        {emailSignature?.inlineImages?.length ? (
          <PreviewFileList
            label="签名图片"
            items={emailSignature.inlineImages.map((item) => `${item.filename} · cid:${item.cid}`)}
          />
        ) : null}
        {attachments.length ? (
          <PreviewFileList
            label="附件"
            items={attachments.map(attachmentSummary)}
          />
        ) : null}
      </section>
    );
  }

  if (channel === 'SMS') {
    return (
      <section className="notification-preview notification-preview--sms" aria-label="短信预览">
        <PreviewHeader label="短信预览" meta={`${renderedBody.length} 字符`} />
        <div className="notification-preview__sms-bubble">
          <PreviewContent content={renderedBody} contentFormat={contentFormat} />
        </div>
      </section>
    );
  }

  if (channel === 'DINGTALK') {
    return (
      <section className="notification-preview notification-preview--dingtalk" aria-label="钉钉预览">
        <PreviewHeader label="钉钉预览" />
        {renderedSubject ? <strong className="notification-preview__title">{renderedSubject}</strong> : null}
        <PreviewContent content={renderedBody} contentFormat={contentFormat} />
      </section>
    );
  }

  return (
    <section className="notification-preview notification-preview--inbox" aria-label="站内信预览">
      <PreviewHeader label="站内信预览" />
      {renderedSubject ? <strong className="notification-preview__title">{renderedSubject}</strong> : null}
      <PreviewContent content={renderedBody} contentFormat={contentFormat} />
    </section>
  );
}

function PreviewHeader({ label, meta }: { label: string; meta?: string }) {
  return (
    <header className="notification-preview__header">
      <span>{label}</span>
      {meta ? <span className="notification-preview__meta">{meta}</span> : null}
    </header>
  );
}

function PreviewContent({
  content,
  contentFormat,
  inlineImages,
  iframeTitle = 'HTML 正文预览'
}: {
  content: string;
  contentFormat: MessageContentFormat;
  iframeTitle?: string;
  inlineImages?: InlineImage[];
}) {
  const srcDoc = useMemo(() => contentFormat === 'HTML' ? safeHtmlDocument(content, inlineImages) : '', [content, contentFormat, inlineImages]);
  const [frameHeight, setFrameHeight] = useState(220);
  const resizeFrame = useCallback((element: HTMLIFrameElement | null) => {
    const body = element?.contentDocument?.body;
    const documentElement = element?.contentDocument?.documentElement;
    const contentHeight = Math.max(
      body?.scrollHeight ?? 0,
      documentElement?.scrollHeight ?? 0,
      220
    );
    setFrameHeight(contentHeight + 2);
  }, []);

  useEffect(() => {
    setFrameHeight(220);
  }, [srcDoc]);

  if (contentFormat === 'MARKDOWN') {
    return (
      <div className="notification-preview__markdown">
        <ReactMarkdown
          skipHtml
          remarkPlugins={[remarkGfm]}
          transformLinkUri={safeContentUrl}
          components={{
            img: () => null,
            a: ({ href, children }) => href ? (
              <a href={href} target="_blank" rel="noreferrer noopener">
                {children}
              </a>
            ) : <span>{children}</span>
          }}
        >
          {content}
        </ReactMarkdown>
      </div>
    );
  }
  if (contentFormat === 'HTML') {
    return (
      <iframe
        className="notification-preview__html-frame"
        title={iframeTitle}
        sandbox="allow-same-origin"
        srcDoc={srcDoc}
        style={{ height: frameHeight }}
        onLoad={(event) => resizeFrame(event.currentTarget)}
      />
    );
  }
  return (
    <div className="notification-preview__plain" data-testid="notification-plain-content">
      {content}
    </div>
  );
}

function PreviewFileList({ label, items }: { label: string; items: string[] }) {
  return (
    <div className="notification-preview__files">
      <span className="notification-preview__section-label">{label}</span>
      <ul>
        {items.map((item) => <li key={item}>{item}</li>)}
      </ul>
    </div>
  );
}

function attachmentSummary(attachment: NonNullable<NotificationTemplatePreviewProps['attachments']>[number]) {
  return [
    attachment.filename,
    attachment.contentType,
    attachment.resolutionStatus === 'RESOLVED'
      ? '已解析'
      : attachment.resolutionStatus === 'SKIPPED'
        ? '已跳过'
        : attachment.resolutionStatus,
    attachment.errorCode ? `错误=${attachment.errorCode}` : null
  ]
    .filter(Boolean)
    .join(' · ');
}

function safeHtmlDocument(content: string, inlineImages?: InlineImage[]) {
  const sanitized = DOMPurify.sanitize(content, {
    RETURN_DOM: true,
    ALLOWED_TAGS: safeHtmlTags,
    ALLOWED_ATTR: Array.from(safeHtmlAttributes),
    ALLOWED_URI_REGEXP: /^(?:(?:https?):|cid:)/i,
    FORBID_TAGS: ['script', 'style', 'iframe', 'svg', 'math']
  });
  if (!(sanitized instanceof Element)) return '';
  // The browser cannot resolve a mail client's cid: scheme. Only the file picker supplies preview URLs.
  for (const image of sanitized.querySelectorAll('img')) {
    const cid = image.getAttribute('src')?.slice(4);
    const source = inlineImages?.find(item => item.cid === cid)?.previewUrl;
    if (source && (source.startsWith('blob:') || safeContentUrl(source))) {
      image.referrerPolicy = 'no-referrer';
      image.setAttribute('src', source);
    } else {
      image.replaceWith(image.alt || (cid ? `[图片 ${cid}]` : ''));
    }
  }
  return `<!doctype html><html><head><meta charset="utf-8"></head><body>${sanitized.innerHTML}</body></html>`;
}

function sanitizeInlineStyle(value: string) {
  return value
    .split(';')
    .map((declaration) => declaration.trim())
    .filter(Boolean)
    .flatMap((declaration) => {
      const separator = declaration.indexOf(':');
      if (separator <= 0) {
        return [];
      }
      const property = declaration.slice(0, separator).trim().toLowerCase();
      const propertyValue = declaration.slice(separator + 1).trim();
      if (!safeStyleProperties.has(property) || unsafeStyleValue.test(propertyValue)) {
        return [];
      }
      return [`${property}:${propertyValue}`];
    })
    .join(';');
}
