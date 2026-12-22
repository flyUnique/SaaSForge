import { useRef, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { ApiError } from '../../shared/api/httpClient';
import type {
  RecipientStrategyDefinition,
  RecipientLookupDefinition,
  MessageChannel,
  SendManualNotificationPayload
} from '../../shared/api/notificationApi';
import { sendManualNotification } from '../../shared/api/notificationApi';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { NotificationCompositionModal, type NotificationCompositionModalProps } from './NotificationCompositionModal';

export type ManualNotificationModalProps = {
  catalog?: NotificationCompositionModalProps['catalog'];
  open: boolean;
  onCancel: () => void;
  onAccepted: (requestId: string) => void;
  recipientStrategies: RecipientStrategyDefinition[];
  recipientLookups?: RecipientLookupDefinition[];
  publishedTemplateOptions: Array<{ label: string; value: string; channels: MessageChannel[] }>;
};

export function ManualNotificationModal(props: ManualNotificationModalProps) {
  const { sessionVersion } = useAuth();
  return props.open ? <ManualDraft key={sessionVersion} {...props} /> : null;
}

function ManualDraft({
  catalog,
  onCancel,
  onAccepted,
  recipientStrategies,
  recipientLookups,
  publishedTemplateOptions
}: ManualNotificationModalProps) {
  const { message } = usePageFeedback();
  const [locked, setLocked] = useState(false);
  const [terminalMessage, setTerminalMessage] = useState<string>();
  const submitted = useRef<SendManualNotificationPayload>();
  const requests = useRequestEpoch();

  async function submit(payload?: Omit<SendManualNotificationPayload, 'idempotencyKey'>) {
    const current = requests.begin('admission');
    const retry = Boolean(submitted.current);
    if (payload && !retry) {
      submitted.current = structuredClone({ ...payload, idempotencyKey: 'notification:manual:' + crypto.randomUUID() });
    }
    if (!submitted.current || terminalMessage) return;
    setLocked(true);
    let result;
    try {
      result = await sendManualNotification(submitted.current);
    } catch (error) {
      if (!current()) return;
      // A later rejection cannot disprove a previous timeout. Keep that exact request frozen.
      if (!retry && error instanceof ApiError && (error.status === 400 || error.status === 422)) {
        submitted.current = undefined;
        setLocked(false);
      }
      throw error;
    }
    if (!current()) return;
    if (['FAILED', 'PARTIAL_FAILED', 'CANCELLED'].includes(result.requestStatus)) {
      const status =
        result.requestStatus === 'FAILED'
          ? '已失败'
          : result.requestStatus === 'PARTIAL_FAILED'
            ? '部分失败'
            : '已取消';
      setTerminalMessage(`请求${status}，请核对收件人和投递记录。请求 ID：${result.requestId}`);
      onAccepted(result.requestId);
      return;
    }
    void message.success(
      result.requestStatus === 'COMPLETED'
        ? `请求处理已完成。请求 ID：${result.requestId}`
        : `已受理，后台发送中。请求 ID：${result.requestId}`
    );
    onAccepted(result.requestId);
    onCancel();
  }

  return (
    <NotificationCompositionModal
      catalog={catalog}
      ownerScope="TENANT"
      open
      saving={false}
      editingRule={null}
      manual={{ locked, terminalMessage, onSubmit: submit, onRetry: () => submit() }}
      triggerDefinitions={[]}
      recipientStrategies={recipientStrategies.filter(
        (strategy) => strategy.strategyType !== 'TRIGGER_FIELD_RECIPIENT' && strategy.applicableTriggers.length === 0
      )}
      recipientLookups={recipientLookups}
      publishedTemplateOptions={publishedTemplateOptions}
      onCancel={onCancel}
    />
  );
}
