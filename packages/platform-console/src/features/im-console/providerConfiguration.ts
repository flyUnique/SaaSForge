import type { ImProviderField } from '../../entities/im/providerChannels';
import { credentialEndpoint } from '../credentials/credentialEndpoint';

export type ProviderConfigurationIssue = { field: string; message: string };

export function providerConfigurationIssue(
  provider: string, settings: Record<string, string>, groups: string[], fields: readonly ImProviderField[] = []
): ProviderConfigurationIssue | undefined {
  const missing = fields.find(field => field.required && !field.secret && !settings[field.key]?.trim());
  if (missing) return { field: missing.key, message: '请填写' + missing.label };
  if (provider === 'dingtalk' && settings.card_template_id && !/^[!-~]{1,128}$/.test(settings.card_template_id)) {
    return { field: 'card_template_id', message: '钉钉 AI 卡片模板 ID 仅支持 1 至 128 个非空格可见 ASCII 字符' };
  }
  if (provider === 'mattermost' && settings.serverUrl) {
    const value = settings.serverUrl;
    try {
      credentialEndpoint(value, 2048);
      // The adapter accepts a base path but rejects dot segments before URI normalization.
      if (!/^https:\/\/[^/]+(?:\/(?!\.{1,2}(?:\/|$))[A-Za-z0-9._~-]+)*\/?$/.test(value)) throw new Error();
    } catch {
      return { field: 'serverUrl', message: '请输入有效的 Mattermost HTTPS 地址，可包含服务路径，不能包含查询参数或片段' };
    }
  }
  if (provider === 'yunzhijia' && settings.send_origin) {
    try {
      const url = credentialEndpoint(settings.send_origin, 4096);
      if (url.port || !/^https:\/\/[^/]+\/?$/i.test(settings.send_origin) ||
          !(url.hostname === 'yunzhijia.com' || url.hostname.endsWith('.yunzhijia.com') || url.hostname === 'dev.kdweibo.cn')) {
        throw new Error();
      }
    } catch {
      return { field: 'send_origin', message: '请填写云之家 HTTPS 源站，不能包含发送路径或参数' };
    }
  }
  if (groups.length > 100 || groups.some(group => group.length > 256)) {
    return { field: 'allowedGroups', message: '最多填写 100 个群组 ID。单个 ID 最多 256 字符。' };
  }
  if (provider === 'mattermost' && !groups.length) {
    return { field: 'allowedGroups', message: 'Mattermost 出站 Webhook 需要至少一个允许的群组 ID。' };
  }
  if (provider === 'yunzhijia' && (groups.length !== 1 || groups[0] !== settings.chat_id)) {
    return { field: 'allowedGroups', message: '允许的群组 ID 必须只包含上方填写的群聊 ID' };
  }
}

export function validEnrollmentPin(value: unknown) {
  return typeof value === 'string' && /^[0-9]{4,12}$/.test(value);
}
