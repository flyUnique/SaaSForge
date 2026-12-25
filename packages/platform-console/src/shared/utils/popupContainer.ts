// Keep interactive overlays inside their owning landmark or modal focus boundary.
export function getPopupContainer(trigger: HTMLElement): HTMLElement {
  return trigger.closest<HTMLElement>('[role="dialog"], main, [role="main"]') ?? trigger.ownerDocument.body;
}

// A modal takes focus back from portals outside it. A drawer tracks removed children,
// so a confirmation in a drawer must stay outside that tracking boundary.
export function getConfirmationContainer(trigger: HTMLElement): HTMLElement {
  return trigger.closest<HTMLElement>('.ant-modal-content') ?? trigger.ownerDocument.body;
}
