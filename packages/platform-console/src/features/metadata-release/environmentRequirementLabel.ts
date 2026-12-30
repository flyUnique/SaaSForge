import type { EnvironmentDependencyView } from '../../shared/api/metadataReleaseApi';

const kindLabels: Readonly<Record<string, string>> = {
  TENANT: '目标租户', MODEL_PROFILE: '模型档案', CODE_EXECUTOR: '本地执行器', SANDBOX_PROVIDER: '沙箱供应商',
  SANDBOX_ROUTE: '沙箱执行路由', MCP_TOOL: 'MCP 工具', MCP_RESOURCE: 'MCP 资源', MCP_RESOURCE_TEMPLATE: 'MCP 资源模板',
  MCP_PROMPT: 'MCP 提示词', MESSAGE_PROVIDER: '消息供应商', BUSINESS_REFERENCE: '业务引用', PERMISSION: '权限',
  DATA_SCOPE: '数据范围', SIGNING_ENTITY: '签署主体', SIGNING_SIGNER: '签署人', SIGNING_SEAL: '印章',
  AGENT_RELEASE: 'Agent 发布版本', AGENT_CAPABILITY: 'Agent 能力'
};
const messageChannels: Readonly<Record<string, string>> = {
  inbox: '站内信', email: '邮件', sms: '短信', dingtalk: '钉钉', http_callback: 'HTTP 回调'
};

function displayName({ logicalKey, kind }: EnvironmentDependencyView) {
  const match = /^(.*)[.:][0-9a-f]{64}$/.exec(logicalKey);
  if (!match) return logicalKey;
  const channel = /^message-provider\.(inbox|email|sms|dingtalk|http_callback)$/.exec(match[1]);
  if (kind === 'MESSAGE_PROVIDER' && channel) return messageChannels[channel[1]] + '通道';
  const permission = /^agent\.(capability|skill)\.permission\.(\d+)$/.exec(match[1]);
  if (permission) return (permission[1] === 'skill' ? 'Skill 权限 ' : '能力权限 ') + (Number(permission[2]) + 1);
  return kindLabels[kind] ?? match[1];
}

// A bundle and its installation share the same slot identifiers. Keep human names distinct
// when several artifacts require the same kind of target. The original key is used for all writes.
export function requirementNames(requirements: EnvironmentDependencyView[]) {
  const names = new Map<string, string>();
  const groups = new Map<string, Set<string>>();
  for (const requirement of requirements) {
    const name = displayName(requirement);
    const keys = groups.get(name) ?? new Set<string>();
    keys.add(requirement.logicalKey);
    groups.set(name, keys);
  }
  groups.forEach((keys, name) => {
    [...keys].sort().forEach((key, index) => names.set(key, keys.size > 1 ? `${name} · ${index + 1}` : name));
  });
  return (key: string) => names.get(key) ?? key;
}
