import DOMPurify from 'dompurify';
import type {
  UponSanitizeAttributeHookEvent,
  UponSanitizeElementHookEvent
} from 'dompurify';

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

export function sanitizeEmailHtml(content: string) {
  const sanitized = DOMPurify.sanitize(content, {
    RETURN_DOM: true,
    ALLOWED_TAGS: safeHtmlTags,
    ALLOWED_ATTR: Array.from(safeHtmlAttributes),
    ALLOWED_URI_REGEXP: /^(?:(?:https?):|cid:)/i,
    FORBID_TAGS: ['script', 'style', 'iframe', 'svg', 'math']
  });
  return sanitized instanceof Element ? sanitized : undefined;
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
