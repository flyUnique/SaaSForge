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

export function resolveRecipients(
  directory: Directory,
  strategies: RecipientStrategyBinding[],
  rendered: Fields[],
  body: Fields
) {
  const unique = new Map<string, Fields>();
  const diagnostics = strategies.map((strategy) => {
    const resolved = targets(strategy, directory, { ...taskSample, ...(body.variables as Fields) });
    if (strategy.required && resolved.length === 0) throw new MockFailure('未找到符合条件的收件人');
    for (const item of rendered) {
      const channel = String(item.channel);
      if (!strategy.channels.some((c) => c === channel)) continue;
      for (const { recipientType, recipientId, channels } of resolved) {
        if (!channels.includes(channel)) continue;
        unique.set([channel, recipientType, recipientId].join(':'), {
          ...item,
          ...address(recipientType, recipientId)
        });
      }
    }
    return { strategyType: strategy.strategyType, status: 'RESOLVED', resolvedCount: resolved.length };
  });
  return { diagnostics, messages: [...unique.values()] };
}

export function testMessages(rendered: Fields[], testRecipient: Fields = {}) {
  return rendered.map((item) => {
    if (item.channel === 'EMAIL' && testRecipient.emailAddress)
      return { ...item, ...address('EMAIL_ADDRESS', String(testRecipient.emailAddress)) };
    if (item.channel === 'SMS' && testRecipient.phoneNumber)
      return { ...item, ...address('PHONE_NUMBER', String(testRecipient.phoneNumber)) };
    if (item.channel === 'DINGTALK')
      return { ...item, ...address('DINGTALK_GROUP', String(testRecipient.channelAccountId)) };
    return { ...item, ...address('SYS_USER', '1001') };
  });
}
