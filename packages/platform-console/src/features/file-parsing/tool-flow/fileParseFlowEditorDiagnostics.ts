import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import { isNonNegativeInt32 } from '../../../shared/utils/int32';
import { flowNodeLimits, validFlowConfidence } from '../../../shared/api/fileParsingToolFlowContract';
import type { FileParseFlowDefinition, FileParseFlowNode } from '../../../entities/file-parsing/toolFlowTypes';
import type { JsonEntry } from '../../../shared/ui/JsonEditor/jsonObjectEditorModel';
import {
  findFlowTool,
  flowAttemptLimit,
  flowEditorRows,
  flowEditorBranchOwners,
  validateFlowModel,
  type FlowEditorKeys
} from './fileParseToolFlowModel';
type AcceptanceField = 'minimumFieldCount' | 'minimumTextLength' | 'minimumConfidence';
export function acceptanceField(index: number, field: AcceptanceField) {
  return `attempt-${index}-${field}` as const;
}

type NodeLimitField = keyof typeof flowNodeLimits;
type LimitField = NodeLimitField | ReturnType<typeof acceptanceField>;
export type FlowEditorProblem = { key: string; message: string; field?: 'id' | 'incomplete' | LimitField };

export function nodeLimitProblems(node: FileParseFlowNode, tools: FileParseToolOption[]) {
  const issues: Array<{ field: LimitField; message: string }> = [];
  function check(field: NodeLimitField, label: string, value: number, maximum: number = flowNodeLimits[field]) {
    if (!Number.isInteger(value) || value < 1 || value > maximum) {
      const range = maximum === 1 ? '1' : `1 至 ${maximum} 的整数`;
      issues.push({ field, message: `${node.id} 的${label}必须为 ${range}` });
    }
  }
  if (node.type === 'TOOL') {
    check('maxAttempts', '最大尝试次数', node.retry.maxAttempts, flowAttemptLimit(findFlowTool(tools, node.tool)));
  } else if (node.type === 'FOREACH') {
    check('parallelism', '页并发上限', node.parallelism);
    if (node.maximumItems !== undefined) check('maximumItems', '集合项数上限', node.maximumItems);
  } else if (node.type === 'FALLBACK') {
    node.attempts.forEach(({ acceptance }, index) => {
      if (!acceptance) return;
      function reject(field: AcceptanceField, message: string) {
        issues.push({ field: acceptanceField(index, field), message: `${node.id} 的分支 ${index + 1} ${message}` });
      }
      const { minimumFieldCount, minimumTextLength, minimumConfidence } = acceptance;
      if (minimumFieldCount !== undefined && !isNonNegativeInt32(minimumFieldCount))
        reject('minimumFieldCount', '最少字段数必须为 0 至 2147483647 的整数');
      if (minimumTextLength !== undefined && !isNonNegativeInt32(minimumTextLength))
        reject('minimumTextLength', '最少文本长度必须为 0 至 2147483647 的整数');
      if (minimumConfidence !== undefined && !validFlowConfidence(minimumConfidence))
        reject('minimumConfidence', '最低置信度必须为 0 至 1 的数值');
    });
  }
  return issues;
}

export function fileParseFlowEditorProblems(
  draft: FileParseFlowDefinition,
  keys: FlowEditorKeys,
  invalid: Record<string, boolean>,
  jsonDrafts: Record<string, JsonEntry | undefined>,
  nameDrafts: Record<string, string | undefined>,
  owner: string,
  tools: FileParseToolOption[]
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
    for (const problem of nodeLimitProblems(item.node, tools)) result.push({ key: item.key, ...problem });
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
        field: 'incomplete',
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
