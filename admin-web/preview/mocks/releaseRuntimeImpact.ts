import type {
  ApplicationRuntimeImpact,
  ApplicationRuntimeValue
} from '../../../packages/platform-console/src/shared/api/metadataApplicationApi';
import { sandboxKind } from './sandboxReleases';

const enabledTypes = new Set([
  'AGENT_CAPABILITY',
  'AGENT_SKILL_RELEASE',
  'AGENT_RELEASE',
  'AGENT_POLICY',
  'AI_PROMPT',
  'WORKFLOW_TEMPLATE',
  'FILE_PARSE_PROFILE',
  'MESSAGE_EVENT_RULE'
]);
type Effect = ApplicationRuntimeImpact['effects'][number];

export function releaseRuntimeImpact(type: string, current?: string, proposed?: string): ApplicationRuntimeImpact {
  if (!current || !proposed) return { status: 'NOT_APPLICABLE', effects: [] };
  const effects: Effect[] = [];
  if (type === 'CACHE_POLICY') {
    const before = JSON.parse(current),
      after = JSON.parse(proposed);
    const policyValue = (kind: 'TEXT' | 'MILLISECONDS', value: unknown): ApplicationRuntimeValue => ({
      kind,
      value: String(value)
    });
    for (const [field, key] of [
      ['CACHE_MODE', 'mode'],
      ['CACHE_LOCAL_TTL_MILLIS', 'localTtlMs'],
      ['CACHE_REDIS_TTL_MILLIS', 'redisTtlMs'],
      ['CACHE_NEGATIVE_TTL_MILLIS', 'negativeTtlMs']
    ] as const) {
      const kind = key === 'mode' ? 'TEXT' : 'MILLISECONDS';
      effects.push({ field, before: policyValue(kind, before[key]), proposed: policyValue(kind, after[key]) });
    }
  } else if (sandboxKind(type) || enabledTypes.has(type)) {
    const value = (state: string): ApplicationRuntimeValue => {
      const content = JSON.parse(state);
      // Workflow graphs and parsing profiles become executable on native publication.
      return {
        kind: 'BOOLEAN',
        value:
          type === 'WORKFLOW_TEMPLATE' || type === 'FILE_PARSE_PROFILE' ? (content.enabled ?? true) : content.enabled
      };
    };
    effects.push({ field: 'ENABLED', before: value(current), proposed: value(proposed) });
    if (type === 'AGENT_RELEASE')
      effects.push({ field: 'AGENT_ALIASES', before: { kind: 'UNAVAILABLE' }, proposed: { kind: 'UNCHANGED' } });
  }
  return { status: effects.length ? 'KNOWN' : 'NOT_APPLICABLE', effects };
}
