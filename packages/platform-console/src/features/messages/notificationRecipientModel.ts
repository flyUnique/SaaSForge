import type {
  MessageChannel,
  MessageRecipientType,
  RecipientLookupDefinition,
  RecipientLookupFieldDefinition,
  RecipientStrategyDefinition,
  TriggerFieldDefinition,
  TriggerDefinition
} from '../../shared/api/notificationApi';
import { channelLabel, channelOptions, recipientTypeLabel } from './messageCatalog';
import {
  defaultTriggerFieldRecipientConfig,
  normalizeTriggerFieldRecipientConfig,
  triggerFields
} from './triggerDefinitionFields';
import type { TriggerFieldRecipientType, TriggerFieldRecipientConfigValue } from './triggerDefinitionFields';
import { optionalText } from './messageObjectValues';

export type SelectOption = {
  label: string;
  value: string;
};

type IamAudienceMode = 'SELECTED' | 'ALL_ACTIVE_USERS';

export type IamAudienceConfigValue = {
  audienceMode: IamAudienceMode;
  userIds: string[];
  roleIds: string[];
  orgIds: string[];
  includeChildOrgs: boolean;
  onlyActiveUsers: boolean;
};

export type FixedRecipientType = Exclude<MessageRecipientType, 'SYS_USER'>;

export type FixedRecipientConfigItem = {
  recipientType: FixedRecipientType;
  recipientId: string;
  channels: MessageChannel[];
};

type FixedRecipientsConfigValue = {
  recipients: FixedRecipientConfigItem[];
};

export type BizReferenceRecipientConfigItem = {
  fieldKey: string;
  channels: MessageChannel[];
  required: boolean;
};

export type BizReferenceRecipientConfigValue = {
  lookupKey: string;
  recipients: BizReferenceRecipientConfigItem[];
};

export const fixedRecipientTypeOptions: Array<{ label: string; value: FixedRecipientType }> = [
  { label: '客户', value: 'CUSTOMER' },
  { label: '外部主体', value: 'EXTERNAL_SUBJECT' },
  { label: '邮箱地址', value: 'EMAIL_ADDRESS' },
  { label: '手机号', value: 'PHONE_NUMBER' },
  { label: '钉钉群', value: 'DINGTALK_GROUP' },
  { label: 'HTTP 回调目标', value: 'HTTP_CALLBACK_TARGET' }
];

export const triggerFieldRecipientTypeOptions: Array<{ label: string; value: TriggerFieldRecipientType }> = [
  { label: '系统用户', value: 'SYS_USER' },
  { label: '客户', value: 'CUSTOMER' },
  { label: '外部主体', value: 'EXTERNAL_SUBJECT' },
  { label: '邮箱地址', value: 'EMAIL_ADDRESS' },
  { label: '手机号', value: 'PHONE_NUMBER' }
];

export type RecipientStrategyFormItem = {
  strategyType: string;
  channels: MessageChannel[];
  required: boolean;
  configPayload: Record<string, unknown>;
};

export function fieldNameFilterOption(inputValue: string, option?: SelectOption) {
  const normalizedInput = inputValue.toLowerCase();
  return (
    option?.value.toLowerCase().includes(normalizedInput) ||
    option?.label.toLowerCase().includes(normalizedInput) ||
    false
  );
}

export function isIamAudienceDefinition(definition?: RecipientStrategyDefinition) {
  return definition?.strategyType === 'IAM_AUDIENCE' || definition?.configUiSchema?.editor === 'IAM_AUDIENCE';
}

export function isFixedRecipientsDefinition(definition?: RecipientStrategyDefinition) {
  return definition?.strategyType === 'FIXED_RECIPIENTS' || definition?.configUiSchema?.editor === 'FIXED_RECIPIENTS';
}

export function isBizReferenceRecipientDefinition(definition?: RecipientStrategyDefinition) {
  return (
    definition?.strategyType === 'BIZ_REFERENCE_RECIPIENT' ||
    definition?.configUiSchema?.editor === 'BIZ_REFERENCE_RECIPIENT'
  );
}

export function isTriggerFieldRecipientDefinition(definition?: RecipientStrategyDefinition) {
  return (
    definition?.strategyType === 'TRIGGER_FIELD_RECIPIENT' ||
    definition?.configUiSchema?.editor === 'TRIGGER_FIELD_RECIPIENT'
  );
}

function cloneConfigPayload(value: Record<string, unknown>) {
  return JSON.parse(JSON.stringify(value)) as Record<string, unknown>;
}

export function defaultRecipientStrategyConfig(
  definition?: RecipientStrategyDefinition,
  triggerDefinition?: TriggerDefinition,
  recipientLookups: RecipientLookupDefinition[] = [],
  bizType?: string
) {
  if (isBizReferenceRecipientDefinition(definition)) {
    return bizReferenceRecipientConfigPayload(
      defaultBizReferenceRecipientConfig(applicableBizReferenceLookups(recipientLookups, triggerDefinition, bizType)),
      recipientLookups,
      triggerDefinition,
      bizType,
      false
    );
  }
  if (isTriggerFieldRecipientDefinition(definition)) {
    return triggerFieldRecipientConfigPayload(defaultTriggerFieldRecipientConfig(), false);
  }
  return cloneConfigPayload(definition?.defaultConfigPayload ?? {});
}

export function defaultRecipientStrategyChannels(
  definition?: RecipientStrategyDefinition,
  configPayload?: Record<string, unknown>,
  recipientLookups: RecipientLookupDefinition[] = [],
  triggerDefinition?: TriggerDefinition,
  bizType?: string
): MessageChannel[] {
  if (isBizReferenceRecipientDefinition(definition)) {
    return bizReferenceRecipientChannels(configPayload ?? {}, recipientLookups, triggerDefinition, bizType);
  }
  if (isTriggerFieldRecipientDefinition(definition)) {
    const config = normalizeTriggerFieldRecipientConfig(configPayload ?? {});
    return triggerFieldRecipientChannels(config.recipientType);
  }
  return definition?.defaultChannels && definition.defaultChannels.length > 0 ? definition.defaultChannels : [];
}

export function defaultBizReferenceRecipientConfig(
  recipientLookups: RecipientLookupDefinition[],
  lookupKey?: string
): BizReferenceRecipientConfigValue {
  const lookup = findBizReferenceLookup(recipientLookups, lookupKey) ?? recipientLookups[0];
  const field = lookup?.fields[0];
  return {
    lookupKey: lookup?.lookupKey ?? optionalText(lookupKey) ?? '',
    recipients: field
      ? [
          {
            fieldKey: field.fieldKey,
            channels: field.supportedChannels,
            required: field.required
          }
        ]
      : []
  };
}

export function normalizeBizReferenceRecipientConfig(
  value: Record<string, unknown>,
  recipientLookups: RecipientLookupDefinition[]
): BizReferenceRecipientConfigValue {
  const rawLookupKey = typeof value.lookupKey === 'string' ? optionalText(value.lookupKey) : undefined;
  const selectedLookup = rawLookupKey ? findBizReferenceLookup(recipientLookups, rawLookupKey) : recipientLookups[0];
  if (!selectedLookup) {
    return {
      lookupKey: rawLookupKey ?? '',
      recipients: []
    };
  }
  const rawRecipients = Array.isArray(value.recipients) ? value.recipients : [];
  const recipients = rawRecipients.flatMap((rawItem) => normalizeBizReferenceRecipientItem(rawItem, selectedLookup));
  if (recipients.length > 0) {
    return {
      lookupKey: selectedLookup.lookupKey,
      recipients
    };
  }
  return defaultBizReferenceRecipientConfig(recipientLookups, selectedLookup.lookupKey);
}

function normalizeBizReferenceRecipientItem(
  value: unknown,
  lookup: RecipientLookupDefinition
): BizReferenceRecipientConfigItem[] {
  if (!value || typeof value !== 'object') {
    return [];
  }
  const raw = value as Record<string, unknown>;
  const fieldKey = typeof raw.fieldKey === 'string' ? optionalText(raw.fieldKey) : undefined;
  const field = fieldKey ? findBizReferenceField(lookup, fieldKey) : undefined;
  if (!field) {
    return [];
  }
  const channels = normalizeBizReferenceRecipientChannels(raw.channels, field);
  return [
    {
      fieldKey: field.fieldKey,
      channels,
      required: typeof raw.required === 'boolean' ? raw.required : field.required
    }
  ];
}

function normalizeBizReferenceRecipientChannels(
  value: unknown,
  field: RecipientLookupFieldDefinition
): MessageChannel[] {
  const channels = Array.isArray(value)
    ? value.filter((item): item is MessageChannel => isMessageChannel(item) && field.supportedChannels.includes(item))
    : [];
  return Array.isArray(value) ? [...new Set(channels)] : field.supportedChannels;
}

export function bizReferenceRecipientConfigPayload(
  value: Record<string, unknown> | BizReferenceRecipientConfigValue,
  recipientLookups: RecipientLookupDefinition[],
  triggerDefinition: TriggerDefinition | undefined,
  bizType: string | undefined,
  validate: boolean
): Record<string, unknown> {
  const applicableLookups = applicableBizReferenceLookups(recipientLookups, triggerDefinition, bizType);
  const config = normalizeBizReferenceRecipientConfig(value as Record<string, unknown>, applicableLookups);
  const lookup = findBizReferenceLookup(applicableLookups, config.lookupKey);
  if (validate && !lookup) {
    throw new Error('biz-reference-recipient-lookup-empty');
  }
  if (validate && config.recipients.length === 0) {
    throw new Error('biz-reference-recipient-fields-empty');
  }
  return {
    lookupKey: config.lookupKey,
    recipients: config.recipients.map((recipient) => ({
      fieldKey: recipient.fieldKey,
      channels: recipient.channels,
      required: recipient.required
    }))
  };
}

function bizReferenceRecipientChannels(
  value: Record<string, unknown>,
  recipientLookups: RecipientLookupDefinition[],
  triggerDefinition: TriggerDefinition | undefined,
  bizType: string | undefined
): MessageChannel[] {
  const config = normalizeBizReferenceRecipientConfig(
    value,
    applicableBizReferenceLookups(recipientLookups, triggerDefinition, bizType)
  );
  return [...new Set(config.recipients.flatMap((recipient) => recipient.channels))];
}

export function applicableBizReferenceLookups(
  recipientLookups: RecipientLookupDefinition[],
  triggerDefinition?: TriggerDefinition,
  bizType?: string
) {
  const normalizedBizType = optionalText(bizType) ?? triggerDefinition?.defaultBizType;
  if (!normalizedBizType) {
    return recipientLookups;
  }
  return recipientLookups.filter(
    (lookup) => lookup.supportedBizTypes.length === 0 || lookup.supportedBizTypes.includes(normalizedBizType)
  );
}

export function findBizReferenceLookup(recipientLookups: RecipientLookupDefinition[], lookupKey?: string) {
  const normalizedLookupKey = optionalText(lookupKey);
  return normalizedLookupKey ? recipientLookups.find((lookup) => lookup.lookupKey === normalizedLookupKey) : undefined;
}

export function findBizReferenceField(lookup: RecipientLookupDefinition | undefined, fieldKey: string) {
  return lookup?.fields.find((field) => field.fieldKey === fieldKey);
}

export function firstUnusedBizReferenceField(
  lookup: RecipientLookupDefinition | undefined,
  recipients: BizReferenceRecipientConfigItem[]
) {
  if (!lookup) {
    return undefined;
  }
  const usedFieldKeys = new Set(recipients.map((recipient) => recipient.fieldKey));
  return lookup.fields.find((field) => !usedFieldKeys.has(field.fieldKey));
}

export function bizReferenceFieldOptions(lookup: RecipientLookupDefinition | undefined): SelectOption[] {
  return (
    lookup?.fields.map((field) => ({
      label: `${field.displayName} (${field.fieldKey})`,
      value: field.fieldKey
    })) ?? []
  );
}

export function bizReferenceFieldChannelOptions(field: RecipientLookupFieldDefinition | undefined) {
  return field
    ? channelOptions
        .filter((option) => field.supportedChannels.includes(option.value))
        .map((option) => ({
          label: option.label,
          value: option.value
        }))
    : [];
}

export function bizReferenceFieldInfoText(field: RecipientLookupFieldDefinition) {
  return [
    `业务对象字段：${field.displayName} (${field.fieldKey})`,
    `${recipientTypeLabel(field.recipientType)} (${field.recipientType})`,
    field.supportedChannels.map(channelLabel).join('/'),
    field.required ? '必填' : '可选',
    field.description
  ]
    .filter(Boolean)
    .join(' · ');
}

function isMessageChannel(value: unknown): value is MessageChannel {
  return value === 'INBOX' || value === 'EMAIL' || value === 'SMS' || value === 'DINGTALK' || value === 'HTTP_CALLBACK';
}

export function triggerRecipientFieldIssue(field: string) {
  if (!field) return '请填写收件人 ID 变量名';
  if (!/^[A-Za-z][A-Za-z0-9_]{0,63}$/.test(field)) {
    return '变量名须以字母开头，只能包含字母、数字和下划线，最多 64 个字符';
  }
}

export function triggerFieldRecipientConfigPayload(
  value: Record<string, unknown> | TriggerFieldRecipientConfigValue,
  validate: boolean
) {
  const config = normalizeTriggerFieldRecipientConfig(value as Record<string, unknown>);
  const issue = triggerRecipientFieldIssue(config.recipientIdField);
  if (validate && issue) throw new Error(issue);
  const payload: Record<string, unknown> = {
    recipientType: config.recipientType,
    recipientIdField: config.recipientIdField
  };
  if (
    config.directAddressAllowed &&
    (config.recipientType === 'EMAIL_ADDRESS' || config.recipientType === 'PHONE_NUMBER')
  ) {
    payload.directAddressAllowed = true;
  }
  return payload;
}

export function isTriggerAddressRecipientType(recipientType: TriggerFieldRecipientType) {
  return recipientType === 'EMAIL_ADDRESS' || recipientType === 'PHONE_NUMBER';
}

export function triggerRecipientFieldOptions(triggerDefinition?: TriggerDefinition) {
  return triggerRecipientIdFields(triggerDefinition).map((field) => ({
    label: triggerFieldInfoText(field),
    value: field.fieldName
  }));
}

function triggerRecipientIdFields(triggerDefinition?: TriggerDefinition): TriggerFieldDefinition[] {
  return triggerFields(triggerDefinition).filter((field) => !isAuxiliaryRecipientField(field.fieldName));
}

export function triggerRecipientIdFieldInfo(triggerDefinition: TriggerDefinition | undefined, fieldName: string) {
  const field = triggerRecipientIdFields(triggerDefinition).find((item) => item.fieldName === fieldName);
  if (field) {
    return `事件 payload：${triggerFieldInfoText(field)}`;
  }
  if (fieldName) {
    return '该字段未在触发定义中声明，请核对配置';
  }
  return '选择触发定义声明的事件 payload 字段';
}

function triggerFieldInfoText(field: TriggerFieldDefinition) {
  return [field.fieldName, field.fieldType, field.required ? '必填' : '可选', field.description]
    .filter(Boolean)
    .join(' · ');
}

function isAuxiliaryRecipientField(fieldName: string) {
  return /(?:Hash|Mask)$/.test(fieldName);
}

function triggerFieldRecipientChannels(recipientType: TriggerFieldRecipientType): MessageChannel[] {
  if (recipientType === 'EMAIL_ADDRESS') {
    return ['EMAIL'];
  }
  if (recipientType === 'PHONE_NUMBER') {
    return ['SMS'];
  }
  return ['INBOX'];
}

export function normalizeIamAudienceConfig(value: Record<string, unknown>): IamAudienceConfigValue {
  const audienceMode = value.audienceMode === 'ALL_ACTIVE_USERS' ? 'ALL_ACTIVE_USERS' : 'SELECTED';
  return {
    audienceMode,
    userIds: idList(value.userIds),
    roleIds: idList(value.roleIds),
    orgIds: idList(value.orgIds),
    includeChildOrgs: typeof value.includeChildOrgs === 'boolean' ? value.includeChildOrgs : true,
    onlyActiveUsers: true
  };
}

function normalizeIamAudienceConfigPayload(value: Record<string, unknown> | IamAudienceConfigValue) {
  return iamAudienceConfigPayload(value, true);
}

export function iamAudienceConfigPayload(value: Record<string, unknown> | IamAudienceConfigValue, validate: boolean) {
  const config = normalizeIamAudienceConfig(value as Record<string, unknown>);
  if (config.audienceMode === 'ALL_ACTIVE_USERS') {
    return {
      audienceMode: 'ALL_ACTIVE_USERS',
      userIds: [],
      roleIds: [],
      orgIds: [],
      includeChildOrgs: config.includeChildOrgs,
      onlyActiveUsers: true
    };
  }
  if (validate && config.userIds.length === 0 && config.roleIds.length === 0 && config.orgIds.length === 0) {
    throw new Error('iam-audience-empty');
  }
  return {
    audienceMode: 'SELECTED',
    userIds: config.userIds,
    roleIds: config.roleIds,
    orgIds: config.orgIds,
    includeChildOrgs: config.includeChildOrgs,
    onlyActiveUsers: true
  };
}

function idList(value: unknown) {
  if (!Array.isArray(value)) {
    return [];
  }
  return value.map((item) => String(item).trim()).filter(Boolean);
}

export function normalizeFixedRecipientsConfig(value: Record<string, unknown>): FixedRecipientsConfigValue {
  const recipients = Array.isArray(value.recipients) ? value.recipients : [];
  return {
    recipients: recipients.flatMap((item) => {
      if (!item || typeof item !== 'object' || Array.isArray(item)) {
        return [];
      }
      const raw = item as Record<string, unknown>;
      const recipientType = fixedRecipientType(raw.recipientType);
      return [
        {
          recipientType,
          recipientId: typeof raw.recipientId === 'string' ? raw.recipientId : '',
          channels: fixedRecipientChannelList(raw.channels, recipientType)
        }
      ];
    })
  };
}

function normalizeFixedRecipientsConfigPayload(value: Record<string, unknown>) {
  const config = normalizeFixedRecipientsConfig(value);
  return fixedRecipientsConfigPayload(config, true);
}

export function fixedRecipientsConfigPayload(
  config: FixedRecipientsConfigValue,
  validate: boolean
): Record<string, unknown> {
  if (validate && config.recipients.length === 0) {
    throw new Error('fixed-recipients-empty');
  }
  return {
    recipients: config.recipients.map((recipient) => {
      const recipientId = recipient.recipientId.trim();
      if (validate && !recipientId) {
        throw new Error('fixed-recipient-id-empty');
      }
      return {
        recipientType: recipient.recipientType,
        recipientId,
        channels: recipient.channels
      };
    })
  };
}

// A missing list uses the defaults. An explicitly cleared list must stay empty until corrected.
export function recipientChannelIssue(
  definition: RecipientStrategyDefinition | undefined,
  payload: Record<string, unknown> | undefined,
  selected: MessageChannel[] = []
) {
  if (isTriggerFieldRecipientDefinition(definition)) {
    const { recipientType } = normalizeTriggerFieldRecipientConfig(payload ?? {});
    if (!triggerFieldRecipientChannels(recipientType).some(channel => selected.includes(channel))) {
      return '请为当前收件人类型选择匹配的渠道';
    }
    return;
  }
  if (!isFixedRecipientsDefinition(definition) && !isBizReferenceRecipientDefinition(definition)) return;
  if (!Array.isArray(payload?.recipients)) return;
  for (const [index, recipient] of payload.recipients.entries()) {
    const channels = recipient?.channels;
    if (!Array.isArray(channels)) continue;
    if (!channels.length) return '请补全第 ' + (index + 1) + ' 位收件人的渠道';
    if (channels.some(channel => !selected.includes(channel))) return '策略渠道必须包含每位收件人的渠道';
  }
}

export function fixedRecipientChannels(value: Record<string, unknown>): MessageChannel[] {
  const channels = new Set<MessageChannel>();
  normalizeFixedRecipientsConfig(value).recipients.forEach((recipient) => {
    recipient.channels.forEach((channel) => channels.add(channel));
  });
  return channelOptions.map((option) => option.value).filter((channel) => channels.has(channel));
}

function fixedRecipientType(value: unknown): FixedRecipientType {
  return fixedRecipientTypeOptions.some((option) => option.value === value)
    ? (value as FixedRecipientType)
    : (() => {
        throw new Error('不支持的收件人类型');
      })();
}

export function fixedRecipientUsesSelect(recipientType: FixedRecipientType) {
  return recipientType === 'DINGTALK_GROUP' || recipientType === 'HTTP_CALLBACK_TARGET';
}

export function fixedRecipientDefaultChannels(recipientType: FixedRecipientType): MessageChannel[] {
  if (recipientType === 'HTTP_CALLBACK_TARGET') return ['HTTP_CALLBACK'];
  if (recipientType === 'EMAIL_ADDRESS') {
    return ['EMAIL'];
  }
  if (recipientType === 'PHONE_NUMBER') {
    return ['SMS'];
  }
  if (recipientType === 'DINGTALK_GROUP') {
    return ['DINGTALK'];
  }
  return ['INBOX'];
}

export function fixedRecipientChannelOptions(recipientType: FixedRecipientType) {
  const supportedChannels = fixedRecipientDefaultChannels(recipientType);
  return channelOptions.filter((option) => supportedChannels.includes(option.value));
}

function fixedRecipientChannelList(value: unknown, recipientType: FixedRecipientType): MessageChannel[] {
  const supportedChannels = fixedRecipientDefaultChannels(recipientType);
  if (!Array.isArray(value)) {
    return supportedChannels;
  }
  const channels = value.filter(
    (channel): channel is MessageChannel =>
      typeof channel === 'string' && supportedChannels.includes(channel as MessageChannel)
  );
  return channels;
}

export function recommendedStrategyLabels(
  triggerDefinition: TriggerDefinition,
  recipientStrategies: RecipientStrategyDefinition[]
) {
  const selectableStrategies = filterRecipientStrategiesForTrigger(recipientStrategies, triggerDefinition);
  return triggerRecommendedStrategyTypes(triggerDefinition)
    .flatMap((strategyType) => {
      const strategy = selectableStrategies.find((item) => item.strategyType === strategyType);
      return strategy ? [strategy.displayName] : [];
    })
    .filter((displayName, index, all) => all.indexOf(displayName) === index);
}

export function triggerRecommendedStrategyTypes(triggerDefinition: TriggerDefinition) {
  return Array.isArray(triggerDefinition.recommendedStrategyTypes) ? triggerDefinition.recommendedStrategyTypes : [];
}

export function filterRecipientStrategiesForTrigger(
  recipientStrategies: RecipientStrategyDefinition[],
  triggerDefinition?: TriggerDefinition
) {
  if (!triggerDefinition) {
    return recipientStrategies;
  }
  const matchedVerificationStrategy = recipientStrategies.find(
    (definition) =>
      isVerificationChallengeRecipientDefinition(definition) &&
      matchesRecipientStrategyTrigger(definition, triggerDefinition)
  );
  if (matchedVerificationStrategy) {
    return [matchedVerificationStrategy];
  }
  return recipientStrategies.filter(
    (definition) =>
      !hasRecipientStrategyTriggerScope(definition) || matchesRecipientStrategyTrigger(definition, triggerDefinition)
  );
}

function isVerificationChallengeRecipientDefinition(definition: RecipientStrategyDefinition) {
  return definition.strategyType === 'VERIFICATION_CHALLENGE_RECIPIENT';
}

function hasRecipientStrategyTriggerScope(definition: RecipientStrategyDefinition) {
  return Array.isArray(definition.applicableTriggers) && definition.applicableTriggers.length > 0;
}

function matchesRecipientStrategyTrigger(
  definition: RecipientStrategyDefinition,
  triggerDefinition: TriggerDefinition
) {
  if (!hasRecipientStrategyTriggerScope(definition)) {
    return false;
  }
  return definition.applicableTriggers.some(
    (trigger) =>
      trigger.kind === triggerDefinition.kind &&
      trigger.code === triggerDefinition.code &&
      (trigger.schemaVersion == null || trigger.schemaVersion === triggerDefinition.schemaVersion) &&
      (trigger.outcome ?? '') === (triggerDefinition.outcome ?? '')
  );
}

export function parseRecipientStrategies(value: string) {
  try {
    const parsed = JSON.parse(value) as unknown;
    if (!Array.isArray(parsed)) {
      return [];
    }
    return parsed.flatMap((item) => {
      if (!item || typeof item !== 'object') {
        return [];
      }
      const raw = item as Record<string, unknown>;
      const strategyType = raw.strategyType;
      if (typeof strategyType !== 'string' || !strategyType.trim()) {
        return [];
      }
      const channels = Array.isArray(raw.channels)
        ? raw.channels.filter((channel): channel is MessageChannel => typeof channel === 'string')
        : [];
      const configPayload =
        raw.configPayload && typeof raw.configPayload === 'object' && !Array.isArray(raw.configPayload)
          ? (raw.configPayload as Record<string, unknown>)
          : {};
      return [
        {
          strategyType,
          channels: channels.length > 0 ? channels : (['SMS'] as MessageChannel[]),
          required: raw.required !== false,
          configPayload
        }
      ];
    });
  } catch {
    return [];
  }
}

export function recipientStrategyPayload(
  item: RecipientStrategyFormItem,
  definition: RecipientStrategyDefinition | undefined,
  recipientLookups: RecipientLookupDefinition[],
  selectedTrigger: TriggerDefinition | undefined,
  bizType: string | undefined,
  readCustomConfig: () => Record<string, unknown> | undefined
) {
  let configPayload = item.configPayload ?? {};
  if (isIamAudienceDefinition(definition)) {
    configPayload = normalizeIamAudienceConfigPayload(configPayload);
  } else if (isFixedRecipientsDefinition(definition)) {
    configPayload = normalizeFixedRecipientsConfigPayload(configPayload);
  } else if (isBizReferenceRecipientDefinition(definition)) {
    configPayload = bizReferenceRecipientConfigPayload(configPayload, recipientLookups, selectedTrigger, bizType, true);
  } else if (isTriggerFieldRecipientDefinition(definition)) {
    configPayload = triggerFieldRecipientConfigPayload(configPayload, true);
  } else {
    configPayload = readCustomConfig() ?? configPayload;
  }
  return {
    strategyType: item.strategyType,
    channels: isBizReferenceRecipientDefinition(definition)
      ? defaultRecipientStrategyChannels(definition, configPayload, recipientLookups, selectedTrigger, bizType)
      : item.channels,
    required: item.required,
    configPayload
  };
}
