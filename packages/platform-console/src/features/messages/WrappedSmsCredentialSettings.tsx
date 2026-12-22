import { Alert, Button, Popconfirm, Space, Typography } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  bindWrappedSmsCredential,
  listWrappedSmsCredentials,
  unbindWrappedSmsCredential,
  type WrappedSmsCredentialSelection
} from '../../shared/api/notificationApi';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useAuth } from '../auth/AuthProvider';
import { CredentialSelect } from '../credentials/CredentialSelect';

const apiKeyKinds = ['API_KEY'] as const;

export function WrappedSmsCredentialSettings() {
  const { sessionVersion } = useAuth();
  return <WrappedSmsCredentialList key={String(sessionVersion ?? '')} />;
}

function WrappedSmsCredentialList() {
  const requests = useRequestEpoch();
  const [selections, setSelections] = useState<WrappedSmsCredentialSelection[]>([]);
  const [failed, setFailed] = useState(false);
  const load = useCallback(async () => {
    const current = requests.begin('wrapped-sms-load');
    setFailed(false);
    try {
      const items = await listWrappedSmsCredentials();
      if (current()) setSelections(items);
    } catch {
      if (current()) setFailed(true);
    }
  }, [requests]);

  useEffect(() => { void load(); }, [load]);

  if (failed) {
    return <Alert type="error" showIcon message="包装短信凭据加载失败"
      action={<Button size="small" onClick={() => void load()}>重试</Button>} />;
  }
  if (!selections.length) return null;

  return (
    <Space direction="vertical">
      <Typography.Text strong>包装短信认证凭据</Typography.Text>
      {selections.map(selection => (
        <WrappedSmsCredentialEditor key={selection.route} initial={selection} />
      ))}
    </Space>
  );
}

function WrappedSmsCredentialEditor({ initial }: { initial: WrappedSmsCredentialSelection }) {
  const requests = useRequestEpoch();
  const [selection, setSelection] = useState(initial);
  const [credentialId, setCredentialId] = useState<string>();
  const [saving, setSaving] = useState(false);
  const [failed, setFailed] = useState(false);
  const locked = useRef(false);
  const route = selection.route === 'ALIYUN_DOMESTIC' ? '国内短信' : '国际短信';

  async function update(unbind: boolean) {
    if (locked.current || !selection.canChange) return;
    const current = requests.begin('wrapped-sms-mutation');
    locked.current = true;
    setSaving(true);
    setFailed(false);
    try {
      if (unbind && selection.bindingId && selection.bindingVersion) {
        await unbindWrappedSmsCredential(selection);
        if (current()) setSelection({ ...selection, bindingId: undefined, bindingVersion: undefined, credentialId: undefined });
      } else if (!unbind && credentialId) {
        const updated = await bindWrappedSmsCredential(selection, credentialId);
        if (current()) {
          setSelection(updated);
          setCredentialId(undefined);
        }
      }
    } catch {
      if (current()) setFailed(true);
    } finally {
      locked.current = false;
      if (current()) setSaving(false);
    }
  }

  return (
    <Space wrap>
      <Typography.Text>
        {route} · {selection.ownerScope === 'APP' ? 'App' : '平台'}修订 {selection.policyRevision}
        {selection.credentialId ? ` · 已绑定凭据 ${selection.credentialId}` : ' · 待绑定'}
      </Typography.Text>
      {selection.canChange && !selection.bindingId && (
        <>
          <CredentialSelect label={`${route} API Key`} scope={selection.ownerScope === 'APP' ? 'app' : 'platform'}
            kinds={apiKeyKinds} {...(credentialId ? { value: credentialId } : {})}
            onChange={setCredentialId} disabled={saving} />
          <Button loading={saving} disabled={!credentialId} onClick={() => void update(false)}>绑定{route}凭据</Button>
        </>
      )}
      {selection.canChange && selection.bindingId && (
        <Popconfirm title={`解除${route}凭据绑定？`} onConfirm={() => update(true)}>
          <Button loading={saving}>解除{route}凭据绑定</Button>
        </Popconfirm>
      )}
      {failed && <Alert type="error" showIcon message={`${route}凭据更新失败`} />}
    </Space>
  );
}
