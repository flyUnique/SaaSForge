import { Alert } from 'antd';
import { useId, useRef, useState } from 'react';

export type ResourceIssue = { field: string; message: string };

export function useResourceValidation(draft: object, diagnostics: ResourceIssue[] = []) {
  const prefix = useId();
  const controls = useRef(new Map<string, { focus(): void }>());
  const [failure, setFailure] = useState<ResourceIssue & { draft: object }>();
  // Save failures belong to the submitted draft. Live diagnostics always use the current fields.
  const issues = failure?.draft === draft ? [failure, ...diagnostics] : diagnostics;
  const errorId = (field: string) => prefix + '-' + encodeURIComponent(field);

  function field(name: string) {
    const invalid = issues.some(issue => issue.field === name);
    return {
      ref: (control: { focus(): void } | null) => {
        if (control) controls.current.set(name, control);
        else controls.current.delete(name);
      },
      'aria-invalid': invalid || undefined,
      'aria-describedby': invalid ? errorId(name) : undefined
    };
  }

  function feedback(name: string) {
    const messages = issues.filter(issue => issue.field === name).map(issue => issue.message);
    if (!messages.length) return null;
    return <Alert type="error" showIcon message={<span id={errorId(name)}>{messages.join('；')}</span>} style={{ marginTop: 6 }} />;
  }

  function focus(name: string) {
    controls.current.get(name)?.focus();
  }

  function reject(name: string, message?: string) {
    if (message) setFailure({ draft, field: name, message });
    focus(name);
  }

  return { field, feedback, focus, reject };
}
