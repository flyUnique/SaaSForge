import { Alert, Button, Space, Typography } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  bindSmtpCredential,
  getSmtpCredentialSelection,
  type SmtpCredentialSelection
} from '../../shared/api/notificationApi';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useAuth } from '../auth/AuthProvider';
import { CredentialSelect } from '../credentials/CredentialSelect';

const smtpCredentialKinds = ['USERNAME_PASSWORD'] as const;

export function SmtpCredentialSettings() {
  const { sessionVersion } = useAuth();
  return <SmtpCredentialEditor key={String(sessionVersion ?? '')} />;
}

function SmtpCredentialEditor() {
  const requests = useRequestEpoch();
  const [selection, setSelection] = useState<SmtpCredentialSelection>();
  const [credentialId, setCredentialId] = useState<string>();
  const [loadFailed, setLoadFailed] = useState(false);
  const [saveFailed, setSaveFailed] = useState(false);
  const [saving, setSaving] = useState(false);
  const locked = useRef(false);

  const load = useCallback(async () => {
    const current = requests.begin('smtp-selection');
    setLoadFailed(false);
    try {
      const loaded = await getSmtpCredentialSelection();
      if (current()) setSelection(loaded);
    } catch {
      if (current()) setLoadFailed(true);
    }
  }, [requests]);

  useEffect(() => {
    void load();
  }, [load]);

  async function save() {
    if (locked.current || !selection?.canSelect || !credentialId) return;
    const current = requests.begin('smtp-save');
    locked.current = true;
    setSaving(true);
    setSaveFailed(false);
    try {
      const updated = await bindSmtpCredential(selection, credentialId);
      if (current()) {
        setSelection(updated);
        setCredentialId(undefined);
      }
    } catch {
      if (current()) setSaveFailed(true);
    } finally {
      locked.current = false;
      if (current()) setSaving(false);
    }
  }

  if (loadFailed) {
    return <Alert type="error" showIcon message="SMTP 凭据加载失败"
      action={<Button size="small" onClick={() => void load()}>重试</Button>} />;
  }
  if (!selection) return null;

  const owner = selection.ownerScope === 'APP' ? 'App' : '平台';
  return (
    <Space direction="vertical">
      <Typography.Text strong>SMTP 认证凭据</Typography.Text>
      <Typography.Text>
        {owner}连接修订 {selection.connectionRevision}
        {selection.credentialId ? ` · 已绑定凭据 ${selection.credentialId}` : ' · 待绑定'}
      </Typography.Text>
      {selection.canSelect && (
        <>
          <CredentialSelect label="SMTP 认证凭据" scope={selection.ownerScope === 'APP' ? 'app' : 'platform'}
            kinds={smtpCredentialKinds} {...(credentialId ? { value: credentialId } : {})}
            onChange={setCredentialId} disabled={saving} />
          <Button loading={saving} disabled={!credentialId} onClick={() => void save()}>绑定 SMTP 凭据</Button>
        </>
      )}
      {saveFailed && <Alert type="error" showIcon message="SMTP 凭据绑定失败，请确认当前连接修订和权限后重试。" />}
    </Space>
  );
}
