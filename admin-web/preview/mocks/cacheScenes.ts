import type { CachePolicy, CacheScene } from '../../../packages/platform-console/src/entities/cache/types';
import { MockFailure } from './runtime';

// NativeMetadataContentDefinition registrations. Only two scenes override the derived code.
const content: [string, string, string?][] = [
  ['AGENT_CAPABILITY', '能力版本正文'],
  ['AGENT_POLICY', 'Agent 策略正文'],
  ['AGENT_RELEASE', 'Agent 发布正文'],
  ['AGENT_SKILL_RELEASE', 'Skill 发布正文'],
  ['AI_PROMPT', 'AI 提示词正文', 'ai-prompt-content'],
  ['BI_CHART', 'BI 图表定义'],
  ['BI_DASHBOARD', 'BI 仪表盘定义'],
  ['BI_DATASET_VERSION', 'BI 数据集定义'],
  ['BI_DIMENSION', 'BI 维度定义'],
  ['BI_METRIC_VERSION', 'BI 指标定义'],
  ['CONTRACT_TEMPLATE', '合同模板定义正文'],
  ['DOCUMENT_TEMPLATE', '文档模板与映射发布正文'],
  ['EXCHANGE_DATA_SOURCE', '数据源版本非凭据定义'],
  ['EXCHANGE_QUERY_VERSION', '查询版本定义'],
  ['EXCHANGE_TEMPLATE', '交换模板版本定义'],
  ['FILE_PARSE_PROFILE', '文件解析配置正文'],
  ['IAM_INITIALIZATION_TEMPLATE', 'IAM 初始化发布定义正文'],
  ['MESSAGE_EVENT_RULE', '消息事件规则正文'],
  ['MESSAGE_TEMPLATE', '消息模板正文', 'message-template-content'],
  ['MESSAGING_BINDING', '消息发送目标修订'],
  ['MESSAGING_CONNECTION', '消息集群连接脱敏修订'],
  ['MESSAGING_SUBSCRIPTION', '消息消费订阅修订'],
  ['REPORT_VERSION', '报表版本正文'],
  ['SANDBOX_PROFILE', '沙箱配置正文'],
  ['SANDBOX_PROVIDER_ROUTE', '沙箱提供方路由正文'],
  ['SANDBOX_TEMPLATE', '沙箱模板正文'],
  ['WORKFLOW_TEMPLATE', '工作流模板正文']
];

function scene(code: string, displayName: string, resourceType: string | null): CacheScene {
  const maximumEntries = 10000;
  const maximumWeightBytes = '16777216';
  return {
    code,
    displayName,
    resourceType,
    exactReadOnlyContent: true,
    allowedModes: ['OFF', 'LOCAL', 'REDIS', 'TIERED'],
    maximumTtlSeconds: 300,
    maximumEntries,
    maximumWeightBytes,
    maximumEntryBytes: resourceType ? 1048576 : 524288,
    allowNegative: false,
    redisAvailable: true,
    defaultPolicy: {
      mode: 'LOCAL',
      localTtlSeconds: 60,
      redisTtlSeconds: 300,
      negativeTtlSeconds: 0,
      maximumEntries,
      maximumWeightBytes,
      maximumEntryBytes: 524288,
      allowSourceFallback: true
    }
  };
}

export const cacheScenes = [
  ...content.map(([type, name, code]) =>
    scene(code ?? 'metadata-' + type.toLowerCase().replace(/_/g, '-') + '-content', name, type)
  ),
  scene('metadata-version-content', '元数据历史正文', null)
].sort((a, b) => a.code.localeCompare(b.code));

export function validateCachePolicy(scene: CacheScene, policy: CachePolicy) {
  const within = (value: number, max: number, min = 1) => Number.isInteger(value) && value >= min && value <= max;
  if (
    !scene.allowedModes.includes(policy.mode) ||
    (!scene.redisAvailable && (policy.mode === 'REDIS' || policy.mode === 'TIERED')) ||
    !within(policy.localTtlSeconds, scene.maximumTtlSeconds) ||
    !within(policy.redisTtlSeconds, scene.maximumTtlSeconds) ||
    !within(policy.negativeTtlSeconds, scene.allowNegative ? scene.maximumTtlSeconds : 0, 0) ||
    !within(policy.maximumEntries, scene.maximumEntries) ||
    !within(policy.maximumEntryBytes, scene.maximumEntryBytes) ||
    typeof policy.maximumWeightBytes !== 'string' ||
    !/^[1-9]\d*$/.test(policy.maximumWeightBytes) ||
    BigInt(policy.maximumWeightBytes) > BigInt(scene.maximumWeightBytes) ||
    typeof policy.allowSourceFallback !== 'boolean'
  )
    throw new MockFailure('策略超出缓存场景允许范围');
  if (BigInt(policy.maximumEntryBytes) > BigInt(policy.maximumWeightBytes))
    throw new MockFailure('单条上限不能超过本地容量');
}
