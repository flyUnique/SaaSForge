import { Typography } from 'antd';
import type { ReactNode } from 'react';

import type { HttpEndpointProfile } from '../../entities/http-profile/types';
import { getHttpEndpointProfile, listHttpEndpointProfiles } from '../../shared/api/httpProfileApi';
import { PagedResourceSelect, type ResourceOptionQuery } from '../../shared/ui/PagedResourceSelect';
import { ResourceSelectField, type ResourceFieldProps } from '../../shared/ui/ResourceSelectField';
import { useHttpProfileAccess } from './useHttpProfileAccess';

type Props = ResourceFieldProps & {
  disabled?: boolean;
  renderSummary?: (profile?: HttpEndpointProfile) => ReactNode;
};

function activeProfiles(query: ResourceOptionQuery, signal: AbortSignal) {
  return listHttpEndpointProfiles({ ...query, status: 'ACTIVE' }, signal);
}

export function HttpProfileSelect({ value, onChange, disabled, renderSummary, ...field }: Props) {
  const { canRead, identity } = useHttpProfileAccess();
  const ariaLabel = field.id ? undefined : 'HTTP Profile';
  return <ResourceSelectField {...field} aria-label={ariaLabel} value={value} disabled={disabled}
    unavailable={canRead ? undefined : '无权限读取 HTTP 端点'} placeholder="请选择 HTTP 端点">
    <PagedResourceSelect {...field} key={identity} value={value} onChange={onChange} aria-label={ariaLabel}
      resourceName="端点" placeholder="按端点名称或编码搜索" list={activeProfiles} detail={getHttpEndpointProfile}
      label={profile => `${profile.profileName} · ${profile.profileCode}${profile.enabled ? '' : '（已停用）'}`}
      disabledOption={profile => !profile.enabled} renderSummary={renderSummary}
      renderOption={profile => <div style={{ whiteSpace: 'normal', overflowWrap: 'anywhere' }}>
        <div>{profile.profileName}{profile.enabled ? '' : '（已停用）'}</div>
        <Typography.Text type="secondary">{profile.profileCode}</Typography.Text>
      </div>} />
  </ResourceSelectField>;
}
