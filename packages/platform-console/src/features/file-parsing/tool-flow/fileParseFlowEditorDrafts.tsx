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
/** Incomplete JSON/name rows survive node selection; they never enter the logical wire model. */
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
export function useFlowNameDrafts(label: string) {
  const store = useContext(FlowEditorDraftContext),
    [local, setLocal] = useState<Record<string, string | undefined>>({});
  const prefix = `${store?.owner ?? ''}:${label}:`;
  return {
    get: (name: string) =>
      store ? store.names[`${prefix}${name}`] : local[name],
    set: (name: string, value: string | undefined) => {
      if (store) store.setName(`${prefix}${name}`, value);
      else setLocal((current) => ({ ...current, [name]: value }));
    }
  };
}

/** Explicit deletion drops only that binding's unfinished rows, including nested EVAL inputs. */
export function useFlowBindingDraftRemoval() {
  const store = useContext(FlowEditorDraftContext);
  return (label: string) => {
    if (!store) return;
    const prefix = `${store.owner}:${label}`;
    const belongs = (key: string) =>
      key.startsWith(`${prefix}:`) || key.startsWith(`${prefix} `);
    Object.keys(store.json)
      .filter(belongs)
      .forEach((key) => store.setJson(key, undefined));
    Object.keys(store.names)
      .filter(belongs)
      .forEach((key) => store.setName(key, undefined));
  };
}
