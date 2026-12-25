import type {
  Credential,
  CredentialMaterial,
  CredentialSigningAlgorithm
} from '../../../packages/platform-console/src/entities/credential/types';
import { requireActiveCredential, type createVisibleBindings } from './credentialBindings';
import { MockFailure } from './runtime';

type SigningFacts = { algorithm: CredentialSigningAlgorithm; bytes?: number };
type Consumer =
  | 'IM_SIGNED_HTTP_CHANNEL'
  | 'FILE_PARSE_DELIVERY_SUBSCRIPTION'
  | 'HTTP_ENDPOINT_PROFILE'
  | 'NOTIFICATION_DINGTALK_ROBOT';

function validate(facts: SigningFacts, consumer: Consumer) {
  const http = consumer === 'HTTP_ENDPOINT_PROFILE';
  if (facts.algorithm !== (http ? 'HMAC_SHA256' : 'NATIVE_HMAC_SHA256'))
    throw new MockFailure('签名算法不匹配', 400, 'CREDENTIAL_SIGNING_ALGORITHM_MISMATCH');
  if (http) return;
  if (consumer === 'IM_SIGNED_HTTP_CHANNEL') {
    if (!facts.bytes || facts.bytes < 32 || facts.bytes > 64)
      throw new MockFailure('签名凭据须为 32 至 64 字节', 400, 'IM_CHANNEL_SIGNING_MATERIAL_INVALID');
  } else if (consumer === 'NOTIFICATION_DINGTALK_ROBOT') {
    if (!facts.bytes || facts.bytes > 1024)
      throw new MockFailure('钉钉签名凭据须为 1 至 1024 字节', 400, 'DINGTALK_SIGNING_MATERIAL_INVALID');
  } else if (!facts.bytes || facts.bytes < 16) {
    throw new MockFailure('签名凭据不足 16 字节', 400, 'FILE_PARSE_DELIVERY_SIGNING_KEY_TOO_SHORT');
  }
}

function signingFacts(material: Extract<CredentialMaterial, { kind: 'SIGNING_KEY' }>): SigningFacts {
  const { algorithm, key } = material;
  if (algorithm === 'RSA_PKCS8' || algorithm === 'EC_PKCS8') return { algorithm };
  let bytes = 0;
  try {
    if (!/\s/.test(key)) bytes = atob(key).length;
  } catch {
    throw new MockFailure('请输入有效的 Base64 签名材料');
  }
  if (bytes < (algorithm === 'HMAC_SHA256' ? 32 : 1) || bytes > 128 * 1024) throw new MockFailure('签名材料长度不正确');
  return { algorithm, bytes };
}

// Keep the same non-secret facts used for binding checks. Never retain the form's key.
export function createTenantSigning(entries: Credential[], bindings: ReturnType<typeof createVisibleBindings>) {
  const facts = new Map<string, SigningFacts>();
  for (const entry of entries) {
    if (entry.kind === 'SIGNING_KEY') facts.set(entry.id, { algorithm: 'NATIVE_HMAC_SHA256', bytes: 32 });
  }
  function replace(id: string, material: CredentialMaterial) {
    if (material.kind !== 'SIGNING_KEY') return;
    const next = signingFacts(material);
    for (const row of bindings.forCredential(id)) {
      const type = row.consumer.type;
      if (
        row.status === 'ACTIVE' &&
        (type === 'IM_SIGNED_HTTP_CHANNEL' ||
          type === 'FILE_PARSE_DELIVERY_SUBSCRIPTION' ||
          type === 'NOTIFICATION_DINGTALK_ROBOT' ||
          type === 'HTTP_ENDPOINT_PROFILE')
      )
        validate(next, type);
    }
    facts.set(id, next);
  }
  function requireKey(id: string, consumer: Consumer) {
    const entry = requireActiveCredential(entries, id, 'SIGNING_KEY');
    const detail = facts.get(id);
    if (!detail) throw new MockFailure('签名凭据不可用');
    validate(detail, consumer);
    return entry;
  }
  return { replace, requireKey };
}
export type SigningRegistry = {
  bindings: ReturnType<typeof createVisibleBindings>;
  signing: ReturnType<typeof createTenantSigning>;
};
