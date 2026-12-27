import { useEffect, useId, useState } from 'react';
import type { BiFieldError } from './biEditorFields';

/** Return to the rejected field once the editor has released its submission lock. */
export function useBiFieldFeedback(identity: string | undefined, pending: boolean) {
  const prefix = useId();
  const [issue, report] = useState<BiFieldError>();
  useEffect(() => { report(undefined); }, [identity]);
  useEffect(() => {
    if (!issue || pending) return;
    const input = document.getElementById(prefix + '-' + issue.field);
    input?.focus({ preventScroll: true });
    input?.scrollIntoView?.({ block: 'center' });
  }, [issue, pending, prefix]);

  function control(field: string) {
    const id = prefix + '-' + field;
    return {
      id,
      'aria-invalid': issue?.field === field || undefined,
      'aria-describedby': issue?.field === field ? id + '-error' : undefined
    };
  }
  function feedback(field: string) {
    const htmlFor = prefix + '-' + field;
    if (issue?.field !== field) return { htmlFor };
    return {
      htmlFor,
      validateStatus: 'error' as const,
      help: <span id={htmlFor + '-error'} role="alert">{issue.message}</span>
    };
  }
  function clear(field?: string) {
    if (!field || issue?.field === field) report(undefined);
  }
  return { control, feedback, clear, report };
}
