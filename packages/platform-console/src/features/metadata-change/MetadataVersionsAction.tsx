import { Button } from 'antd';
import { useState } from 'react';
import type { MetadataIdentity } from '../../entities/metadata-change/types';
import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';
import { MetadataVersionDrawer } from './MetadataVersionDrawer';
import type { MetadataVersionDataSource } from './MetadataVersionDrawer';
import { nativeMetadataPresentations, nativeMetadataReadPermissions } from './nativeMetadataPresentation';

type Props = { identity: MetadataIdentity; label?: string; dataSource?: MetadataVersionDataSource; onPublished?: (revisionId: string) => void;
  publicationDisabledReason?: string; open?: boolean; onOpenChange?: (open: boolean) => void; showTrigger?: boolean };
/** Real catalog identity only. Authorization remains enforced by each native reader. */
export function MetadataVersionsAction(props: Props) {
  const auth = useAuth();
  const allowed = usePermission([nativeMetadataReadPermissions[props.identity.resourceType] ?? '__unknown_metadata_resource__']);
  if (!allowed || (props.identity.resourceType.startsWith('EXCHANGE_') && props.identity.scope === 'APP' && !auth.rolesSet.has('SUPER_ADMIN'))) return null;
  const identity = { ...props.identity,
    appId: props.identity.scope === 'GLOBAL' ? undefined : props.identity.appId ?? auth.me?.app?.appId,
    tenantId: props.identity.scope === 'TENANT' ? auth.me?.tenant?.tenantId : undefined };
  return <VersionsAction key={JSON.stringify([auth.sessionVersion, identity])} {...props} identity={identity} />;
}
function VersionsAction({ identity, label = '版本历史', dataSource, onPublished, publicationDisabledReason, open: controlledOpen, onOpenChange, showTrigger = true }: Props) {
  const auth = useAuth();
  const [localOpen, setLocalOpen] = useState(false);
  const open = controlledOpen ?? localOpen;
  const setOpen = (next: boolean) => { setLocalOpen(next); onOpenChange?.(next); };
  return <>
    {showTrigger && <Button type="link" size="small" onClick={() => setOpen(true)}>{label}</Button>}
    {open && <MetadataVersionDrawer open identity={identity} onClose={() => setOpen(false)}
      presentation={nativeMetadataPresentations[identity.resourceType]} dataSource={dataSource}
      publicationDisabledReason={publicationDisabledReason}
      publicationEnabled={identity.scope === 'GLOBAL' || identity.appId === auth.me?.app?.appId} onPublished={onPublished} />}
  </>;
}
