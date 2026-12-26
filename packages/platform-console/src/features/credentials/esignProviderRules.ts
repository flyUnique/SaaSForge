import type { Rule } from 'antd/es/form';
import { credentialEndpoint } from './credentialEndpoint';

export const esignLimits = [
  ['timeoutMillis', '请求超时（毫秒）', '300000'],
  ['tlsMillis', 'TLS 超时（毫秒）', '300000'],
  ['urlTtlMillis', '预签名地址有效期（毫秒）', '9223372036854775807'],
  ['maxDownloadBytes', '下载大小上限（字节）', '2147483647']
] as const;

export function esignLimit(max: string): Rule {
  return {
    validator: async (_, value?: string) => {
      if (value && (!/^[1-9][0-9]*$/.test(value) || value.length > max.length || (value.length === max.length && value > max))) {
        throw new Error('请输入不超过 ' + max + ' 的正整数');
      }
    }
  };
}

export function esignOrigin(value: string) {
  const url = credentialEndpoint(value, 2048);
  if (!/^https:\/\/[^/]+\/?$/i.test(value)) throw new Error('请输入不含路径的 HTTPS 服务地址');
  return 'https://' + url.hostname + ':' + (url.port || '443');
}

const callbackPath = '/api/v1/esign/providers/esignbao/callback';
export const esignCallback: Rule = {
  validator: async (_, value?: string) => {
    if (!value) return;
    const url = credentialEndpoint(value, 1024, true);
    if (url.href.length > 1024 || value.slice(value.indexOf('/', 'https://'.length)).split('?')[0] !== callbackPath) {
      throw new Error('回调路径应为 ' + callbackPath);
    }
  }
};

export function esignHosts(value?: string) {
  return [...new Set((value ?? '').split(/[,，]/).map(host => host.trim()).filter(Boolean))];
}

export const esignHostList: Rule = {
  validator: async (_, value?: string) => {
    for (const host of esignHosts(value)) {
      try {
        if (/[\s\\/:?#@%]/.test(host)) throw new Error();
        const ascii = new URL('https://' + host).hostname;
        if (ascii.split('.').some(label => !/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/i.test(label))) throw new Error();
      } catch {
        throw new Error('仅填写主机名，多项用逗号分隔');
      }
    }
  }
};
