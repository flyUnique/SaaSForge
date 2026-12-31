import { useEffect } from 'react';

function isErrorTarget(node: EventTarget | null): node is HTMLElement {
  return node instanceof HTMLElement && node.matches('[aria-invalid="true"], :is([role="alert"], [role="status"])[tabindex="-1"]');
}

function revealFocusedError(observer?: ResizeObserver) {
  const field = document.activeElement;
  if (!isErrorTarget(field)) return;
  const body = field.closest<HTMLElement>('.ant-modal-body, .ant-drawer-body');
  if (!body || body.closest('[inert], [aria-hidden="true"]')) return;

  const control = field.getBoundingClientRect();
  const view = body.getBoundingClientRect();
  let bottom = control.bottom;
  for (const id of field.getAttribute('aria-describedby')?.split(/\s+/) ?? []) {
    const help = document.getElementById(id);
    if (!help || !body.contains(help)) continue;
    observer?.observe(help);
    bottom = Math.max(bottom, help.getBoundingClientRect().bottom);
  }
  if (!view.height || (control.top >= view.top && bottom <= view.bottom)) return;
  // Opening animations scale the rectangles, but scrollTop uses unscaled layout pixels.
  // Keep the input first when the message is too tall to fit with it.
  const space = view.height - (bottom - control.top);
  const distance = control.top - view.top - Math.max(0, space / 2);
  body.scrollTop += distance * body.offsetHeight / view.height;
}

/** Browser focus scrolling can leave the field's message under a fixed footer. */
export function useOverlayValidationVisibility() {
  useEffect(() => {
    let frame: number | undefined;
    // Ant Design may still be expanding the help text when Tab puts focus on the field.
    const observer = typeof ResizeObserver === 'undefined' ? undefined : new ResizeObserver(() => revealFocusedError());
    const stopObserving = () => observer?.disconnect();
    const schedule = () => {
      if (frame !== undefined) cancelAnimationFrame(frame);
      frame = requestAnimationFrame(() => {
        stopObserving();
        revealFocusedError(observer);
      });
    };
    const onFocus = (event: FocusEvent) => {
      if (isErrorTarget(event.target)) schedule();
    };
    document.addEventListener('focusin', onFocus);
    document.addEventListener('focusout', stopObserving);
    window.addEventListener('resize', schedule);
    return () => {
      stopObserving();
      document.removeEventListener('focusin', onFocus);
      document.removeEventListener('focusout', stopObserving);
      window.removeEventListener('resize', schedule);
      if (frame !== undefined) cancelAnimationFrame(frame);
    };
  }, []);
}
