import { Alert, Button, Space, Typography } from 'antd';
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import {
  bindSmtpCredential,
  getSmtpCredentialSelection,
  type SmtpCredentialSelection
} from '../../shared/api/notificationApi';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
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
  const [saveError, setSaveError] = useState<string>();
  const result = useRef<HTMLSpanElement>(null);
  const focusResult = useRef(false);
  const [saving, setSaving] = useState(false);
  const locked = useRef(false);

  const load = useCallback(async () => {
    const current = requests.begin('smtp-selection');
    setLoadFailed(false);
    setSelection(undefined);
    try {
      const loaded = await getSmtpCredentialSelection();
      if (!current()) return;
      setSelection(loaded);
      setCredentialId(undefined);
      setSaveError(undefined);
    } catch {
      if (current()) setLoadFailed(true);
    }
  }, [requests]);

  useEffect(() => {
    void load();
  }, [load]);

  useLayoutEffect(() => {
    if (!focusResult.current || saving || !selection) return;
    focusResult.current = false;
    focusDrawerResult(result.current);
  }, [saving, selection]);

  async function save() {
    if (locked.current || !selection?.canSelect || !credentialId) return;
    const current = requests.begin('smtp-save');
    locked.current = true;
    setSaving(true);
    setSaveError(undefined);
    try {
      let updated: SmtpCredentialSelection | undefined;
      try {
        updated = await bindSmtpCredential(selection, credentialId);
      } catch {
        // A connection revision can only be bound once. Re-read before offering a retry.
        if (!current()) return;
        updated = await getSmtpCredentialSelection();
      }
      if (!current()) return;
      setSelection(updated);
      if (!updated) {
        setCredentialId(undefined);
        return;
      }
      const sameConnection = updated.ownerScope === selection.ownerScope
        && updated.connectionId === selection.connectionId && updated.connectionRevision === selection.connectionRevision;
      if (!sameConnection || !updated.canSelect) {
        setCredentialId(undefined);
        focusResult.current = true;
      }
      if (!sameConnection) setSaveError('SMTP 连接已变更，请核对当前修订后重新选择。');
      else if (updated.credentialId !== credentialId) setSaveError('SMTP 凭据绑定失败，请确认当前连接修订和权限后重试。');
    } catch {
      if (current()) setLoadFailed(true);
    } finally {
      locked.current = false;
      if (current()) setSaving(false);
    }
  }

  if (loadFailed) {
    return <Alert type="error" showIcon message="SMTP 凭据加载失败"
      action={<Button size="small" onClick={() => { focusResult.current = true; void load(); }}>重试</Button>} />;
  }
  if (!selection) return null;

  const owner = selection.ownerScope === 'APP' ? 'App' : '平台';
  return (
    <Space direction="vertical">
      <Typography.Text strong>SMTP 认证凭据</Typography.Text>
      <Typography.Text role="status" ref={result} tabIndex={-1}>
        {owner}连接修订 {selection.connectionRevision}
        {selection.credentialId ? ` · 已绑定凭据 ${selection.credentialId}` : ' · 待绑定'}
      </Typography.Text>
      {selection.canSelect && (
        <>
          <CredentialSelect label="SMTP 认证凭据" scope={selection.ownerScope === 'APP' ? 'app' : 'platform'}
            kinds={smtpCredentialKinds} {...(credentialId ? { value: credentialId } : {})}
            onChange={value => { setCredentialId(value); setSaveError(undefined); }} disabled={saving} />
          <Button loading={saving} disabled={!credentialId} onClick={() => void save()}>绑定 SMTP 凭据</Button>
        </>
      )}
      {saveError && <Alert type="error" showIcon message={saveError} />}
    </Space>
  );
}
