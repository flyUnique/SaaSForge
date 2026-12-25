import type { FormInstance } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useConfirmAction } from '../design/useFeedback';
import { useSubmissionLock } from './useSubmissionLock';

/** Opt-in lifecycle for one editor; callers retain validation, permissions and the write contract. */
export function useEditorInteraction({ open, identity, busy = false, isDirty, onClose }: {
  open: boolean;
  identity?: unknown;
  busy?: boolean;
  isDirty?: () => boolean;
  onClose: () => void;
}) {
  const confirm = useConfirmAction();
  const lock = useSubmissionLock();
  const generation = useRef(0);
  const pending = busy || lock.pending;
  const [invalidField, setInvalidField] = useState<{
    form: FormInstance;
    name: Parameters<FormInstance['scrollToField']>[0];
    token: number;
  }>();
  const touched = useRef(false);
  const [touchedState, setTouchedState] = useState(false);
  const markDirty = useCallback(() => { touched.current = true; setTouchedState(true); }, []);
  const [error, setError] = useState<string>();
  useEffect(() => { generation.current += 1; touched.current = false; setTouchedState(false); setError(undefined); return () => { generation.current += 1; }; }, [open, identity]);
  useEffect(() => {
    // The input is disabled while submission is pending. Focus after React has enabled it again.
    if (!invalidField || pending) return;
    setInvalidField(undefined);
    if (open && invalidField.token === generation.current) {
      invalidField.form.scrollToField(invalidField.name, { focus: true, block: 'center' });
    }
  }, [invalidField, open, pending]);
  const markClean = useCallback(() => { touched.current = false; setTouchedState(false); }, []);
  async function discard(action: () => void) {
    if (busy || lock.isLocked()) return;
    const token = generation.current;
    if ((touched.current || isDirty?.()) && !await confirm({ title: '放弃未保存的修改？', content: '关闭后本次未保存的输入将丢失。', okText: '放弃修改', cancelText: '继续编辑', danger: true })) return;
    if (token === generation.current && !lock.isLocked()) action();
  }
  function close() { return discard(onClose); }
  function reportFieldError(form: FormInstance, name: Parameters<FormInstance['scrollToField']>[0], message: string) {
    form.setFields([{ name, errors: [message] }]);
    setInvalidField({ form, name, token: generation.current });
  }
  function submit(action: (isCurrent: () => boolean) => Promise<void>, form?: FormInstance) {
    if (busy) return Promise.resolve();
    const token = generation.current;
    return lock.run(async () => {
      setError(undefined);
      try { await action(() => token === generation.current); }
      catch (failure) {
        if (token !== generation.current) return;
        if (form && failure && typeof failure === 'object' && 'errorFields' in failure) {
          const { errorFields, outOfDate } = failure as {
            errorFields?: Array<{ name: (string | number)[] }>;
            outOfDate?: boolean;
          };
          const name = errorFields?.[0]?.name;
          if (name && !outOfDate) setInvalidField({ form, name, token });
          return;
        }
        setError('保存失败，输入已保留，请检查后重试。');
      }
    });
  }
  return { dirty: open && (touchedState || Boolean(isDirty?.())), markDirty, markClean, discard, pending, isLocked: lock.isLocked, close, submit, error, setError, reportFieldError };
}
