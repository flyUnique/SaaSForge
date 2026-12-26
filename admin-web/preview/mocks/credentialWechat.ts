import type {
  Credential,
  CredentialSigningAlgorithm
} from '../../../packages/platform-console/src/entities/credential/types';
import {
  wechatPurposes,
  type WechatMerchant,
  type WechatPurpose,
  type WechatRegistration
} from '../../../packages/platform-console/src/shared/api/nativeCredentialProviderApi';
import { validWechatOverlap } from '../../../packages/platform-console/src/features/credentials/wechatMerchantRules';
import { requireActiveCredential } from './credentialBindings';
import { advance, checksum, MockFailure, record, type DemoRequest } from './runtime';

type FixedMaterial = { credentialId: string; materialVersion: string };
type Revision = Omit<WechatMerchant, 'selected'> & {
  bindings: Partial<Record<WechatPurpose, FixedMaterial>>;
  grants: Set<string>;
  publicKeyDigest?: string;
};

export function createWechatMerchants(
  platform: Credential[],
  next: () => string,
  algorithms: Map<string, CredentialSigningAlgorithm>
) {
  const merchantSigner = record(platform, (row) => row.code === 'wechat-request');
  const aes = record(platform, (row) => row.kind === 'AES_256_GCM_KEY');
  const merchants: Revision[] = [
    {
      id: '21',
      merchantId: '100001',
      providerAppId: 'demo-app',
      endpoint: 'API',
      notifyUrl: 'https://payments.example.com/api/v1/payment/notifications/wechat',
      merchantSerial: 'DEMO-01',
      providerSerial: 'DEMO-02',
      aesOverlapUntil: undefined,
      grants: new Set(['10:default']),
      bindings: {
        WECHAT_REQUEST_SIGN: { credentialId: merchantSigner.id, materialVersion: merchantSigner.currentVersion },
        WECHAT_CALLBACK_DECRYPT: { credentialId: aes.id, materialVersion: aes.currentVersion }
      }
    }
  ];
  const selection = { revisionId: '21', version: '1' };

  function checkOverlap(until: unknown) {
    if (until != null && !validWechatOverlap(Date.parse(String(until)))) throw new MockFailure('过渡截止时间无效');
  }
  function usable(merchant: Revision, purpose: WechatPurpose) {
    const binding = merchant.bindings[purpose];
    if (!binding) throw new MockFailure('请先完成商户凭据绑定', 403);
    const credential = requireActiveCredential(platform, binding.credentialId);
    if (credential.currentVersion !== binding.materialVersion) throw new MockFailure('绑定材料已失效', 403);
    return binding;
  }
  function assertUnpinned(item: Credential) {
    if (
      merchants.some((row) =>
        Object.values(row.bindings).some(
          (pin) => pin?.credentialId === item.id && pin.materialVersion === item.currentVersion
        )
      )
    )
      throw new MockFailure('当前材料版本仍由支付商户引用', 409, 'CREDENTIAL_MATERIAL_PINNED');
  }

  async function handle({ method, path, body }: DemoRequest) {
    const [, , id, operation, action] = path.split('/');
    if (method === 'GET')
      return {
        selection,
        revisions: merchants
          .slice(0, 100)
          .map(
            ({
              id,
              merchantId,
              providerAppId,
              endpoint,
              notifyUrl,
              merchantSerial,
              providerSerial,
              aesOverlapUntil
            }) => ({
              id,
              merchantId,
              providerAppId,
              endpoint,
              notifyUrl,
              merchantSerial,
              providerSerial,
              aesOverlapUntil,
              selected: id === selection.revisionId
            })
          )
      };
    if (!id && method === 'POST') {
      const { providerPublicKeyBase64, aesOverlapUntil, ...summary } = body as WechatRegistration;
      checkOverlap(aesOverlapUntil);
      const publicKeyDigest = await checksum(new TextEncoder().encode(providerPublicKeyBase64).buffer);
      merchants.unshift({ ...summary, id: next(), aesOverlapUntil, publicKeyDigest, grants: new Set(), bindings: {} });
    } else if (id === 'selection' && method === 'PUT') {
      const version = advance(selection.version, body.selectionVersion);
      if (selection.revisionId !== body.expectedCurrentRevisionId) throw new MockFailure('当前选择已更新', 409);
      const target = record(merchants, (row) => row.id === body.revisionId);
      usable(target, 'WECHAT_REQUEST_SIGN');
      usable(target, 'WECHAT_CALLBACK_DECRYPT');
      if (!target.grants.size) throw new MockFailure('请先添加 App 授权', 403);
      if (selection.revisionId === target.id) return null;
      const previous = record(merchants, (row) => row.id === selection.revisionId);
      checkOverlap(body.previousCallbackUntil);
      if (body.previousCallbackUntil) {
        usable(previous, 'WECHAT_CALLBACK_DECRYPT');
        if (target.providerSerial === previous.providerSerial && previous.publicKeyDigest !== target.publicKeyDigest)
          throw new MockFailure('回调公钥 ID 冲突', 409);
      }
      if (target.aesOverlapUntil) {
        checkOverlap(target.aesOverlapUntil);
        const overlap = usable(target, 'WECHAT_CALLBACK_OVERLAP');
        const original = usable(previous, 'WECHAT_CALLBACK_DECRYPT');
        if (
          previous.merchantId !== target.merchantId ||
          previous.providerAppId !== target.providerAppId ||
          overlap.credentialId !== original.credentialId ||
          overlap.materialVersion !== original.materialVersion
        )
          throw new MockFailure('过渡期凭据不匹配', 403);
      }
      Object.assign(selection, { version, revisionId: target.id });
    } else {
      const target = record(merchants, (row) => row.id === id);
      if (operation === 'app-grants' && method === 'POST') {
        const key = String(body.appId) + ':' + String(body.merchantProfileCode);
        if (target.grants.has(key)) throw new MockFailure('已存在相同商户授权', 409);
        target.grants.add(key);
      } else if (operation === 'bindings' && method === 'PUT') {
        const purpose = record([...wechatPurposes], (item) => item === action);
        if (target.bindings[purpose]) throw new MockFailure('用途已绑定', 409);
        if (purpose === 'WECHAT_CALLBACK_OVERLAP' && !target.aesOverlapUntil) throw new MockFailure('该商户没有过渡期');
        const signing = purpose === 'WECHAT_REQUEST_SIGN';
        const credential = requireActiveCredential(
          platform,
          body.credentialId,
          signing ? 'SIGNING_KEY' : 'AES_256_GCM_KEY'
        );
        if (signing && algorithms.get(credential.id) !== 'RSA_PKCS8') throw new MockFailure('凭据算法不适用');
        target.bindings[purpose] = { credentialId: credential.id, materialVersion: credential.currentVersion };
      } else return;
    }
    return null;
  }
  return { handle, assertUnpinned };
}
