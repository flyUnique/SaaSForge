import { createContext, useContext } from 'react';
import type { WorkflowFieldDraft } from './WorkflowParameterEditor';

type FieldDraftContext = {
  drafts?: Record<string, WorkflowFieldDraft>;
  onChange?: (field: string, draft: WorkflowFieldDraft | undefined) => void;
};

export const WorkflowFieldDraftContext = createContext<FieldDraftContext>({});

/** The page owns pending edits; changing or closing an inspector must not discard them. */
export function useWorkflowFieldDraft(field: string) {
  const context = useContext(WorkflowFieldDraftContext);
  return {
    draft: context.drafts?.[field],
    setDraft: (draft: WorkflowFieldDraft | undefined) => context.onChange?.(field, draft)
  };
}

export function useWorkflowDraftActions() {
  const context = useContext(WorkflowFieldDraftContext);
  function clear(prefix: string) {
    Object.keys(context.drafts ?? {}).filter(key => key === prefix || key.startsWith(`${prefix}.`) || key.startsWith(`${prefix}[`))
      .forEach(key => context.onChange?.(key, undefined));
  }
  function removeArrayItem(prefix: string, index: number) {
    const entries = Object.entries(context.drafts ?? {}).filter(([key]) => key.startsWith(`${prefix}[`));
    entries.forEach(([key]) => context.onChange?.(key, undefined));
    entries.forEach(([key, draft]) => {
      const tail = key.slice(prefix.length + 1);
      const close = tail.indexOf(']');
      const item = Number(tail.slice(0, close));
      if (Number.isSafeInteger(item) && item !== index)
        context.onChange?.(`${prefix}[${item > index ? item - 1 : item}]${tail.slice(close + 1)}`, draft);
    });
  }
  return { clear, removeArrayItem };
}
