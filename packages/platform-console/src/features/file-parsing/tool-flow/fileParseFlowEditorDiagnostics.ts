import type { FileParseFlowDefinition } from '../../../entities/file-parsing/toolFlowTypes';
import type { JsonEntry } from '../../../shared/ui/JsonEditor/jsonObjectEditorModel';
import {
  flowEditorRows,
  flowEditorBranchOwners,
  validateFlowModel,
  type FlowEditorKeys
} from './fileParseToolFlowModel';
export type FlowEditorProblem = { key: string; message: string; field?: 'id' };
export function fileParseFlowEditorProblems(
  draft: FileParseFlowDefinition,
  keys: FlowEditorKeys,
  invalid: Record<string, boolean>,
  jsonDrafts: Record<string, JsonEntry | undefined>,
  nameDrafts: Record<string, string | undefined>,
  owner: string
): FlowEditorProblem[] {
  const rows = flowEditorRows(draft, keys);
  const result: FlowEditorProblem[] = [],
    used = new Set<string>();
  for (const item of rows) {
    if (!/^[a-z][a-z0-9._-]{0,63}$/.test(item.node.id))
      result.push({
        key: item.key,
        field: 'id',
        message:
          '节点 ID 需以小写字母开头，使用字母、数字、点、下划线或横线，最多 64 位'
      });
    else if (used.has(item.node.id))
      result.push({ key: item.key, field: 'id', message: `节点 ID 重复：${item.node.id}` });
    used.add(item.node.id);
    if (
      item.node.type === 'SWITCH' ||
      item.node.type === 'PARALLEL' ||
      item.node.type === 'FALLBACK'
    ) {
      const branches =
        item.node.type === 'SWITCH'
          ? [...item.node.cases, item.node.default]
          : item.node.type === 'PARALLEL'
            ? item.node.branches
            : item.node.attempts;
      if (
        !branches.length ||
        branches.some(
          (branch) => !/^[a-z][a-z0-9._-]{0,63}$/.test(branch.code)
        ) ||
        new Set(branches.map((branch) => branch.code)).size !== branches.length
      )
        result.push({
          key: item.key,
          message: '分支代码需合法且互不重复，并行与备用需要至少一个分支'
        });
    }
  }
  const unfinished = new Set(
    [
      ...Object.keys(invalid).filter((key) => invalid[key]),
      ...Object.keys(jsonDrafts).filter((key) => jsonDrafts[key]),
      ...Object.keys(nameDrafts).filter((key) => nameDrafts[key] !== undefined)
    ].map((key) => key.split(':')[0]!)
  );
  const branchOwners = flowEditorBranchOwners(draft, keys);
  unfinished.forEach((draftKey) => {
    const key = branchOwners.get(draftKey) ?? draftKey;
    if (rows.some((item) => item.key === key))
      result.push({
        key,
        message: '存在未完成的输入、参数或不支持的表达式类型'
      });
  });
  if (!result.length) {
    try {
      validateFlowModel(draft);
    } catch (failure) {
      result.push({
        key: owner,
        message: failure instanceof Error ? failure.message : 'Flow 结构未完成'
      });
    }
  }
  return result;
}
