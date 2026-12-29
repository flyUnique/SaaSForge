import type { MessageChannel } from '../../shared/api/notificationApi';
import type { SmsRegion } from './messageCatalog';
import type { JsonObjectIssue } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { optionalText, toRecord } from './messageObjectValues';

export function emailSignatureMode(value: unknown) {
  const mode = typeof value === 'string' ? value.toUpperCase() : undefined;
  return mode === 'ACCOUNT_DEFAULT' || mode === 'TEMPLATE_CUSTOM' || mode === 'NONE' ? mode : undefined;
}

export function emailAttachmentSource(value: unknown) {
  const source = typeof value === 'string' ? value.toUpperCase() : undefined;
  return source === 'STATIC_FILE' || source === 'CONTEXT_FILE' ? source : undefined;
}

// EmailTemplateConfigurationParser rejects the full ISO control range, including DEL and C1.
export function validAttachmentName(value: unknown) {
  return value == null || (typeof value === 'string' && !/\p{Cc}/u.test(value));
}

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

const formFields = new Set(['providerSendMode', 'providerSmsType', 'globalFrom', 'signName', 'providerSignName', 'email']);

// The channel form writes these values on save. Do not present a second, ignored copy.
export function editableTemplateConfig(source: Record<string, unknown>) {
  return Object.fromEntries(Object.entries(source).filter(([key]) => !formFields.has(key)));
}

export function templateEditorConfigIssue(
  config: Record<string, unknown>, defaultParameters?: readonly string[]
): JsonObjectIssue | undefined {
  const key = Object.keys(config).find(name => formFields.has(name));
  if (key) {
    const section = key === 'email' ? '邮件配置' : '短信渠道';
    return { path: [key], field: 'key', message: `请在${section}中设置 ${key}，并删除此重复配置项` };
  }
  const issue = templateConfigIssue(config);
  if (issue || !defaultParameters || !('providerParameterKeys' in config)) return issue;

  // SmsTemplateInputResolver requires an ordered list of distinct, nonblank names.
  const names = config.providerParameterKeys;
  const path = ['providerParameterKeys'];
  if (!Array.isArray(names) || names.some(name => typeof name !== 'string')) {
    return { path, field: 'key', message: 'providerParameterKeys 必须是字符串数组' };
  }
  if (!names.length && defaultParameters.length) {
    return { path, field: 'key', message: '请填写供应商参数名，或删除此配置项按模板变量顺序生成' };
  }
  const seen = new Set<string>();
  for (const [index, name] of names.entries()) {
    if (!name.trim() || seen.has(name)) {
      const message = name.trim() ? '供应商参数名不能重复' : '供应商参数名不能为空';
      return { path: [...path, index], field: 'value', message };
    }
    seen.add(name);
  }
}

export function inactiveTemplateConfigKeys(values: Fields) {
  const keys = new Set<string>();
  if (!values.channels.includes('INBOX')) keys.add('actionPayload');
  if (!values.channels.includes('EMAIL')) keys.add('email');
  if (!values.channels.includes('SMS')) {
    smsConfigKeys.forEach(key => keys.add(key));
  } else if (values.smsRegion === 'HONG_KONG') {
    keys.add('providerParameterKeys');
    keys.add('signName');
    keys.add('providerRoute');
  } else {
    internationalKeys.forEach(key => keys.add(key));
    if (values.providerSendMode === 'DIRECT_CONTENT') keys.add('providerParameterKeys');
  }
  return keys;
}

export function buildTemplateChannelConfig(
  source: Record<string, unknown>,
  values: Fields,
  parameterKeys: string[]
) {
  const config = { ...source };
  let providerTemplateId: string | undefined;
  delete config.providerSignName;
  for (const key of inactiveTemplateConfigKeys(values)) delete config[key];

  if (values.channels.includes('SMS')) {
    if (values.smsRegion === 'HONG_KONG') {
      config.providerSendMode = 'DIRECT_CONTENT';
      config.providerSmsType = optionalText(values.providerSmsType) ?? 'OTP';
      config.globalFrom = optionalText(values.globalFrom);
    } else {
      config.signName = optionalText(values.signName);
      config.providerSendMode = values.providerSendMode || 'TEMPLATE_CODE';
      if (config.providerSendMode === 'TEMPLATE_CODE') {
        providerTemplateId = optionalText(values.providerTemplateId);
        if (!Array.isArray(config.providerParameterKeys)) config.providerParameterKeys = parameterKeys;
      }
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
