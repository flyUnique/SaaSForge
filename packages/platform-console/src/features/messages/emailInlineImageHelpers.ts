import type { FormInstance, InputRef } from 'antd';
import type { EmailInlineImageFormItem, NotificationFileSelection } from './messageManagementTypes';

export const cidPattern = /^[A-Za-z0-9._-]{1,80}$/;

export function normalizeCid(value?: string) {
  if (!value) {
    return undefined;
  }
  const normalized = value.trim().replace(/^cid:/i, '');
  return cidPattern.test(normalized) ? normalized : undefined;
}

export function generateCid(filename?: string, existingCids: string[] = []) {
  const used = new Set(existingCids.map((cid) => cid.toLowerCase()));
  const base =
    filenameBase(filename)
      .toLowerCase()
      .replace(/[^a-z0-9._-]+/g, '-')
      .replace(/[-.]+$/g, '')
      .replace(/^[-.]+/g, '')
      .replace(/-{2,}/g, '-')
      .slice(0, 72) || 'image';

  let candidate = base;
  let index = 2;
  while (used.has(candidate.toLowerCase())) {
    const suffix = `-${index}`;
    candidate = `${base.slice(0, 80 - suffix.length)}${suffix}`;
    index += 1;
  }
  return candidate;
}

// Ant Form.List can contain untouched rows while another image is being uploaded.
export function selectInlineImage(
  items: (EmailInlineImageFormItem | undefined)[] | undefined,
  index: number,
  selection: NotificationFileSelection
): EmailInlineImageFormItem {
  const used = (items ?? []).flatMap((item, i) => {
    const cid = i !== index && normalizeCid(item?.cid);
    return cid ? [cid] : [];
  });
  const filename = selection.file?.originalFilename ?? selection.pendingFile?.name ?? selection.fileCode;
  return {
    ...selection,
    cid: normalizeCid(items?.[index]?.cid) ?? (filename ? generateCid(filename, used) : undefined)
  };
}

export function extractCidReferences(html?: string) {
  if (!html?.trim()) {
    return [];
  }
  const references = new Set<string>();
  if (typeof DOMParser !== 'undefined') {
    const document = new DOMParser().parseFromString(html, 'text/html');
    document.querySelectorAll('img[src]').forEach((image) => {
      const cid = normalizeCid(image.getAttribute('src') ?? undefined);
      if (cid) {
        references.add(cid);
      }
    });
  } else {
    const pattern = /<img\b[^>]*\bsrc\s*=\s*["']?cid:([^"'\s>]+)["']?[^>]*>/gi;
    for (const match of html.matchAll(pattern)) {
      const cid = normalizeCid(match[1]);
      if (cid) {
        references.add(cid);
      }
    }
  }
  return Array.from(references);
}

export function insertCidImage(
  html: string | undefined,
  cid: string,
  alt?: string
) {
  const normalizedCid = normalizeCid(cid);
  if (!normalizedCid) {
    throw new Error('Invalid cid');
  }
  const snippet = `<img src="cid:${normalizedCid}" alt="${escapeHtmlAttribute(alt || normalizedCid)}">`;
  const current = html ?? '';
  return current.trim() ? `${current}\n${snippet}` : snippet;
}

function filenameBase(filename?: string) {
  if (!filename?.trim()) {
    return 'image';
  }
  const withoutPath = filename.trim().split(/[\\/]/).pop() ?? filename.trim();
  const dotIndex = withoutPath.lastIndexOf('.');
  return dotIndex > 0 ? withoutPath.slice(0, dotIndex) : withoutPath;
}

function escapeHtmlAttribute(value: string) {
  return value
    .replace(/&/g, '&amp;')
    .replace(/"/g, '&quot;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

export function revealInvalidImageCids(form: FormInstance) {
  for (const { name, errors } of form.getFieldsError()) {
    if (name[2] !== 'cid' || !errors.length) continue;
    const field: InputRef | undefined = form.getFieldInstance(name);
    const details = field?.input?.closest('details');
    if (details) details.open = true;
  }
}
