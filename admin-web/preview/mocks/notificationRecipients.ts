import { normalizeFixedRecipientsConfig } from '../../../packages/platform-console/src/features/messages/notificationRecipientModel';
import type { RecipientStrategyBinding } from '../../../packages/platform-console/src/shared/api/notificationApi';
import type { Directory } from './directory';
import { MockFailure, type Fields } from './runtime';

const channels = ['INBOX', 'EMAIL'];
export const taskFields = [
  { fieldName: 'ownerId', description: '任务负责人' },
  { fieldName: 'creatorId', description: '任务创建人' }
].map((field) => ({ ...field, fieldType: 'STRING', required: true, conditionAllowed: true, templateAllowed: true }));
export const taskSample: Fields = { ownerId: '1001', creatorId: '1002' };
export const lookups = [
  {
    lookupKey: 'task',
    displayName: '任务参与人',
    sourceModule: 'async-task',
    supportedBizTypes: ['task'],
    fields: taskFields.map((field) => ({
      fieldKey: field.fieldName,
      displayName: field.description,
      recipientType: 'SYS_USER',
      supportedChannels: channels,
      required: true
    }))
  }
];

export function estimate(directory: Directory, body: Fields) {
  const audience = directory.audience(body.configPayload as Fields);
  const samples = audience.slice(0, 5).map((user) => ({
    displayNameMasked: user.displayName.slice(0, 1) + '*',
    primaryOrgName: user.primaryOrganization?.orgName
  }));
  return {
    strategyType: body.strategyType,
    totalCount: audience.length,
    truncated: samples.length < audience.length,
    samples
  };
}

type Target = { recipientType: string; recipientId: string; channels: string[] };
function targets(strategy: RecipientStrategyBinding, directory: Directory, variables: Fields): Target[] {
  const { strategyType, configPayload: config = {}, channels } = strategy;
  switch (strategyType) {
    case 'VERIFICATION_CHALLENGE_RECIPIENT':
      // The debug trigger is not a persisted verification challenge.
      return [];
    case 'IAM_AUDIENCE':
      return directory
        .audience(config)
        .map((user) => ({ recipientType: 'SYS_USER', recipientId: user.userId, channels }));
    case 'FIXED_RECIPIENTS':
      return normalizeFixedRecipientsConfig(config).recipients;
    case 'TASK_OWNER':
      return [{ recipientType: 'SYS_USER', recipientId: String(taskSample.ownerId), channels }];
    case 'BIZ_REFERENCE_RECIPIENT': {
      if (config.lookupKey !== 'task') throw new MockFailure('请指定业务对象');
      return (config.recipients as { fieldKey: string; channels: string[] }[])
        .filter((r) => taskSample[r.fieldKey])
        .map((r) => ({ recipientType: 'SYS_USER', recipientId: String(taskSample[r.fieldKey]), channels: r.channels }));
    }
    case 'TRIGGER_FIELD_RECIPIENT': {
      const id = variables[String(config.recipientIdField)];
      return id ? [{ recipientType: String(config.recipientType), recipientId: String(id), channels }] : [];
    }
    default:
      throw new MockFailure('请选择有效的收件人策略');
  }
}

function address(recipientType: string, recipientId: string) {
  if (recipientType === 'EMAIL_ADDRESS' || recipientType === 'PHONE_NUMBER') {
    const suffix =
      recipientType === 'EMAIL_ADDRESS' ? (recipientId.match(/@[^@]+$/)?.[0] ?? '') : recipientId.slice(-2);
    return { recipientType, recipientAddressMask: recipientId.slice(0, 1) + '***' + suffix };
  }
  return { recipientType, recipientId };
}

// TriggerFieldRecipientStrategyResolver reads the submitted variables, even in a dry run.
function triggerFieldFailure(strategy: RecipientStrategyBinding, variables: Fields) {
  const config = strategy.configPayload ?? {};
  const field = String(config.recipientIdField);
  const present = (key: string) => {
    const value = variables[key];
    return typeof value === 'string' && value.trim() !== '';
  };
  if (!present(field)) return 'TRIGGER_FIELD_RECIPIENT_FIELD_MISSING: trigger recipient field is missing: ' + field;
  if (!['EMAIL_ADDRESS', 'PHONE_NUMBER'].includes(String(config.recipientType)) || config.directAddressAllowed) return;
  const keys = config.recipientAddressHashField
    ? [String(config.recipientAddressHashField)]
    : [field + 'Hash', field + 'AddressHash', 'recipientHash', 'addressHash'];
  if (!keys.some(present))
    return 'TRIGGER_FIELD_RECIPIENT_HASH_FIELD_MISSING: trigger recipient address hash field is missing for: ' + field;
}

export function resolveRecipients(
  directory: Directory,
  strategies: RecipientStrategyBinding[],
  body: Fields,
  templates: { channel: string; render?: (phone?: string) => Fields }[]
) {
  const unique = new Map<string, Fields>();
  const diagnostics = strategies.map((strategy) => {
    const applicable = templates.filter(({ channel }) => strategy.channels.some((c) => c === channel));
    if (!applicable.length)
      return {
        strategyType: strategy.strategyType,
        status: 'SKIPPED',
        resolvedCount: 0,
        detail: 'skipped for current template channels'
      };
    const variables = (body.variables as Fields) ?? {};
    if (strategy.strategyType === 'TRIGGER_FIELD_RECIPIENT') {
      const detail = triggerFieldFailure(strategy, variables);
      if (detail) return { strategyType: strategy.strategyType, status: 'FAILED', resolvedCount: 0, detail };
    }
    const resolved = targets(strategy, directory, variables);
    if (!resolved.length) {
      if (strategy.required && applicable.some((template) => template.render))
        throw new MockFailure('未找到符合条件的收件人');
      return {
        strategyType: strategy.strategyType,
        status: 'EMPTY',
        resolvedCount: 0,
        detail: '干跑未解析到收件人（如验证码策略需要真实 challengeId）'
      };
    }
    for (const { channel, render } of applicable) {
      if (!render) continue;
      for (const { recipientType, recipientId, channels } of resolved) {
        if (!channels.includes(channel)) continue;
        unique.set([channel, recipientType, recipientId].join(':'), {
          ...render(recipientType === 'PHONE_NUMBER' ? recipientId : undefined),
          ...address(recipientType, recipientId)
        });
      }
    }
    return { strategyType: strategy.strategyType, status: 'RESOLVED', resolvedCount: resolved.length };
  });
  return { diagnostics, messages: [...unique.values()] };
}

// Trial sends override the recipient only for this request. Never echo an unmasked address in the receipt.
export function testTarget(
  channel: unknown,
  enabled: (channel: unknown, id: unknown) => Fields,
  selected: Fields = {}
) {
  if (channel === 'INBOX') return { description: '当前系统用户', recipient: address('SYS_USER', '1001') };
  if (channel === 'EMAIL' && selected.emailAddress) {
    const email = String(selected.emailAddress);
    const masked = (email.indexOf('@') > 1 ? email[0] : '') + '***' + email.slice(email.indexOf('@'));
    return {
      description: '邮箱 ' + masked,
      recipient: { recipientType: 'EMAIL_ADDRESS', recipientAddressMask: masked }
    };
  }
  if (channel === 'SMS' && selected.phoneNumber) {
    const phone = String(selected.phoneNumber);
    const masked = phone.length > 6 ? phone.slice(0, 4) + '****' + phone.slice(-4) : '****';
    return {
      description: '手机号 ' + masked,
      recipient: { recipientType: 'PHONE_NUMBER', recipientAddressMask: masked }
    };
  }
  if (channel === 'HTTP_CALLBACK' || channel === 'DINGTALK') {
    const account = enabled(channel, selected.channelAccountId);
    return channel === 'HTTP_CALLBACK'
      ? {
          description: 'HTTP 回调 ' + account.accountName,
          recipient: address('HTTP_CALLBACK_TARGET', String(account.id))
        }
      : {
          description: '钉钉群 ' + account.accountName,
          recipient: address('DINGTALK_GROUP', String(account.providerCode))
        };
  }
  throw new MockFailure('请选择测试通道并填写测试收件人');
}
