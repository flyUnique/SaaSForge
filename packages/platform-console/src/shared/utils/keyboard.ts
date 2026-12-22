import type { KeyboardEvent as ReactKeyboardEvent } from 'react';

/** Some browsers expose the final IME confirmation only as a legacy process key. */
export function isComposingKey(event: KeyboardEvent) {
  return event.isComposing || event.keyCode === 229;
}

/** PageDown acts on the menu only while the combobox owns an open popup. */
export function isSelectPageDown(event: ReactKeyboardEvent<HTMLElement>) {
  return event.key === 'PageDown' && !event.repeat && !isComposingKey(event.nativeEvent)
    && !event.altKey && !event.ctrlKey && !event.metaKey && !event.shiftKey
    && event.currentTarget.getAttribute('aria-expanded') === 'true';
}
