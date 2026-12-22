import { Alert } from 'antd';
import { useCallback, useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { useFeedback } from './useFeedback';

/** Component-owned error state, rendered by the caller next to its working content. */
export function usePageFeedback() {
  const feedback = useFeedback();
  const [error, setError] = useState<ReactNode>();
  const reportError = useCallback((content: ReactNode) => { setError(content); }, []);
  const clearError = useCallback(() => { setError(undefined); }, []);
  const messageApi = feedback.message;
  const reportSuccess = useCallback((...args: Parameters<typeof messageApi.success>) => {
    setError(undefined);
    return messageApi.success(...args);
  }, [messageApi]);
  const message = useMemo(() => ({ ...messageApi, error: reportError, success: reportSuccess }), [messageApi, reportError, reportSuccess]);
  const feedbackError = error ? <Alert type="error" showIcon closable message={error} onClose={() => setError(undefined)} style={{ marginBottom: 16 }} /> : null;
  return { ...feedback, message, feedbackError, clearError };
}
