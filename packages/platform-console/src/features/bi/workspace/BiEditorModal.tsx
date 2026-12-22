import { Modal } from 'antd';
import type { ModalProps } from 'antd';
import { createContext, useRef, useState } from 'react';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';

export const BiEditorActivity = createContext<((state: { dirty: boolean; busy: boolean }) => void) | undefined>(undefined);

/** AntD owns the dialog; existing editor interaction owns pending and dirty dismissal. */
export function BiEditorModal(props: ModalProps) {
  const [activity, setActivity] = useState({ dirty: false, busy: false });
  const event = useRef<Parameters<NonNullable<ModalProps['onCancel']>>[0]>();
  const interaction = useEditorInteraction({ open: Boolean(props.open), busy: activity.busy,
    isDirty: () => activity.dirty, onClose: () => { if (event.current) props.onCancel?.(event.current); } });
  return <BiEditorActivity.Provider value={setActivity}><Modal {...props}
    closable={activity.busy ? false : props.closable}
    maskClosable={activity.busy ? false : props.maskClosable}
    keyboard={activity.busy ? false : props.keyboard}
    onCancel={next => { event.current = next; void interaction.close(); }}
  /></BiEditorActivity.Provider>;
}
