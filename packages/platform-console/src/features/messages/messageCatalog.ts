import type {
  MessageChannel,
  MessageChannelAccountStatus,
  MessageContentFormat,
  MessageDeliveryStatus,
  MessageRecipientType,
  MessageTemplateStatus,
  MessageEventRuleStatus,
  MessageType,
  TemplateBinding
} from '../../shared/api/notificationApi';

export type SmsRegion = 'MAINLAND' | 'HONG_KONG';

export type KnownTriggerPreset = {
  key: string;
  label: string;
  triggerKind: 'EVENT' | 'ACTION';
  triggerCode: string;
  triggerSchemaVersion: number;
  ruleCode: string;
  ruleName: string;
  templateCode: string;
  templateName: string;
  channels: MessageChannel[];
  messageType: MessageType;
  languageTag: string;
  smsRegion: SmsRegion;
  recipientStrategyType: string;
  variablesSchema: Record<string, unknown>;
  configPayload: Record<string, unknown>;
  bodyTemplate: string;
  rateLimitSeconds: number;
  rulePreset?: {
    ruleCode?: string;
    ruleName?: string;
    bizType?: string;
    bizId?: string;
    priority?: number;
    templateBindings?: TemplateBinding[];
  };
};

export const channelOptions: Array<{ label: string; value: MessageChannel }> = [
  { label: '站内信', value: 'INBOX' },
  { label: '邮件', value: 'EMAIL' },
  { label: '短信', value: 'SMS' },
  { label: '钉钉群', value: 'DINGTALK' },
  { label: 'HTTP 回调', value: 'HTTP_CALLBACK' }
];

export const messageContentFormatMatrix: Record<
  MessageChannel,
  readonly MessageContentFormat[]
> = {
  INBOX: ['PLAIN_TEXT', 'MARKDOWN'],
  EMAIL: ['PLAIN_TEXT', 'MARKDOWN', 'HTML'],
  SMS: ['PLAIN_TEXT'],
  DINGTALK: ['PLAIN_TEXT', 'MARKDOWN'],
  HTTP_CALLBACK: ['PLAIN_TEXT', 'MARKDOWN', 'HTML']
};

const messageContentFormatOrder: readonly MessageContentFormat[] = [
  'PLAIN_TEXT',
  'MARKDOWN',
  'HTML'
];

export function supportedContentFormats(
  channels: MessageChannel[]
): MessageContentFormat[] {
  if (channels.length === 0) {
    return [...messageContentFormatOrder];
  }
  return messageContentFormatOrder.filter((format) =>
    channels.every((channel) =>
      messageContentFormatMatrix[channel].includes(format)
    )
  );
}

export const externalChannelOptions: Array<{
  label: string;
  value: Exclude<MessageChannel, 'INBOX'>;
}> = [
  { label: '邮件', value: 'EMAIL' },
  { label: '短信', value: 'SMS' },
  { label: '钉钉群', value: 'DINGTALK' },
  { label: 'HTTP 回调', value: 'HTTP_CALLBACK' }
];

export const messageTypeOptions: Array<{ label: string; value: MessageType }> =
  [
    { label: '交易通知', value: 'TRANSACTIONAL' },
    { label: '合规通知', value: 'COMPLIANCE' },
    { label: '安全通知', value: 'SECURITY' },
    { label: '验证码', value: 'VERIFICATION' },
    { label: '运营通知', value: 'OPERATIONS' }
  ];

export const statusOptions: Array<{
  label: string;
  value: MessageTemplateStatus;
}> = [
  { label: '草稿', value: 'DRAFT' },
  { label: '已发布', value: 'PUBLISHED' },
  { label: '已归档', value: 'ARCHIVED' }
];

export const eventRuleStatusOptions = [
  { label: '未发布', value: 'DRAFT' },
  { label: '已启用', value: 'ENABLED' as const },
  { label: '已停用', value: 'DISABLED' as const },
  { label: '已撤回', value: 'WITHDRAWN' as const }
];

export const channelAccountStatusOptions: Array<{
  label: string;
  value: MessageChannelAccountStatus;
}> = [
  { label: '已启用', value: 'ENABLED' },
  { label: '已停用', value: 'DISABLED' }
];

export const deliveryStatusOptions: Array<{
  label: string;
  value: MessageDeliveryStatus;
}> = [
  { label: '待发送', value: 'PENDING' },
  { label: '发送中', value: 'SENDING' },
  { label: '已发送', value: 'SENT' },
  { label: '已送达', value: 'DELIVERED' },
  { label: '已读', value: 'READ' },
  { label: '重试中', value: 'RETRYING' },
  { label: '失败', value: 'FAILED' },
  { label: '已取消', value: 'CANCELLED' },
  { label: '已抑制', value: 'SUPPRESSED' },
  { label: '结果未知', value: 'UNKNOWN' }
];

export const recipientTypeOptions: Array<{
  label: string;
  value: MessageRecipientType;
}> = [
  { label: '系统用户', value: 'SYS_USER' },
  { label: '客户', value: 'CUSTOMER' },
  { label: '外部主体', value: 'EXTERNAL_SUBJECT' },
  { label: '邮箱地址', value: 'EMAIL_ADDRESS' },
  { label: '手机号', value: 'PHONE_NUMBER' },
  { label: '钉钉群', value: 'DINGTALK_GROUP' },
  { label: 'HTTP 回调目标', value: 'HTTP_CALLBACK_TARGET' }
];

export const languageTagOptions = [
  { label: '简体中文 (zh-CN)', value: 'zh-CN' },
  { label: '繁体中文 (zh-HK)', value: 'zh-HK' },
  { label: 'English (en-US)', value: 'en-US' }
];

export const triggerKindOptions = [
  { label: '领域事件', value: 'EVENT' as const },
  { label: '动作结果', value: 'ACTION' as const }
];

export const smsProviderSendModeOptions = [
  { label: '供应商模板码 (TEMPLATE_CODE)', value: 'TEMPLATE_CODE' },
  { label: '直发正文 (DIRECT_CONTENT)', value: 'DIRECT_CONTENT' }
];

export const smsRegionOptions: Array<{ label: string; value: SmsRegion }> = [
  { label: '中国大陆', value: 'MAINLAND' },
  { label: '香港', value: 'HONG_KONG' }
];

export function inferSmsRegion(config: Record<string, unknown>): SmsRegion {
  if (config.providerSendMode === 'DIRECT_CONTENT') {
    return 'HONG_KONG';
  }
  if (
    typeof config.providerSmsType === 'string' &&
    config.providerSmsType.trim()
  ) {
    return 'HONG_KONG';
  }
  if (config.providerRoute === 'ALIYUN_GLOBAL') {
    return 'HONG_KONG';
  }
  return 'MAINLAND';
}

export const knownTriggerPresets: KnownTriggerPreset[] = [
  {
    key: 'verification.sms-code-requested',
    label: '验证码短信 · verification.sms-code-requested',
    triggerKind: 'EVENT',
    triggerCode: 'verification.sms-code-requested',
    triggerSchemaVersion: 1,
    ruleCode: 'verification_sms_code_requested',
    ruleName: '验证码短信发送',
    templateCode: 'verification_sms_code',
    templateName: '验证码短信',
    channels: ['SMS'],
    messageType: 'VERIFICATION',
    languageTag: 'zh-CN',
    smsRegion: 'MAINLAND',
    recipientStrategyType: 'VERIFICATION_CHALLENGE_RECIPIENT',
    variablesSchema: {
      code: {
        type: 'string',
        required: true
      }
    },
    configPayload: {
      providerSendMode: 'TEMPLATE_CODE',
      providerParameterKeys: ['code']
    },
    bodyTemplate: '您的验证码是 {{code}}，请在有效期内完成验证。',
    rateLimitSeconds: 60
  },
  {
    key: 'verification.sms-code-requested.hk',
    label: '香港验证码短信 · verification.sms-code-requested',
    triggerKind: 'EVENT',
    triggerCode: 'verification.sms-code-requested',
    triggerSchemaVersion: 1,
    ruleCode: 'verification_sms_code_hk',
    ruleName: '香港验证码短信发送',
    templateCode: 'verification_sms_code_hk',
    templateName: '香港验证码短信',
    channels: ['SMS'],
    messageType: 'VERIFICATION',
    languageTag: 'zh-HK',
    smsRegion: 'HONG_KONG',
    recipientStrategyType: 'VERIFICATION_CHALLENGE_RECIPIENT',
    variablesSchema: {
      code: {
        type: 'string',
        required: true
      }
    },
    configPayload: {
      providerSendMode: 'DIRECT_CONTENT',
      providerSmsType: 'OTP'
    },
    bodyTemplate: '您的驗證碼是 {{code}}，請在有效期內完成驗證。',
    rateLimitSeconds: 60
  }
];

export const statusTone: Record<
  MessageTemplateStatus,
  'success' | 'warning' | 'default'
> = {
  DRAFT: 'warning',
  PUBLISHED: 'success',
  ARCHIVED: 'default'
};

export function channelLabel(channel: MessageChannel) {
  return (
    channelOptions.find((option) => option.value === channel)?.label ?? channel
  );
}

export function messageTypeLabel(messageType: MessageType) {
  return (
    messageTypeOptions.find((option) => option.value === messageType)?.label ??
    messageType
  );
}

export function statusLabel(status: MessageTemplateStatus) {
  return (
    statusOptions.find((option) => option.value === status)?.label ?? status
  );
}

export function eventRuleStatusLabel(status: string) {
  return (
    eventRuleStatusOptions.find((option) => option.value === status)?.label ??
    status
  );
}

export function channelAccountStatusLabel(status: MessageChannelAccountStatus) {
  return (
    channelAccountStatusOptions.find((option) => option.value === status)
      ?.label ?? status
  );
}

export const eventRuleStatusTone: Record<
  MessageEventRuleStatus,
  'success' | 'default'
> = {
  DRAFT: 'default',
  ENABLED: 'success',
  DISABLED: 'default',
  WITHDRAWN: 'default'
};

export const channelAccountStatusTone: Record<
  MessageChannelAccountStatus,
  'success' | 'default'
> = {
  ENABLED: 'success',
  DISABLED: 'default'
};

export const deliveryStatusTone: Record<
  MessageDeliveryStatus,
  'success' | 'processing' | 'warning' | 'error' | 'default'
> = {
  PENDING: 'default',
  SENDING: 'processing',
  SENT: 'success',
  DELIVERED: 'success',
  READ: 'success',
  RETRYING: 'warning',
  FAILED: 'error',
  CANCELLED: 'default',
  SUPPRESSED: 'warning',
  UNKNOWN: 'warning'
};

export function deliveryStatusLabel(status: MessageDeliveryStatus) {
  return (
    deliveryStatusOptions.find((option) => option.value === status)?.label ??
    status
  );
}

export function recipientTypeLabel(recipientType: MessageRecipientType) {
  return (
    recipientTypeOptions.find((option) => option.value === recipientType)
      ?.label ?? recipientType
  );
}
