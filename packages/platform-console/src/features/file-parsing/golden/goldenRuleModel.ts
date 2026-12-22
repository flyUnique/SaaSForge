import type { FileParseDebugFrozenTarget, FileParseDiagnosticEntry } from '../../../entities/file-parsing/debugTypes';
import type { FileParseProfileVersion } from '../../../entities/file-parsing/types';
import { canonicalJsonValue } from '../../../shared/utils/canonicalJsonValue';
import { definitionFormValueFromVersion } from '../profile-editor/fileParseProfileEditorOptions';

export type SimpleLayoutBinding = { stageIndex: number; layoutPath: Array<string | number>; fieldIndex: number; rule: Record<string, unknown>; canonical: string };
export type SimpleLayoutPatch = { anchorText: string; direction: string; scope?: { rectangle: { x: number; y: number; width: number; height: number } } | null };
export function matchesFrozenVersion(version: FileParseProfileVersion, target: FileParseDebugFrozenTarget): boolean {
  return version.profileId === target.profileId && version.profileVersionId === target.versionId && version.rowVersionNo === target.rowVersion && version.contentHash === target.contentHash;
}
const object = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null && !Array.isArray(value);
const directions = ['RIGHT', 'BELOW', 'LEFT', 'ABOVE', 'SELF'];
export async function findSimpleLayoutRule(version: FileParseProfileVersion, entry: FileParseDiagnosticEntry): Promise<SimpleLayoutBinding | null> {
  const match = /^\/fields\/(0|[1-9]\d*)$/.exec(entry.rulePath);
  if (!match) return null;
  const fieldIndex = Number(match[1]);
  const candidates: SimpleLayoutBinding[] = [];
  const direct = (value: unknown, stageIndex: number) => {
    if (object(value) && object(value.layoutRules) && value.layoutRules.version === 'v2' && Array.isArray(value.layoutRules.fields)) {
      const rule = value.layoutRules.fields[fieldIndex];
      if (object(rule) && rule.target === entry.target) candidates.push({ stageIndex, layoutPath: ['layoutRules'], fieldIndex, rule, canonical: canonicalJsonValue(rule) });
    }
  };
  version.stageConfig.forEach((stage, index) => {
    // Only this native processor owns a direct layoutRules parameter. Routed/compensating layouts require the complete editor.
    if (!stage.skipped && stage.stageCode === 'EXTRACT' && stage.processorCode === 'document.layout-extract' && stage.processorVersion === '2') direct(stage.safeParameters, index);
  });
  const matches: SimpleLayoutBinding[] = [];
  for (const binding of candidates) {
    const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(binding.canonical));
    const hash = Array.from(new Uint8Array(bytes), byte => byte.toString(16).padStart(2, '0')).join('');
    if (hash === entry.ruleDigest) matches.push(binding);
  }
  if (matches.length !== 1) return null;
  const binding = matches[0], anchor = binding.rule.anchor, scope = binding.rule.scope, value = binding.rule.value;
  if (!object(anchor) || typeof anchor.text !== 'string' || anchor.fragments !== undefined || !directions.includes(String(binding.rule.direction ?? 'RIGHT'))
    || (scope !== undefined && (!object(scope) || !object(scope.rectangle) || scope.anchor !== undefined))
    || (object(value) && value.selection !== undefined && value.selection !== 'WHOLE')) return null;
  return binding;
}
export function patchSimpleLayoutRule(version: FileParseProfileVersion, binding: SimpleLayoutBinding, patch: SimpleLayoutPatch) {
  if (!patch.anchorText.trim() || !directions.includes(patch.direction)) throw new Error('请填写锚点并选择合法方向');
  const definition = definitionFormValueFromVersion(version);
  const parameters = structuredClone(definition.stageConfig[binding.stageIndex].safeParameters);
  let parent: unknown = parameters;
  for (const segment of binding.layoutPath) parent = (parent as Record<string | number, unknown>)[segment];
  if (!object(parent) || !Array.isArray(parent.fields) || !object(parent.fields[binding.fieldIndex]) || canonicalJsonValue(parent.fields[binding.fieldIndex]) !== binding.canonical) throw new Error('规则已变化，请重新读取后编辑');
  const original = parent.fields[binding.fieldIndex] as Record<string, unknown>;
  const next = { ...original, anchor: { ...(original.anchor as Record<string, unknown>), text: patch.anchorText }, direction: patch.direction };
  if (patch.scope === null) delete (next as Record<string, unknown>).scope;
  else if (patch.scope) {
    const { x, y, width, height } = patch.scope.rectangle;
    if (![x, y, width, height].every(Number.isFinite) || x < 0 || y < 0 || width <= 0 || height <= 0 || x + width > 1 || y + height > 1) throw new Error('搜索范围必须在当前输入图的 0–1 坐标内');
    (next as Record<string, unknown>).scope = { ...(object(original.scope) ? original.scope : {}), rectangle: { ...patch.scope.rectangle } };
  }
  parent.fields[binding.fieldIndex] = next;
  definition.stageConfig[binding.stageIndex] = { ...definition.stageConfig[binding.stageIndex], safeParameters: parameters };
  return definition;
}
