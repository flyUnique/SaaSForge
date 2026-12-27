import type { Rule } from 'antd/es/form';
import { oauthAudienceError, oauthScopeError, validOAuthText } from '../../entities/credential/oauthPolicy';
import { internalId } from '../../shared/api/strictValues';
import { credentialEndpoint } from './credentialEndpoint';

export const oauthWords = (value = '') => [...new Set(value.split(/\s+/).filter(Boolean))];

export function endpointRule(maxLength = 1024): Rule {
  return {
    validator: async (_, value?: string) => {
      if (!value) return;
      credentialEndpoint(value, maxLength);
    }
  };
}

export const scopeRule: Rule = {
  validator: async (_, value?: string) => {
    const error = oauthScopeError(oauthWords(value));
    if (error) throw new Error(error);
  }
};

export const audienceRule: Rule = ({ getFieldValue }) => ({
  validator: async (_, value?: string) => {
    const error = oauthAudienceError(oauthWords(value), getFieldValue('audienceParameter'));
    if (error) throw new Error(error);
  }
});

export function oauthTextRule(limit = 512): Rule {
  return {
    validator: async (_, value?: string) => {
      if (value && !validOAuthText(value, limit)) throw new Error(`不能全为空白、包含控制字符或超过 ${limit} 个字符`);
    }
  };
}

export const clientAuthenticationRule: Rule = ({ getFieldValue }) => ({
  validator: async (_, value?: string) => {
    if (getFieldValue('grantType') === 'CLIENT_CREDENTIALS' && value === 'NONE') {
      throw new Error('客户端凭据模式需要客户端认证');
    }
  }
});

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
