import { createContext, useContext, useState } from 'react';
import type { JsonEntry } from '../../../shared/ui/JsonEditor/jsonObjectEditorModel';
export type FlowEditorDraftStore = {
  owner: string;
  json: Record<string, JsonEntry | undefined>;
  names: Record<string, string | undefined>;
  setJson: (key: string, value: JsonEntry | undefined) => void;
  setName: (key: string, value: string | undefined) => void;
};
export const FlowEditorDraftContext = createContext<
  FlowEditorDraftStore | undefined
>(undefined);
/** Incomplete JSON fields, names and array positions survive node selection; they never enter the logical wire model. */
export function useFlowJsonDraft(label: string) {
  const store = useContext(FlowEditorDraftContext),
    [local, setLocal] = useState<JsonEntry>();
  const key = `${store?.owner ?? ''}:${label}`;
  return {
    draft: store ? store.json[key] : local,
    onDraftChange: (draft: JsonEntry | undefined) => {
      if (store) store.setJson(key, draft);
      else setLocal(draft);
    }
  };
}
export function useFlowTextDrafts(label: string) {
  const store = useContext(FlowEditorDraftContext),
    [local, setLocal] = useState<Record<string, string | undefined>>({});
  const prefix = `${store?.owner ?? ''}:${label}:`;
  return {
    clear: () => {
      if (!store) return setLocal({});
      for (const [key, value] of Object.entries(store.names)) {
        if (key.startsWith(prefix) && value !== undefined)
          store.setName(key, undefined);
      }
    },
    get: (name: string) =>
      store ? store.names[`${prefix}${name}`] : local[name],
    set: (name: string, value: string | undefined) => {
      if (store) store.setName(`${prefix}${name}`, value);
      else setLocal((current) => ({ ...current, [name]: value }));
    }
  };
}

/** Discard or move only this binding's unfinished fields, including nested EVAL inputs. */
export function useFlowBindingDraftChange() {
  const store = useContext(FlowEditorDraftContext);
  return (label: string, renameTo?: string) => {
    if (!store) return;
    const { owner } = store;
    const prefix = `${owner}:${label}`;
    const belongs = (key: string) =>
      key.startsWith(`${prefix}:`) || key.startsWith(`${prefix} `);
    function update<T>(
      fields: Record<string, T | undefined>,
      set: (key: string, value: T | undefined) => void
    ) {
      for (const [key, value] of Object.entries(fields)) {
        if (!belongs(key) || value === undefined) continue;
        set(key, undefined);
        if (renameTo)
          set(`${owner}:${renameTo}${key.slice(prefix.length)}`, value);
      }
    }
    update(store.json, store.setJson);
    update(store.names, store.setName);
  };
}
