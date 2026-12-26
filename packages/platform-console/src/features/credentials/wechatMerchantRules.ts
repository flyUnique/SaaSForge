import type { Rule } from 'antd/es/form';
import type { Dayjs } from 'dayjs';
import { credentialEndpoint } from './credentialEndpoint';

const callbackPath = '/api/v1/payment/notifications/wechat';

export const wechatIdentifier: Rule = {
  required: true, pattern: /^[a-zA-Z0-9_-]+$/, message: '请输入字母、数字、短横线或下划线'
};

export const wechatCallback: Rule = {
  validator: async (_, value?: string) => {
    if (!value) return;
    const url = credentialEndpoint(value, 2048);
    if (url.pathname !== callbackPath || value.slice(value.indexOf('/', 'https://'.length)) !== callbackPath) {
      throw new Error('回调路径应为 ' + callbackPath);
    }
  }
};

export const wechatPublicKey: Rule = {
  validator: async (_, value?: string) => {
    if (!value) return;
    try {
      if (!/^[a-zA-Z0-9+/]+={0,2}$/.test(value)) throw new Error();
      const bytes = Uint8Array.from(atob(value), char => char.charCodeAt(0));
      if (globalThis.crypto?.subtle) {
        await crypto.subtle.importKey('spki', bytes, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['verify']);
      }
    } catch {
      throw new Error('请输入 Base64 编码的 RSA 公钥');
    }
  }
};

export function validWechatOverlap(until: number, now = Date.now()) {
  return until > now && until <= now + 10 * 60 * 1000;
}

export const wechatOverlap: Rule = {
  validator: async (_, value?: Dayjs) => {
    if (value && !validWechatOverlap(value.valueOf())) throw new Error('截止时间应在未来 10 分钟内');
  }
};
