import type { WorkflowDesignerDocument } from './workflowDesignerModel';
import type { WorkflowFieldDraft } from './WorkflowParameterEditor';

/** Only restore drafts belonging to nodes/edges in this scoped document. */
export function restoreWorkflowFieldDrafts(document: WorkflowDesignerDocument, value: unknown): Record<string, Record<string, WorkflowFieldDraft>> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return {};
  const owners = new Set([...document.nodes.map(node => node.nodeKey), ...document.edges.map(edge => `@edge/${edge.edgeKey}`)]);
  return Object.fromEntries(Object.entries(value).filter(([owner, fields]) => owners.has(owner)
    && fields && typeof fields === 'object' && !Array.isArray(fields)).map(([owner, fields]) => [owner,
      Object.fromEntries(Object.entries(fields).filter((entry): entry is [string, WorkflowFieldDraft] => { const draft = entry[1]; return !!draft && typeof draft === 'object'
        && typeof (draft as WorkflowFieldDraft).raw === 'string' && typeof (draft as WorkflowFieldDraft).error === 'string'; }))
    ]));
}

export function newWorkflowEditorId() {
  return globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

export type WorkflowDraftSnapshot = {
  storageKey: string;
  revision: number;
  originalPayload?: string;
  document: WorkflowDesignerDocument;
  fieldDrafts: Record<string, Record<string, WorkflowFieldDraft>>;
  savedAt: number;
  authoringDigest?: string;
  revisionDigest?: string;
};

export function readWorkflowSnapshots(storage: Storage, scope: string, target: WorkflowDesignerDocument): WorkflowDraftSnapshot[] {
  const keys: string[] = [scope];
  for (let index = 0; index < storage.length; index++) {
    const key = storage.key(index);
    if (key?.startsWith(scope + ':editor:')) keys.push(key);
  }
  return keys.flatMap(storageKey => {
    const raw = storage.getItem(storageKey);
    if (!raw) return [];
    let snapshot;
    try { snapshot = JSON.parse(raw); } catch { return []; }
    // Older browser backups used the scope key. Read in place until the user restores or discards one.
    const original = storageKey === scope;
    if (!original && (!Number.isSafeInteger(snapshot?.revision) || snapshot.revision <= 0)) return [];
    const document = snapshot?.document;
    if (!document || document.metadataScope !== target.metadataScope || document.flowCode !== target.flowCode
      || document.version !== target.version || document.flowMode !== target.flowMode
      || !Array.isArray(document.nodes) || !Array.isArray(document.edges) || typeof document.flowName !== 'string'
      || !document.nodes.every((node: WorkflowDesignerDocument['nodes'][number]) => typeof node?.nodeKey === 'string')
      || !document.edges.every((edge: WorkflowDesignerDocument['edges'][number]) => typeof edge?.edgeKey === 'string')
      || !Number.isFinite(snapshot.savedAt) || snapshot.savedAt > Date.now()
      || Date.now() - snapshot.savedAt >= 7 * 24 * 60 * 60 * 1000) return [];
    return [{
      storageKey,
      revision: original ? 0 : snapshot.revision,
      originalPayload: original ? raw : undefined,
      document,
      fieldDrafts: restoreWorkflowFieldDrafts(document, snapshot.fieldDrafts),
      savedAt: snapshot.savedAt,
      authoringDigest: snapshot.authoringDigest,
      revisionDigest: snapshot.revisionDigest
    }];
  }).sort((left, right) => right.savedAt - left.savedAt);
}

/** Never remove a revision written after the one the user reviewed. */
export function removeWorkflowSnapshot(storage: Storage, storageKey: string, revision: number, originalPayload?: string) {
  const raw = storage.getItem(storageKey);
  if (!raw) return true;
  if (originalPayload !== undefined ? raw !== originalPayload : JSON.parse(raw)?.revision !== revision) return false;
  storage.removeItem(storageKey);
  return true;
}
