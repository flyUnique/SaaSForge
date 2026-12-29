import type { TemplateBinding } from '../../../packages/platform-console/src/shared/api/notificationApi';
import {
  emailSignatureMode,
  emailAttachmentSource,
  validAttachmentName
} from '../../../packages/platform-console/src/features/messages/messageTemplateConfig';
import { toRecord } from '../../../packages/platform-console/src/features/messages/messageObjectValues';
import { parseTemplateTestVariableSchema } from '../../../packages/platform-console/src/features/messages/messageTemplateTestModel';
import {
  normalizeTemplateTestVariables,
  TemplateVariableError
} from '../../../packages/platform-console/src/features/messages/templateTestValues';
import { MockFailure, type Fields } from './runtime';

export function templateFields(item: Fields) {
  try {
    return parseTemplateTestVariableSchema(String(item.variablesSchema));
  } catch {
    throw new MockFailure(
      '模板变量定义无效，请检查每个变量的 type 和 required。',
      400,
      'NOTIFICATION_TEMPLATE_SCHEMA_INVALID'
    );
  }
}

export function templateTestChannels(template: Fields, body: Fields) {
  if (body.liveSend && template.status === 'ARCHIVED')
    throw new MockFailure('归档版本仅支持预览', 400, 'NOTIFICATION_TEMPLATE_TEST_ARCHIVED');
  const channels = template.channels as string[];
  if (body.testChannel == null) {
    if (body.liveSend) throw new MockFailure('请选择测试通道', 400, 'NOTIFICATION_TEMPLATE_TEST_CHANNEL_REQUIRED');
    return channels;
  }
  const selected = channels.filter((channel) => channel === body.testChannel);
  if (!selected.length)
    throw new MockFailure('模板不支持所选通道', 400, 'NOTIFICATION_TEMPLATE_TEST_CHANNEL_NOT_SUPPORTED');
  return selected;
}

export function matchesRuleTest(rule: Fields, body: Fields) {
  return ['bizType', 'bizId'].every((key) => {
    const expected = rule[key];
    const actual = String(body[key] ?? '').trim();
    return expected == null || !actual || actual === expected;
  });
}

export function ruleTestBindings(rule: Fields, body: Fields) {
  const bindings = JSON.parse(String(rule.templateBindings)) as TemplateBinding[];
  if (!body.liveSend) return bindings;
  if (rule.status === 'DISABLED')
    throw new MockFailure('已停用的规则仅支持干跑校验', 400, 'NOTIFICATION_RULE_DISABLED');
  if (body.testChannel == null) throw new MockFailure('请选择测试通道', 400, 'NOTIFICATION_RULE_TEST_CHANNEL_REQUIRED');
  const selected = bindings.filter((binding) => binding.channel === body.testChannel);
  if (selected.length !== 1)
    throw new MockFailure('测试通道必须绑定且只能绑定一个模板', 400, 'NOTIFICATION_RULE_TEST_CHANNEL_NOT_BOUND');
  return selected;
}

export function templateTestVariables(item: Fields, variables: unknown) {
  try {
    return normalizeTemplateTestVariables(templateFields(item), toRecord(variables) ?? {});
  } catch (error) {
    if (error instanceof TemplateVariableError) throw new MockFailure(error.message, 400, error.code);
    throw error;
  }
}

function declared(content: unknown, names: Set<string>) {
  return Array.from(String(content ?? '').matchAll(/\{\{([^{}]+)}}/g)).every((match) => names.has(match[1]));
}

function configured(value: unknown): value is string {
  return typeof value === 'string' && Boolean(value.trim());
}

function onlyFields(item: Fields, keys: string[]) {
  return Object.keys(item).every((key) => keys.includes(key));
}

function validImages(value: unknown) {
  if (value == null) return true;
  if (!Array.isArray(value) || value.length > 5) return false;
  const cids = new Set<string>();
  return value.every((entry) => {
    const image = toRecord(entry);
    if (!image || !onlyFields(image, ['cid', 'fileCode'])) return false;
    const cid = image.cid;
    if (!configured(cid) || !/^[A-Za-z0-9._-]{1,80}$/.test(cid) || cids.has(cid) || !configured(image.fileCode))
      return false;
    cids.add(cid);
    return true;
  });
}

function validAttachments(value: unknown, names: Set<string>) {
  if (value == null) return true;
  if (!Array.isArray(value) || value.length > 10) return false;
  return value.every((entry) => {
    const file = toRecord(entry);
    if (
      !file ||
      !onlyFields(file, ['source', 'fileCode', 'variableName', 'displayName', 'required', 'binding']) ||
      !validAttachmentName(file.displayName) ||
      (file.required != null && typeof file.required !== 'boolean')
    )
      return false;
    const source = emailAttachmentSource(file.source);
    if (source === 'STATIC_FILE') return configured(file.fileCode) && file.variableName == null && file.binding == null;
    const binding = toRecord(file.binding);
    return (
      source === 'CONTEXT_FILE' &&
      file.fileCode == null &&
      configured(file.variableName) &&
      names.has(file.variableName) &&
      !!binding &&
      onlyFields(binding, ['bizTypeField', 'bizIdField', 'bizRole']) &&
      configured(binding.bizTypeField) &&
      configured(binding?.bizIdField) &&
      configured(binding?.bizRole)
    );
  });
}

export function validateEmailDefinition(
  item: Fields,
  names = new Set(templateFields(item).map((field) => field.name))
) {
  const config = toRecord(JSON.parse(String(item.configPayload)));
  if (config?.email == null) return;
  const email = toRecord(config.email);
  const signature = toRecord(email?.signature);
  const mode = signature && 'mode' in signature ? emailSignatureMode(signature.mode) : 'NONE';
  const custom = mode === 'TEMPLATE_CUSTOM';
  const validSignature =
    (email?.signature == null || (signature && onlyFields(signature, ['mode', 'contentTemplate', 'inlineImages']))) &&
    (custom
      ? configured(signature?.contentTemplate) &&
        declared(signature.contentTemplate, names) &&
        validImages(signature.inlineImages)
      : (mode === 'ACCOUNT_DEFAULT' || mode === 'NONE') &&
        signature?.contentTemplate == null &&
        (signature?.inlineImages == null || (Array.isArray(signature.inlineImages) && !signature.inlineImages.length)));
  if (
    !email ||
    !onlyFields(email, ['signature', 'inlineImages', 'attachments']) ||
    !validSignature ||
    !validImages(email.inlineImages) ||
    !validAttachments(email.attachments, names)
  )
    throw new MockFailure(
      '邮件配置无效，请检查签名、图片、附件和关联的变量定义。',
      400,
      'EMAIL_TEMPLATE_CONFIG_INVALID'
    );
}

// Drafts can be saved while incomplete. Both publication entries validate before advancing the version.
export function validateTemplatePublication(item: Fields) {
  const names = new Set(templateFields(item).map((field) => field.name));
  if (!declared(item.subjectTemplate, names) || !declared(item.bodyTemplate, names))
    throw new MockFailure(
      '标题或正文引用了未声明的变量，请核对占位符和变量名。',
      400,
      'NOTIFICATION_TEMPLATE_VARIABLE_INVALID'
    );
  validateEmailDefinition(item, names);
}
