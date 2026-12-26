import type { Rule } from 'antd/es/form';
import { internalId } from '../../shared/api/strictValues';

export const oauthWords = (value = '') => [...new Set(value.split(/\s+/).filter(Boolean))];

export function endpointRule(maxLength = 1024): Rule {
  return {
    validator: async (_, value?: string) => {
      if (!value) return;
      // OAuth endpoints may have a path. Query parameters and fragments are not accepted.
      const error = new Error('请输入不含账号、查询参数和片段的 HTTPS 地址');
      if (value.length > maxLength || !/^https:\/\/[^/@]+(?:\/|$)/i.test(value) || /[\s\\?#]|%(?![\da-f]{2})/i.test(value)) {
        throw error;
      }
      let url: URL;
      try { url = new URL(value); } catch { throw error; }
      if (url.username || url.password || url.hostname.endsWith('.') || url.port === '0') throw error;
    }
  };
}

export const expiryRule: Rule = {
  validator: async (_, value?: string) => {
    if (value && (!/^[1-9]\d*$/.test(value) || Number(value) > 366 * 24 * 60 * 60)) {
      throw new Error('期限应为 1 至 31622400 秒的整数');
    }
  }
};

export const tlsBindingRule: Rule = ({ getFieldValue }) => ({
  validator: async (_, value?: string) => {
    if (!value && getFieldValue('certificateBoundAccessTokens')) throw new Error('请先建立 Token 证书绑定');
    if (value) internalId(value, '请输入有效的绑定 ID');
  }
});

export function permittedValuesRule(allowed: string[], field: string): Rule {
  return {
    validator: async (_, value?: string) => {
      if (oauthWords(value).some(item => !allowed.includes(item))) {
        throw new Error('请使用客户端已允许的 ' + field);
      }
    }
  };
}

export const primaryAudienceRule: Rule = ({ getFieldValue }) => ({
  validator: async (_, value?: string) => {
    const audiences = oauthWords(getFieldValue('audiences'));
    if (audiences.length && !value) throw new Error('请指定本次授权的主要 Audience');
    if (value && !audiences.includes(value)) throw new Error('主要 Audience 必须在本次授权范围内');
  }
});
