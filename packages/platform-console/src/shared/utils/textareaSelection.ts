/** Native selection can leave the selected text outside the textarea's own viewport. */
export function revealTextareaSelection(control: HTMLTextAreaElement, start: number, end: number) {
  control.setSelectionRange(start, end);
  if (!control.clientHeight || control.scrollHeight <= control.clientHeight) return;

  // Measure through the first selected character at the same text width. Counting
  // newlines misses soft wraps, and changing the real value would break undo.
  const probe = control.cloneNode(false) as HTMLTextAreaElement;
  probe.removeAttribute('id');
  probe.removeAttribute('name');
  probe.removeAttribute('autofocus');
  probe.setAttribute('aria-hidden', 'true');
  probe.tabIndex = -1;
  Object.assign(probe.style, {
    position: 'fixed', visibility: 'hidden', overflow: 'hidden', boxSizing: 'border-box',
    border: 'none', width: control.clientWidth + 'px', height: '0', minHeight: '0'
  });
  probe.value = control.value.slice(0, start + 1);
  control.after(probe);
  try {
    control.scrollTop = probe.scrollHeight - control.clientHeight / 2;
  } finally {
    probe.remove();
  }
}
