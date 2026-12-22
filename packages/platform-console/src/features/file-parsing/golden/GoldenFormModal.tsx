import { Modal } from 'antd';
import type { ModalProps } from 'antd';
import { useEffect, useRef } from 'react';
import { useConfirmAction } from '../../../shared/design/useFeedback';
import { useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import { useOverlayFocusRestore } from '../../../shared/hooks/useOverlayFocusRestore';
import type { GoldenFormState } from './GoldenManagementPresentation';

export function GoldenFormModal({
  dirty,
  pending,
  onClose,
  onFormStateChange,
  ...props
}: Omit<ModalProps, 'open' | 'onCancel'> &
  GoldenFormState & {
    onClose: () => void;
    onFormStateChange?: (state: GoldenFormState) => void;
  }) {
  const confirm = useConfirmAction();
  useOverlayFocusRestore();
  useDraftNavigationGuard(dirty || pending);
  const notify = useRef(onFormStateChange);
  notify.current = onFormStateChange;
  useEffect(() => notify.current?.({ dirty, pending }), [dirty, pending]);
  useEffect(() => () => notify.current?.({ dirty: false, pending: false }), []);
  return (
    <Modal
      {...props}
      className={`golden-management-modal ${props.className ?? ''}`}
      open
      destroyOnHidden
      width={props.width ?? 'min(680px, calc(100vw - 24px))'}
      closable={!pending}
      keyboard={!pending}
      maskClosable={false}
      confirmLoading={pending}
      cancelButtonProps={{
        'aria-label':
          typeof props.cancelText === 'string' ? props.cancelText : '取消',
        disabled: pending,
        ...props.cancelButtonProps
      }}
      onCancel={() => {
        if (pending) return;
        if (!dirty) {
          onClose();
          return;
        }
        void confirm({
          title: '放弃未保存修改？',
          content: '关闭后将丢弃当前表单内容。',
          okText: '放弃修改',
          cancelText: '继续编辑'
        }).then((leave) => {
          if (leave) onClose();
        });
      }}
    />
  );
}
