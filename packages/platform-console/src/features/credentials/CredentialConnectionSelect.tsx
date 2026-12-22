import { Select } from 'antd';
import { useEffect, useState } from 'react';

import type { CredentialConnection } from '../../entities/credential/types';
import { listCredentialConnections } from '../../shared/api/credentialApi';
import { ResourceSelectField } from '../../shared/ui/ResourceSelectField';
import { resourceSelectMenu } from '../../shared/ui/resourceSelectMenu';
import { useCredentialSelectionAccess } from './useCredentialSelectionAccess';

type Props = {
  id?: string;
  credentialId?: string;
  value?: string;
  onChange?: (value?: string) => void;
  disabled?: boolean;
};

export function CredentialConnectionSelect({ credentialId, disabled, value, onChange, id }: Props) {
  const { canSelect, identity } = useCredentialSelectionAccess('tenant');
  const unavailable = !canSelect ? '无权选择凭据授权连接' : !credentialId ? '请先选择凭据' : undefined;
  return <ResourceSelectField id={id} aria-label="OAuth 授权连接" value={value} disabled={disabled}
    unavailable={unavailable} placeholder="请选择 OAuth 授权连接">
    {credentialId && <ConnectionOptions key={identity + ':' + credentialId} id={id} credentialId={credentialId}
      value={value} onChange={onChange} />}
  </ResourceSelectField>;
}

function ConnectionOptions({ credentialId, id, value, onChange }: Props & { credentialId: string }) {
  const [items, setItems] = useState<CredentialConnection[]>([]);
  const [loading, setLoading] = useState(true);
  const [failed, setFailed] = useState(false);
  const [revision, setRevision] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    setLoading(true);
    setFailed(false);
    void listCredentialConnections(credentialId, signal).then(connections => {
      if (!signal.aborted) setItems(connections);
    }).catch(() => {
      if (!signal.aborted) setFailed(true);
    }).finally(() => {
      if (!signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [credentialId, revision]);

  return <Select id={id} aria-label="OAuth 授权连接" value={value} onChange={onChange} allowClear
    style={{ width: '100%' }} placeholder="请选择 OAuth 授权连接"
    {...resourceSelectMenu({
      resourceName: '授权连接', loading, emptyText: '没有可用的授权连接',
      hasSelectable: items.some(item => item.status === 'READY'),
      retry: failed ? () => setRevision(current => current + 1) : undefined
    })}
    options={items.map(item => ({
      value: item.id, label: `${item.code} · ${item.status}`,
      disabled: item.status !== 'READY', 'aria-disabled': item.status !== 'READY'
    }))} />;
}
