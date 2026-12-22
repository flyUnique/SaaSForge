import { Alert } from 'antd';
import { useRef, useState } from 'react';

import { ApiError } from '../../../shared/api/httpClient';

type BiResourceActionFeedback = {
  runningKey?: string;
  error?: string;
  clearError: () => void;
  runAction: (key: string, action: () => Promise<void>, fallbackMessage: string) => Promise<void>;
};

export function useBiResourceActionFeedback(): BiResourceActionFeedback {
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
      setError(errorMessage(caught, fallbackMessage));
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

export function BiResourceActionErrorAlert({
  message,
  onClose
}: {
  message?: string;
  onClose: () => void;
}) {
  if (!message) {
    return null;
  }

  return (
    <Alert
      type="error"
      showIcon
      closable
      message={message}
      onClose={onClose}
    />
  );
}

function errorMessage(caught: unknown, fallbackMessage: string): string {
  if (caught instanceof ApiError) {
    const message = caught.message.trim();
    return friendlyBiActionErrorMessage(message, caught.code) ?? (message || fallbackMessage);
  }
  if (caught instanceof Error && caught.message.trim()) {
    return friendlyBiActionErrorMessage(caught.message.trim()) ?? caught.message;
  }
  return fallbackMessage;
}

function friendlyBiActionErrorMessage(message: string, code?: string): string | undefined {
  if (code === 'BI_DEPENDENCY_CHANGED' || message.includes('Governed Query dependency changed')) {
    return '数据集依赖的查询或数据源已变化，请打开数据集草稿重新校验并发布后再启用。';
  }
  if (code === 'BI_QUERY_UNAVAILABLE' || message.includes('BI query is unavailable')) {
    return '数据集底层查询不可用，请检查查询发布状态和数据源连接后重试。';
  }
  if (code === 'BI_QUERY_SCHEMA_CHANGED' || message.includes('BI query schema changed')) {
    return '数据集底层查询结构已变化，请更新字段映射并重新发布数据集。';
  }
  if (code === 'BI_CONFIGURATION_INVALID') {
    return '数据集配置无效，请检查参数绑定、字段结构和行数限制后重试。';
  }
  if (code === 'BI_VERSION_CONFLICT') {
    return '数据集已被其他操作更新，请刷新列表后重试。';
  }
  if (message.includes('Dataset already has a draft')) {
    return '该数据集已有草稿，请刷新后继续编辑草稿';
  }
  if (message.includes('Chart already has a draft') || message.includes('BI resource already has a draft')) {
    return '该资源已有草稿，请刷新后继续编辑草稿';
  }
  if (message.includes('Dashboard already has a draft')) {
    return '该看板已有草稿，请刷新后继续编辑草稿';
  }
  return undefined;
}
