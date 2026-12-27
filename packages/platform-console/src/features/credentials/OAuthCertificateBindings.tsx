import { Alert, Button, Flex, Space, Typography } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { CredentialBindingSummary, OAuthRegistration } from '../../entities/credential/types';
import { bindOAuthTls, listCredentialBindings } from '../../shared/api/credentialApi';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { credentialEndpoint, credentialOrigin } from './credentialEndpoint';
import { CredentialSelect } from './CredentialSelect';

type Purpose = 'OAUTH_TOKEN_TLS' | 'OAUTH_REVOCATION_TLS';
type Props = {
  registration: OAuthRegistration;
  pending: boolean;
  run: (action: () => Promise<void>) => Promise<void>;
  tokenId?: string;
  onTokenId: (id: string) => void;
};

export function OAuthCertificateBindings(props: Props) {
  const [credentialId, setCredentialId] = useState<string>();
  const { id, versionNo } = props.registration;
  return <Space direction="vertical" style={{ width: '100%', marginBottom: 12 }}>
    <Typography.Text strong>为已注册端点授权客户端证书</Typography.Text>
    <CredentialSelect label="OAuth Token 客户端证书" kinds={['CLIENT_CERTIFICATE']} value={credentialId}
      disabled={props.pending} onChange={setCredentialId} />
    <EndpointBindings key={JSON.stringify([id, versionNo, credentialId])} {...props} credentialId={credentialId} />
  </Space>;
}

function EndpointBindings({ registration, credentialId, pending, run, tokenId, onTokenId }: Props & { credentialId?: string }) {
  const requests = useRequestEpoch();
  const focusResult = useRef<Purpose>();
  const tokenResult = useRef<HTMLSpanElement>(null);
  const revocationResult = useRef<HTMLSpanElement>(null);
  const [rows, setRows] = useState<CredentialBindingSummary[]>();
  const [readFailed, setReadFailed] = useState(false);
  const [error, setError] = useState<string>();
  const endpoints = registration.configuration.endpoints;
  const tokenOrigin = credentialOrigin(credentialEndpoint(endpoints.token, 1024));
  const revokeOrigin = endpoints.revocation && credentialOrigin(credentialEndpoint(endpoints.revocation, 1024));
  const separate = Boolean(revokeOrigin && revokeOrigin !== tokenOrigin);

  const load = useCallback(async () => {
    if (!credentialId) return;
    const current = requests.begin('bindings');
    setReadFailed(false);
    setRows(undefined);
    try {
      const list = await listCredentialBindings(credentialId);
      if (current()) {
        setRows(list);
        return list;
      }
    } catch {
      if (current()) setReadFailed(true);
    }
  }, [credentialId, requests]);

  useEffect(() => { void load(); }, [load]);

  function find(list: CredentialBindingSummary[] | undefined, purpose: Purpose) {
    const target = purpose === 'OAUTH_TOKEN_TLS' ? tokenOrigin : revokeOrigin;
    return list?.find(row => row.status === 'ACTIVE' && row.consumer.type === 'OAUTH_CLIENT_REGISTRATION'
      && row.consumer.id === registration.id && row.purpose === purpose && row.targetOrigin === target);
  }

  function bind(purpose: Purpose) {
    if (!credentialId || !rows || find(rows, purpose)) return;
    const isToken = purpose === 'OAUTH_TOKEN_TLS';
    void run(async () => {
      const current = requests.begin('bind');
      setError(undefined);
      let binding: CredentialBindingSummary | undefined;
      try {
        binding = await bindOAuthTls(credentialId, registration, purpose);
        if (current()) setRows([binding, ...rows]);
      } catch {
        // A lost write response may still have created the binding. Read before allowing another write.
        if (!current()) return;
        const list = await load();
        if (!current() || !list) return;
        binding = find(list, purpose);
        if (!binding) {
          setError(isToken ? '证书绑定失败，请检查权限和端点配置。' : '撤销证书绑定失败，请检查权限和端点配置。');
          return;
        }
      }
      if (!current()) return;
      focusResult.current = purpose;
      if (isToken) onTokenId(binding.id);
    });
  }

  const token = find(rows, 'OAUTH_TOKEN_TLS');
  const revoke = find(rows, 'OAUTH_REVOCATION_TLS');
  useEffect(() => {
    if (pending || !focusResult.current) return;
    focusDrawerResult(focusResult.current === 'OAUTH_TOKEN_TLS' ? tokenResult.current : revocationResult.current);
    focusResult.current = undefined;
  }, [pending, token, revoke]);

  return <Flex vertical gap={8}>
    {revokeOrigin && <Typography.Text type="secondary">{separate
      ? '撤销端点与 Token 端点不同源，请为两个端点绑定同一客户端证书。'
      : '撤销端点与 Token 端点同源，撤销时共用 Token 证书。'}</Typography.Text>}
    <Space wrap>
      <Button disabled={!rows || !!token || pending} onClick={() => bind('OAUTH_TOKEN_TLS')}>建立 Token 证书绑定</Button>
      {separate && <Button disabled={!rows || !!revoke || pending}
        onClick={() => bind('OAUTH_REVOCATION_TLS')}>建立独立撤销证书绑定</Button>}
    </Space>
    {credentialId && !rows && !readFailed && <Typography.Text role="status">正在读取证书绑定…</Typography.Text>}
    {readFailed && <Alert type="error" message="证书绑定读取失败，请重试。" showIcon
      action={<Button disabled={pending} onClick={() => void load()}>重试读取证书绑定</Button>} />}
    {error && <Alert type="error" message={error} showIcon />}
    {token && <Space wrap>
      <span ref={tokenResult} role="status" tabIndex={-1}>Token 证书已绑定 · {token.id}</span>
      {tokenId !== token.id && <Button size="small" disabled={pending} onClick={() => onTokenId(token.id)}>填入已有绑定 ID</Button>}
    </Space>}
    {separate && revoke && <span ref={revocationResult} role="status" tabIndex={-1}>撤销证书已绑定 · {revoke.id}</span>}
  </Flex>;
}
