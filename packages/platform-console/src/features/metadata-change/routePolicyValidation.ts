import type { RouteCondition, RoutePolicyInput } from '../../entities/metadata-change/routingTypes';
import { internalId } from '../../shared/api/strictValues';

export type RouteFieldIssue = { field: string; message: string; condition?: RouteCondition };

function missingValue(condition: RouteCondition | null): RouteFieldIssue | undefined {
  if (!condition) return;
  if (condition.kind === 'PREDICATE') {
    if (!condition.values.length || condition.values.some(value => !value.trim())) {
      return { field: '匹配值', message: '请选择匹配值', condition };
    }
    return;
  }
  if (!condition.children.length) return { field: '添加子条件', message: '请添加子条件', condition };
  for (const child of condition.children) {
    const missing = missingValue(child);
    if (missing) return missing;
  }
}

export function positiveLong(value: string) {
  try {
    internalId(value);
    return true;
  } catch {
    return false;
  }
}

export function routePolicyIssue(draft: RoutePolicyInput, fullAudience = false): RouteFieldIssue | undefined {
  const { stableVersion, salt, health } = draft;
  if (stableVersion && !positiveLong(stableVersion.version)) {
    return { field: '稳定版本', message: '稳定版本必须为正整数，未设置基线时请留空' };
  }
  if (!salt.trim() || salt.trim() !== salt || salt.length > 128) {
    return { field: '分桶标识', message: '分桶标识须为 1 到 128 个字符，首尾不能有空格' };
  }
  // The full-audience endpoint replaces the custom rules with its own frozen audience.
  if (!fullAudience) {
    const missingExclusion = missingValue(draft.excluded);
    if (missingExclusion) return missingExclusion;
    for (const [index, rule] of draft.rules.entries()) {
      const missingRuleValue = missingValue(rule.condition);
      if (missingRuleValue) return missingRuleValue;
      const references = new Set<string>();
      let total = 0;
      for (const [position, candidate] of rule.candidates.entries()) {
        const { reference, basisPoints } = candidate;
        const version = `规则 ${index + 1} 目标版本 ${position + 1}`;
        const percentage = `规则 ${index + 1} 分流比例 ${position + 1}`;
        if (!positiveLong(reference.version)) return { field: version, message: '目标版本必须为正整数' };
        const key = JSON.stringify(reference);
        if (references.has(key)) return { field: version, message: '候选版本重复，请修改或移除' };
        references.add(key);
        if (!Number.isInteger(basisPoints) || basisPoints < 0 || basisPoints > 10000) {
          return { field: percentage, message: '分流比例必须在 0% 到 100% 之间，最多保留两位小数' };
        }
        total += basisPoints;
        if (total > 10000) return { field: percentage, message: '候选比例超过100%，请调整分配' };
      }
    }
  }
  if (!health) return;
  const { windowSeconds, minimumSamples, maximumFailureBasisPoints } = health;
  if (!Number.isInteger(windowSeconds) || windowSeconds < 1 || windowSeconds > 86400) {
    return { field: '观察秒数', message: '观察秒数必须为 1 到 86400 的整数' };
  }
  if (!positiveLong(minimumSamples)) {
    return { field: '最少样本', message: '最少样本必须为正整数，最大为 9223372036854775807' };
  }
  if (!Number.isInteger(maximumFailureBasisPoints) || maximumFailureBasisPoints < 0 || maximumFailureBasisPoints > 10000) {
    return { field: '失败阈值', message: '失败阈值必须为 0 到 10000 的整数' };
  }
}
