function saveLink(url: string, filename: string) {
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  link.rel = 'noopener noreferrer';
  document.body.appendChild(link);
  try { link.click(); } finally { link.remove(); }
}

/** The browser ignores the download attribute on cross-origin storage URLs. */
export function downloadUrl(url: string, filename: string) {
  if (new URL(url, document.baseURI).origin !== location.origin) {
    window.open(url, '_blank', 'noopener,noreferrer');
    return;
  }
  saveLink(url, filename);
}

/** Download an already authorized Blob and release the temporary browser reference. */
export function downloadBlob(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob);
  try { saveLink(url, filename); } finally { URL.revokeObjectURL(url); }
}
