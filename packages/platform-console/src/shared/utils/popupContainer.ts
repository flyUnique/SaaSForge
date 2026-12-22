// Keep interactive overlays inside their owning landmark or modal focus boundary.
export function getPopupContainer(trigger: HTMLElement): HTMLElement {
  return trigger.closest<HTMLElement>('[role="dialog"], main, [role="main"]') ?? trigger.ownerDocument.body;
}
