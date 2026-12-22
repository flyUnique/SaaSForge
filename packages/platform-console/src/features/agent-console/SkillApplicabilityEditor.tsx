import { Select, Space, Typography } from 'antd';

import type { AgentAuthenticationMethod } from '../../entities/agent/types';
import type { IamManagedTenantType, IamPrincipalType } from '../../shared/api/iamApi';
import { enumOptions } from './agentEnumLabels';

export type SkillApplicability = {
  principalTypes?: IamPrincipalType[];
  authenticationMethods?: AgentAuthenticationMethod[];
  tenantTypes?: string[];
  requiredPermissions?: string[];
};

const principalLabels: Record<IamPrincipalType, string> = {
  SYS_USER: 'SYS_USER', CUSTOMER: 'CUSTOMER', GRANT: 'GRANT', ANONYMOUS: 'ANONYMOUS', SYSTEM: 'SYSTEM'
};
const authenticationLabels: Record<AgentAuthenticationMethod, string> = { BEARER: 'BEARER', API_KEY: 'API_KEY' };
const tenantLabels: Record<IamManagedTenantType, string> = {
  ADMIN: 'ADMIN', PLATFORM: 'PLATFORM', ORGANIZATION: 'ORGANIZATION'
};

export function SkillApplicabilityEditor({ value, onChange, disabled = false }: {
  value: SkillApplicability;
  onChange: (value: SkillApplicability) => void;
  disabled?: boolean;
}) {
  function update<K extends keyof SkillApplicability>(key: K, selected: NonNullable<SkillApplicability[K]>) {
    const next = { ...value };
    const normalized = [...new Set(selected.map((entry) => entry.trim()).filter(Boolean))];
    if (normalized.length) next[key] = normalized as SkillApplicability[K];
    else delete next[key];
    onChange(next);
  }

  return <Space direction="vertical" size={12} style={{ width: '100%' }}>
    <Typography.Text strong>适用范围</Typography.Text>
    <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
      留空表示适用于全部已授权调用。不同条件必须同时满足；主体类型、认证方式和租户类型中匹配任一值即可，必需权限必须全部具备。条件由服务端根据可信调用身份判断，不授予额外权限。
    </Typography.Paragraph>
    <div>
      <Typography.Text>主体类型</Typography.Text>
      <Select aria-label="主体类型" mode="multiple" style={{ width: '100%' }} placeholder="不限制主体类型" disabled={disabled}
        options={enumOptions(principalLabels)} value={value.principalTypes ?? []} onChange={(selected) => update('principalTypes', selected)} />
    </div>
    <div>
      <Typography.Text>认证方式</Typography.Text>
      <Select aria-label="认证方式" mode="multiple" style={{ width: '100%' }} placeholder="不限制认证方式" disabled={disabled}
        options={enumOptions(authenticationLabels)} value={value.authenticationMethods ?? []} onChange={(selected) => update('authenticationMethods', selected)} />
    </div>
    <div>
      <Typography.Text>租户类型</Typography.Text>
      <Select aria-label="租户类型" mode="tags" style={{ width: '100%' }} placeholder="选择或输入类型，按回车添加" disabled={disabled}
        options={enumOptions(tenantLabels)} value={value.tenantTypes ?? []} onChange={(selected) => update('tenantTypes', selected)} />
    </div>
    <div>
      <Typography.Text>必需权限</Typography.Text>
      <Select aria-label="必需权限" mode="tags" style={{ width: '100%' }} placeholder="输入权限编码，按回车添加（全部满足）" disabled={disabled}
        value={value.requiredPermissions ?? []} onChange={(selected) => update('requiredPermissions', selected)} />
    </div>
  </Space>;
}
