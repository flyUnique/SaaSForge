import { Alert } from 'antd';
import { useRef, useState } from 'react';

type ReportResourceActionFeedback = {
  runningKey?: string;
  error?: string;
  clearError: () => void;
  runAction: (key: string, action: () => Promise<void>, fallbackMessage: string) => Promise<void>;
};

export function useReportResourceActionFeedback(): ReportResourceActionFeedback {
  const [runningKey, setRunningKey] = useState<string>();
  const [error, setError] = useState<string>();
  const runningKeyRef = useRef<string>();

  async function runAction(key: string, action: () => Promise<void>, fallbackMessage: string) {
    if (runningKeyRef.current) {
      return;
    }
    runningKeyRef.current = key;
    setRunningKey(key);
    setError(undefined);
    try {
      await action();
    } catch (caught) {
      setError(caught instanceof Error && caught.message.trim() ? caught.message.trim() : fallbackMessage);
    } finally {
      runningKeyRef.current = undefined;
      setRunningKey(undefined);
    }
  }

  return {
    runningKey,
    error,
    clearError: () => setError(undefined),
    runAction
  };
}

export function ReportResourceActionErrorAlert({
  message,
  onClose
}: {
  message?: string;
  onClose: () => void;
}) {
  if (!message) {
    return null;
  }

  return <Alert type="error" showIcon closable message={message} onClose={onClose} />;
}
