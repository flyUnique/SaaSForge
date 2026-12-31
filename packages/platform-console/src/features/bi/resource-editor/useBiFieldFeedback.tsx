import { Typography } from 'antd';
import { useEffect, useId, useState } from 'react';
import { biMetadataIssue, type BiFieldError, type BiMetadataValues } from './biEditorFields';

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
      // Form.Item animates help on exit. Keep this alert in the same render as aria-describedby
      // so clearing and immediately rejecting the same field cannot remove the new message.
      extra: <Typography.Text id={htmlFor + '-error'} role="alert" type="danger">{issue.message}</Typography.Text>
    };
  }
  function clear(...fields: string[]) {
    if (!fields.length || (issue && fields.includes(issue.field))) report(undefined);
  }
  function validMetadata(values: BiMetadataValues, creating: boolean) {
    const problem = biMetadataIssue(values, creating);
    report(problem);
    return !problem;
  }
  return { control, feedback, clear, report, validMetadata };
}
