import { useRef, type FormEvent } from 'react';

// rc-picker also shows hovered dates and times in its input. Only a native input event
// is a typed edit. A confirmed calendar selection or clear takes precedence over it.
export function useDatePickerText() {
  const typed = useRef<string>();
  function capture(event: FormEvent<HTMLElement>) {
    if (event.target instanceof HTMLInputElement) typed.current = event.target.value;
  }
  function take() {
    const text = typed.current;
    typed.current = undefined;
    return text;
  }
  return { capture, take };
}
