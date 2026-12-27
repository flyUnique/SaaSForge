import type { MessageChannel } from '../../shared/api/notificationApi';
import type { SmsRegion } from './messageCatalog';
import type { JsonObjectIssue } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { optionalText, toRecord } from './messageObjectValues';

type Fields = {
  channels: MessageChannel[];
  providerTemplateId?: string;
  providerSendMode?: string;
  providerSmsType?: string;
  smsRegion?: SmsRegion;
  signName?: string;
  globalFrom?: string;
};

const internationalKeys = ['providerSmsType', 'globalFrom', 'globalRegion', 'globalEndpointOverride',
  'globalChannelId', 'globalValidityPeriod', 'globalTaskId'];

// Keep the channel-specific fields in sync with MessageTemplateConfigNormalizer.validateChannels.
export const smsConfigKeys = ['providerSendMode', 'providerParameterKeys', 'providerRoute', 'signName', ...internationalKeys];

export function buildTemplateChannelConfig(
  source: Record<string, unknown>,
  values: Fields,
  parameterKeys: string[]
) {
  const config = { ...source };
  let providerTemplateId: string | undefined;
  delete config.providerSignName;
  if (!values.channels.includes('INBOX')) delete config.actionPayload;
  if (!values.channels.includes('EMAIL')) delete config.email;

  if (!values.channels.includes('SMS')) {
    for (const key of smsConfigKeys) delete config[key];
  } else if (values.smsRegion === 'HONG_KONG') {
    config.providerSendMode = 'DIRECT_CONTENT';
    config.providerSmsType = optionalText(values.providerSmsType) ?? 'OTP';
    config.globalFrom = optionalText(values.globalFrom);
    delete config.providerParameterKeys;
    delete config.signName;
    delete config.providerRoute;
  } else {
    for (const key of internationalKeys) delete config[key];
    config.signName = optionalText(values.signName);
    config.providerSendMode = values.providerSendMode || 'TEMPLATE_CODE';
    if (config.providerSendMode === 'TEMPLATE_CODE') {
      providerTemplateId = optionalText(values.providerTemplateId);
      if (!Array.isArray(config.providerParameterKeys)) config.providerParameterKeys = parameterKeys;
    } else {
      delete config.providerParameterKeys;
    }
  }
  return { config, providerTemplateId };
}

const templateKeys = new Set(['email', 'actionPayload', ...smsConfigKeys]);
const actionKeys = new Set(['target', 'path', 'idField', 'idParam']);

export function templateConfigIssue(config: Record<string, unknown>): JsonObjectIssue | undefined {
  for (const key of Object.keys(config)) {
    if (!templateKeys.has(key)) return { path: [key], field: 'key', message: '不支持的模板配置项 ' + key };
  }
  const email = toRecord(config.email);
  if (email && Object.prototype.hasOwnProperty.call(email, 'contentType')) {
    return { path: ['email', 'contentType'], field: 'key', message: '请使用正文格式设置邮件类型' };
  }
  if (config.actionPayload == null) return;
  const action = toRecord(config.actionPayload);
  if (!action) return { path: ['actionPayload'], field: 'key', message: '站内跳转配置必须是对象' };
  for (const [key, value] of Object.entries(action)) {
    const path = ['actionPayload', key];
    if (!actionKeys.has(key)) return { path, field: 'key', message: '不支持的站内跳转参数 ' + key };
    if (value == null) continue;
    if (typeof value !== 'string') return { path, field: 'key', message: key + ' 必须是字符串' };
    const limit = key === 'path' ? 2048 : 256;
    if (value.length > limit) return { path, field: 'value', message: key + ' 不能超过 ' + limit + ' 个字符' };
    if (/\p{Cc}/u.test(value)) return { path, field: 'value', message: key + ' 不能包含控制字符' };
    if (key === 'path' && (!value.startsWith('/') || value.startsWith('//'))) {
      return { path, field: 'value', message: '跳转路径必须以单个 / 开头' };
    }
  }
}
