import { useLayoutEffect, useRef, useState } from 'react';
import type { DraftInputErrors } from '../../entities/agent-studio/validation';

export function useDraftInputFocus() {
  const editor = useRef<HTMLDivElement>(null);
  const [activeKey, setActiveKey] = useState('model');
  const [requested, setRequested] = useState(false);

  function showFirstError(errors: DraftInputErrors, schemaError?: string) {
    if (!errors.instruction && !errors.prologue && !errors.questions) {
      setActiveKey(errors.temperature || errors.maxOutputTokens || schemaError ? 'model' : 'limits');
    }
    setRequested(true);
  }

  useLayoutEffect(() => {
    if (!requested) return;
    // rc-tabs makes the selected pane visible after its motion state is committed.
    const trigger = document.activeElement;
    const frame = requestAnimationFrame(() => {
      setRequested(false);
      if (document.activeElement !== trigger && document.activeElement !== document.body) return;
      const invalid = editor.current?.querySelector<HTMLElement>(
        '.agent-studio-persona [aria-invalid="true"], .agent-studio-orchestration [role="tabpanel"][aria-hidden="false"] [aria-invalid="true"]'
      );
      invalid?.focus({ preventScroll: true });
      invalid?.scrollIntoView?.({ block: 'center', inline: 'nearest' });
    });
    return () => cancelAnimationFrame(frame);
  }, [requested]);

  return { editor, activeKey, setActiveKey, showFirstError };
}
