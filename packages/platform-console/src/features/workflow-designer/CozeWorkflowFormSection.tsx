import { createContext, useId, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';

export const CozeWorkflowFormSections = createContext(false);

export function CozeWorkflowFormSection({ title, description, fieldPath, defaultExpand, children }: {
  title: string;
  description?: string;
  fieldPath?: string;
  defaultExpand: boolean;
  children: ReactNode;
}) {
  const section = useRef<HTMLDivElement>(null);
  const id = useId();
  const [content, setContent] = useState<HTMLElement | null>(null);

  useLayoutEffect(() => {
    const element = section.current!;
    const frame = element.ownerDocument.defaultView!;
    const slot = element.closest('#saasforge-workflow-properties')!;
    slot.dispatchEvent(new frame.CustomEvent('saasforge:property-section', {
      detail: { element, id, title, description, defaultExpand, setContent }
    }));
    return () => {
      slot.dispatchEvent(new frame.CustomEvent('saasforge:property-section-closed', { detail: element }));
    };
  }, [id, title, description, defaultExpand]);

  return (
    <div ref={section} data-saasforge-property-section data-workflow-field={fieldPath}>
      {content ? createPortal(<div className="coze-workflow-form-section__body">{children}</div>, content) : null}
    </div>
  );
}
