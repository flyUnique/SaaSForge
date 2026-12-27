import type { HttpProviderRegistration } from '../../shared/api/httpProviderCredentialApi';
import type { NativeOcrVendor } from '../../shared/api/nativeOcrCredentialApi';

export function credentialEndpoint(value: string, maxLength: number, allowQuery = false): URL {
  const message = allowQuery ? '请输入不含账号和片段的 HTTPS 地址' : '请输入不含账号、查询参数和片段的 HTTPS 地址';
  if (value.length > maxLength || !/^https:\/\/[^/?@]+(?:[/?]|$)/i.test(value)
    || /[\s\\#]|%(?![\da-f]{2})/i.test(value) || (!allowQuery && value.includes('?'))) {
    throw new Error(message);
  }
  let url: URL;
  try { url = new URL(value); } catch { throw new Error(message); }
  if (url.username || url.password || url.hostname.endsWith('.') || url.port === '0') throw new Error(message);
  return url;
}

/** Binding targets use the explicit HTTPS port, including the default port. */
export function credentialOrigin(url: URL) {
  return 'https://' + url.hostname + ':' + (url.port || '443');
}

const publicOcrKeys = new Set(['api-version', 'version', 'model', 'region', 'language', 'format', 'deployment']);

// Match ProviderHttpCredentials.Route. Check the raw path and query before the URL parser normalizes them.
export function httpProviderEndpoint(value: string, protocol: HttpProviderRegistration['protocol']) {
  const url = credentialEndpoint(value, 2048, protocol === 'CUSTOM_OCR');
  const [location, query] = value.split(/\?(.*)/);
  if (/\/\/|\/\.{1,2}(?:\/|$)/.test(location.slice('https://'.length)) || url.href.length > 2048) {
    throw new Error('请填写不含空路径段、相对路径且不超过 2048 个字符的地址');
  }
  if (protocol === 'OPENAI_COMPATIBLE_MODELS' && !url.pathname.endsWith('/models')) {
    throw new Error('模型目录的地址必须以 /models 结尾');
  }
  if (query !== undefined) {
    const names = new Set<string>();
    for (const field of query.split('&')) {
      const [key, parameter, extra] = field.split('=');
      if (extra !== undefined || !publicOcrKeys.has(key) || names.has(key)
        || !/^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$/.test(parameter ?? '')) {
        throw new Error('OCR 地址只允许不重复的公开参数，参数值仅支持字母、数字、点、短横线和下划线');
      }
      names.add(key);
    }
  }
  return url.href;
}

// NativeOcrManagement accepts only the vendor host for the selected deployment region.
export function nativeOcrOrigin(value: string, vendor: NativeOcrVendor, region: string) {
  const hosts = {
    ALIYUN: ['ocr-api.' + region + '.aliyuncs.com'],
    TENCENT: ['ocr.tencentcloudapi.com', 'ocr.' + region + '.tencentcloudapi.com'],
    HUAWEI: ['ocr.' + region + '.myhuaweicloud.com'],
    VOLCENGINE: ['visual.volcengineapi.com']
  }[vendor];
  const url = credentialEndpoint(value, 512);
  if (!hosts.includes(url.hostname) || url.port || !/^https:\/\/[^/]+\/?$/i.test(value)) {
    throw new Error('请输入当前地域的服务地址，如 https://' + hosts[0]);
  }
  return credentialOrigin(url);
}
