import { Alert, Button, Modal } from 'antd';
import { useRef, useState, type RefObject } from 'react';

import { DamagedSessionRecovery } from '../api/sessionRecoveryStorage';
import { focusDialogButton } from '../utils/overlayFocus';
import { useFeedback } from './useFeedback';

type Props = {
  cause: unknown;
  onRetry: () => void;
  compact?: boolean;
  disabled?: boolean;
  triggerRef?: RefObject<HTMLButtonElement>;
};

/** An explicit local repair never retries a mutation or accepts a server outcome. */
export function SessionRecoveryWarning({ cause, onRetry, compact, disabled, triggerRef }: Props) {
  const { message } = useFeedback();
  const fallbackTrigger = useRef<HTMLButtonElement>(null);
  const trigger = triggerRef ?? fallbackTrigger;
  const [review, setReview] = useState<{ damage?: DamagedSessionRecovery }>();
  const [failed, setFailed] = useState(false);
  const damage = cause instanceof DamagedSessionRecovery ? cause : undefined;
  const action = <Button ref={trigger} size="small" disabled={disabled} onClick={() => {
    setFailed(false);
    setReview({ damage });
  }}>检查核对记录</Button>;

  function closeReview() {
    setReview(undefined);
    // Unmount on close so a pending opening animation cannot take focus back from the trigger.
    trigger.current?.focus();
  }

  function retry() {
    if (disabled || !review) return;
    if (review.damage) {
      try {
        if (!review.damage.repair()) void message.info('核对记录已变化，已保留并重新读取。');
      } catch {
        setFailed(true);
        return;
      }
    }
    closeReview();
    onRetry();
  }

  return <>
    {compact ? action : <Alert type="warning" showIcon action={action}
      message={damage ? '本标签页有损坏的核对记录。' : '无法读取本标签页的核对记录。'} />}
    {review && <Modal open title="检查核对记录" maskClosable={false}
      focusTriggerAfterClose={false} onCancel={closeReview} onOk={retry}
      footer={(_, { OkBtn }) => <>
        <Button ref={focusDialogButton} onClick={closeReview}>保留并关闭</Button>
        <OkBtn />
      </>}
      okText={review.damage ? '仅清除损坏记录' : '重新读取'} okButtonProps={{ danger: !!review.damage, disabled }}>
      {review.damage
        ? <p>本标签页的部分操作记录无法识别。清除后会保留可读取的核对标识，损坏的部分将无法继续核对。原请求仍可能执行，请先确认最新状态。</p>
        : <p>当前无法读取核对记录。请检查浏览器的会话存储后重新读取。此操作不会再次提交请求。</p>}
      {failed && <div role="alert">无法保存核对记录，请检查浏览器的会话存储后重试。</div>}
    </Modal>}
  </>;
}
