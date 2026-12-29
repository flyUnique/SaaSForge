import { useCallback } from 'react';

import type { Credential, CredentialCloudVendor, CredentialKind, CredentialRecordScope } from '../../entities/credential/types';
import { isCredentialActive } from '../../entities/credential/expiry';
import { credentialKindsFor } from '../../entities/credential/types';
import { getCredential, listCredentials } from '../../shared/api/credentialApi';
import { PagedResourceSelect, type ResourceOptionQuery } from '../../shared/ui/PagedResourceSelect';
import { ResourceSelectField, type ResourceFieldProps } from '../../shared/ui/ResourceSelectField';
import { useCredentialSelectionAccess } from './useCredentialSelectionAccess';

type Props = ResourceFieldProps & {
  disabled?: boolean;
  kinds?: readonly CredentialKind[];
  cloudVendor?: CredentialCloudVendor;
  label?: string;
  scope?: CredentialRecordScope;
  required?: boolean;
  unavailableReason?: string;
  onItemChange?: (item?: Credential) => void;
};

export function CredentialSelect({
  value, onChange, disabled, kinds, cloudVendor, label = '通用凭据', scope = 'tenant', required, unavailableReason, onItemChange, ...field
}: Props) {
  const { canSelect, identity } = useCredentialSelectionAccess(scope);
  const kind = cloudVendor ? 'CLOUD_ACCESS_KEY' : kinds?.length === 1 ? kinds[0] : undefined;
  const list = useCallback((query: ResourceOptionQuery, signal: AbortSignal) =>
    listCredentials({ ...query, status: 'ACTIVE', kind, cloudVendor }, scope, signal), [scope, kind, cloudVendor]);
  const detail = useCallback((id: string, signal: AbortSignal) => getCredential(id, scope, signal), [scope]);
  const aria = { 'aria-label': label, 'aria-required': required ?? field['aria-required'] };
  const allowed = credentialKindsFor(scope);
  const accepted = (item: Credential) => allowed.includes(item.kind) && (!kinds?.length || kinds.includes(item.kind))
    && (!cloudVendor || item.kind === 'CLOUD_ACCESS_KEY' && item.cloudVendor === cloudVendor);
  const unavailable = (item: Credential) => !isCredentialActive(item) || !accepted(item);
  return <ResourceSelectField {...field} {...aria} value={value} disabled={disabled} placeholder="请选择通用凭据"
    unavailable={canSelect ? unavailableReason : '需要凭据权限和全部范围'}>
    <PagedResourceSelect {...field} {...aria} key={JSON.stringify([identity, kinds, cloudVendor])}
      value={value} onChange={onChange} onItemChange={onItemChange} resourceName="凭据" placeholder="请选择通用凭据"
      list={list} detail={detail} include={accepted} disabledOption={unavailable}
      label={item => `${item.name} · ${item.cloudVendor ?? item.kind}${unavailable(item) ? '（不可用）' : ''}`} />
  </ResourceSelectField>;
}
