import { internalId as validateInternalId } from './strictValues';
import { internalId, versionString, longNumber, objectValue, integerValue } from './strictValues';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import { setOptionalTextParam } from './queryParams';
import type { PageQuery, PageResult } from './pageTypes';
import { requestJson } from './httpClient';
import { boolean as parseBoolean } from './wire';

export type NotificationMetadataOwnerScope = 'APP' | 'TENANT';
export function notificationOwnerScope(value: { tenantId: string | null }): NotificationMetadataOwnerScope {
  return value.tenantId === null ? 'APP' : 'TENANT';
}

export type MessageChannel = 'INBOX' | 'EMAIL' | 'SMS' | 'DINGTALK' | 'HTTP_CALLBACK';
export type MessageContentFormat = 'PLAIN_TEXT' | 'MARKDOWN' | 'HTML';
export type MessageTemplateStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';
export type MessageType = 'TRANSACTIONAL' | 'COMPLIANCE' | 'SECURITY' | 'VERIFICATION' | 'OPERATIONS';
export type MessageTriggerKind = 'EVENT' | 'ACTION';
export type MessageEventRuleStatus = 'DRAFT' | 'ENABLED' | 'DISABLED' | 'WITHDRAWN';
export type MessageChannelAccountStatus = 'ENABLED' | 'DISABLED';
export type MessageDeliveryStatus =
  | 'PENDING'
  | 'SENDING'
  | 'SENT'
  | 'DELIVERED'
  | 'READ'
  | 'RETRYING'
  | 'FAILED'
  | 'CANCELLED'
  | 'SUPPRESSED'
  | 'UNKNOWN';
export type MessageRecipientType =
  | 'SYS_USER'
  | 'CUSTOMER'
  | 'EXTERNAL_SUBJECT'
  | 'EMAIL_ADDRESS'
  | 'PHONE_NUMBER'
  | 'DINGTALK_GROUP'
  | 'HTTP_CALLBACK_TARGET';

const messageChannelValues: readonly MessageChannel[] = ['INBOX', 'EMAIL', 'SMS', 'DINGTALK', 'HTTP_CALLBACK'];
const messageContentFormatValues: readonly MessageContentFormat[] = ['PLAIN_TEXT', 'MARKDOWN', 'HTML'];
const messageChannelAccountStatusValues: readonly MessageChannelAccountStatus[] = ['ENABLED', 'DISABLED'];
const messageRecipientTypeValues: readonly MessageRecipientType[] = [
  'SYS_USER',
  'CUSTOMER',
  'EXTERNAL_SUBJECT',
  'EMAIL_ADDRESS',
  'PHONE_NUMBER',
  'DINGTALK_GROUP',
  'HTTP_CALLBACK_TARGET'
];
const messageDeliveryStatusValues: readonly MessageDeliveryStatus[] = [
  'PENDING',
  'SENDING',
  'SENT',
  'DELIVERED',
  'READ',
  'RETRYING',
  'FAILED',
  'CANCELLED',
  'SUPPRESSED',
  'UNKNOWN'
];

export type EmailInlineImage = {
  cid: string;
  fileCode: string;
};

export type EmailDefaultSignature = {
  textTemplate?: string;
  htmlTemplate?: string;
  inlineImages?: EmailInlineImage[];
};

export type EmailChannelSettings = {
  accountId: string;
  providerCode: string;
  senderName?: string;
  senderAddress: string;
  defaultSignature: EmailDefaultSignature;
};

export type SmtpCredentialSelection = {
  ownerScope: 'APP' | 'GLOBAL';
  connectionId: string;
  connectionRevision: string;
  credentialId: string | undefined;
  canSelect: boolean;
};

export type WrappedSmsCredentialSelection = {
  route: 'ALIYUN_DOMESTIC' | 'ALIYUN_GLOBAL';
  ownerScope: 'APP' | 'GLOBAL';
  providerId: string;
  policyRevision: string;
  credentialId: string | undefined;
  bindingId: string | undefined;
  bindingVersion: string | undefined;
  canChange: boolean;
};

export type UpdateEmailChannelSettingsPayload = {
  defaultSignature: EmailDefaultSignature;
};

export type DingTalkGroupOption = {
  accountId: string;
  groupCode: string;
  groupName: string;
  robotName?: string;
};

export type DingTalkRobotSelection = {
  endpoint: string;
  tokenCredentialId: string;
  signingCredentialId?: string;
};

export type DingTalkRobotConfiguration = {
  endpoint: string;
  tokenCredentialId?: string;
  signingCredentialId?: string;
  tokenBindingId?: string;
  signingBindingId?: string;
  policyRevision: string;
};

export type MessageChannelAccount = {
  id: string;
  channel: MessageChannel;
  providerCode: string;
  accountName: string;
  senderName?: string;
  senderAddress?: string;
  priority: number;
  status: MessageChannelAccountStatus;
  configPayload: string;
  robotName?: string;
  atAll: boolean;
  credentialConfigured: boolean;
  dailyQuota?: number;
  monthlyQuota?: number;
  createdAt: string;
  updatedAt: string;
  versionNo: string;
  httpEndpointProfileId?: string;
  callbackPath?: string;
  dingTalkConfiguration?: DingTalkRobotConfiguration;
};

export type ListMessageChannelAccountsQuery = PageQuery & {
  channel?: MessageChannel;
  keyword?: string;
  status?: MessageChannelAccountStatus;
};

export type MessageChannelAccountPayload = {
  channel: MessageChannel;
  providerCode: string;
  accountName: string;
  senderName?: string;
  senderAddress?: string;
  priority?: number;
  configPayload?: string;
  robotName?: string;
  atAll?: boolean;
  dingTalkSelection?: DingTalkRobotSelection;
  expectedVersion?: string;
  httpEndpointProfileId?: string;
  callbackPath?: string;
};

export type MessageDelivery = {
  id: string;
  tenantId: string;
  requestId: string;
  channel: MessageChannel;
  contentFormat: MessageContentFormat;
  messageType: MessageType;
  templateId: string;
  templateCode: string;
  templateVersion: number;
  recipientType: MessageRecipientType;
  recipientId?: string;
  recipientAddressMask?: string;
  subjectSnapshot?: string;
  bodySnapshot: string;
  status: MessageDeliveryStatus;
  attempts: number;
  maxAttempts: number;
  providerCode?: string;
  providerMessageId?: string;
  providerStatus?: string;
  providerErrorCode?: string;
  providerErrorMessage?: string;
  sentAt?: string;
  deliveredAt?: string;
  failedAt?: string;
  createdAt: string;
  updatedAt: string;
  versionNo: string;
  asyncJobId?: string;
};

export type ListMessageDeliveriesQuery = PageQuery & {
  keyword?: string;
  channel?: MessageChannel;
  messageType?: MessageType;
  status?: MessageDeliveryStatus;
  requestId?: string;
};

export type BatchDispatchMessageDeliveriesPayload = {
  status?: Extract<MessageDeliveryStatus, 'FAILED' | 'RETRYING'>;
  channel?: MessageChannel;
  templateCode?: string;
  createdFrom?: string;
  createdTo?: string;
  limit?: number;
};

export type BatchDispatchMessageDeliveriesResult = {
  requestedCount: number;
  dispatchedCount: number;
  skippedCount: number;
  items: Array<{
    deliveryId: string;
    status: string;
    message?: string;
  }>;
};

export type MessageTemplate = {
  id: string;
  appId: string;
  tenantId: string | null;
  templateCode: string;
  templateName: string;
  channels: MessageChannel[];
  contentFormat: MessageContentFormat;
  messageType: MessageType;
  languageTag: string;
  version: number;
  status: MessageTemplateStatus;
  subjectTemplate?: string;
  bodyTemplate: string;
  providerTemplateId?: string;
  variablesSchema: string;
  configPayload: string;
  publishedAt?: string;
  publishedBy?: string;
  createdBy: string;
  updatedBy: string;
  createdAt: string;
  updatedAt: string;
  versionNo: string;
  livePublishedVersion?: number;
  latestVersion?: number;
  versionCount?: number;
};

export type MessageTemplatePayload = {
  ownerScope: NotificationMetadataOwnerScope;
  templateCode?: string;
  templateName: string;
  channels: MessageChannel[];
  contentFormat: MessageContentFormat;
  messageType: MessageType;
  languageTag?: string;
  version?: number;
  subjectTemplate?: string;
  bodyTemplate: string;
  providerTemplateId?: string;
  variablesSchema: string;
  configPayload: string;
};

export type ListMessageTemplatesQuery = PageQuery & {
  ownerScope: NotificationMetadataOwnerScope;
  keyword?: string;
  channel?: MessageChannel;
  status?: MessageTemplateStatus;
};

export type TemplateRouteStrategyBinding = {
  strategyType: string;
  required?: boolean;
  configPayload?: Record<string, unknown>;
};

export type TemplateRouteBinding = {
  routeKey: string;
  templateCode: string;
};

export type TemplateRouteFallbackPolicy = 'DEFAULT_TEMPLATE' | 'FAIL';

export type TemplateBinding = {
  channel: MessageChannel;
  templateCode: string;
  required: boolean;
  routeStrategy?: TemplateRouteStrategyBinding;
  templateRoutes?: TemplateRouteBinding[];
  fallbackPolicy?: TemplateRouteFallbackPolicy;
};

export type RecipientStrategyBinding = {
  strategyType: string;
  channels: MessageChannel[];
  required?: boolean;
  configPayload?: Record<string, unknown>;
};

export type ContextEnrichmentBinding = {
  enricherType: string;
  idField: string;
  variables: string[];
  configPayload?: Record<string, unknown>;
};

export type CreateMessageEventRulePayload = {
  ownerScope: NotificationMetadataOwnerScope;
  ruleCode: string;
  ruleName: string;
  triggerKind: MessageTriggerKind;
  triggerCode: string;
  triggerSchemaVersion?: number;
  triggerOutcome?: string;
  bizType?: string;
  bizId?: string;
  priority: number;
  templateBindings: TemplateBinding[];
  recipientStrategies: RecipientStrategyBinding[];
  contextEnrichments?: ContextEnrichmentBinding[];
  rateLimitSeconds: number;
  mqBindingCode?: string | null;
};

export type UpdateMessageEventRulePayload = {
  ownerScope: NotificationMetadataOwnerScope;
  ruleName: string;
  triggerKind: MessageTriggerKind;
  triggerCode: string;
  triggerSchemaVersion?: number;
  triggerOutcome?: string;
  bizType?: string;
  bizId?: string;
  priority: number;
  templateBindings: TemplateBinding[];
  recipientStrategies: RecipientStrategyBinding[];
  contextEnrichments?: ContextEnrichmentBinding[];
  rateLimitSeconds: number;
  mqBindingCode?: string | null;
};

export type MessageEventRule = {
  id: string;
  appId: string;
  tenantId: string | null;
  ruleCode: string;
  ruleName: string;
  triggerKind: MessageTriggerKind;
  triggerCode: string;
  triggerOutcome?: string;
  triggerSchemaVersion: number;
  status: MessageEventRuleStatus;
  priority: number;
  conditionPayload: string;
  recipientStrategy: string;
  templateBindings: string;
  contextEnrichments?: string;
  throttlePolicy: string;
  idempotencyPolicy: string;
  bizType?: string;
  bizId?: string;
  createdBy: string;
  updatedBy: string;
  createdAt: string;
  updatedAt: string;
  versionNo: string;
  publicationVersion: string;
  draftRevisionId: string | null;
  publishedRevisionId: string | null;
  mqBindingCode: string | null;
};

export type ListMessageEventRulesQuery = PageQuery & {
  ownerScope: NotificationMetadataOwnerScope;
  keyword?: string;
  status?: MessageEventRuleStatus;
};

export type MessageEventRuleTestPayload = {
  variables: Record<string, string>;
  bizType?: string | null;
  bizId?: string | null;
  liveSend?: boolean;
  testChannel?: MessageChannel | null;
  testRecipient?: {
    phoneNumber?: string | null;
    emailAddress?: string | null;
    channelAccountId?: string | null;
  } | null;
  testSignName?: string | null;
};

export type MessageTemplateTestPayload = {
  variables: Record<string, string>;
  liveSend?: boolean;
  testChannel?: MessageChannel | null;
  testRecipient?: {
    phoneNumber?: string | null;
    emailAddress?: string | null;
    channelAccountId?: string | null;
  } | null;
  testSignName?: string | null;
};

export type MessageTestDeliverySummary = {
  id: string;
  channel: MessageChannel;
  status: MessageDeliveryStatus;
  target: string;
  providerCode?: string;
  providerStatus?: string;
  providerErrorCode?: string;
  asyncJobId?: string;
};

export type MessageEventRuleDeliverySummary = MessageTestDeliverySummary;

export type MessageTemplateTestPreview = {
  channel: MessageChannel;
  contentFormat: MessageContentFormat;
  subject?: string;
  body: string;
  emailSignatureMode?: string;
  inlineImages: Array<{
    cid: string;
    filename: string;
    contentType?: string;
    sizeBytes?: number;
  }>;
  attachments: Array<{
    filename: string;
    contentType?: string;
    sizeBytes?: number;
    resolutionStatus?: string;
    errorCode?: string;
  }>;
};

export type MessageTemplateTestResult = {
  dryRun: boolean;
  success: boolean;
  status: string;
  message?: string;
  templateId: string;
  templateCode: string;
  templateVersion: number;
  templateStatus: MessageTemplateStatus;
  renderedTemplates: MessageTemplateTestPreview[];
  requestId?: string;
  deliveries: MessageTestDeliverySummary[];
};

export type MessageEventRuleTestResult = {
  dryRun: boolean;
  success: boolean;
  status: string;
  message?: string;
  ruleCode?: string;
  triggerKey?: {
    kind?: string;
    code?: string;
    schemaVersion?: number;
    outcome?: string;
  };
  ruleStatus?: MessageEventRuleStatus;
  renderedBindings: Array<{
    channel: MessageChannel;
    contentFormat: MessageContentFormat;
    templateCode: string;
    templateVersion?: number;
    subject?: string;
    body: string;
  }>;
  recipientDiagnostics: Array<{
    strategyType: string;
    status: string;
    resolvedCount: number;
    detail?: string;
  }>;
  requestId?: string;
  deliveries: MessageEventRuleDeliverySummary[];
};

export type MessageEventRuleValidationIssue = {
  field?: string;
  errorCode: string;
  message: string;
};

export type MessageEventRuleValidationResult = {
  valid: boolean;
  issues: MessageEventRuleValidationIssue[];
  warnings: MessageEventRuleValidationIssue[];
};

export type TriggerFieldDefinition = {
  fieldName: string;
  fieldType: string;
  required: boolean;
  conditionAllowed: boolean;
  templateAllowed: boolean;
  description?: string;
};

export type TriggerVariableDefinition = {
  fieldName: string;
  fieldType: string;
  required: boolean;
  description?: string;
};

export type ContextEnrichmentDefinition = {
  enricherType: string;
  displayName: string;
  description?: string;
  sourceModule: string;
  applicableTriggerCodes: string[];
  requiredFields: string[];
  variables: TriggerVariableDefinition[];
};

export type TriggerDefinition = {
  kind: MessageTriggerKind;
  code: string;
  displayName: string;
  description?: string;
  sourceModule: string;
  schemaVersion: number;
  outcome?: string;
  fields: TriggerFieldDefinition[];
  templateVariables: TriggerVariableDefinition[];
  eventPayloadVariables: TriggerVariableDefinition[];
  conditionFields: TriggerFieldDefinition[];
  defaultBizType?: string;
  recommendedStrategyTypes: string[];
  sampleVariables: Record<string, string>;
  availableContextEnrichers: ContextEnrichmentDefinition[];
  resolvedTemplateVariables: TriggerVariableDefinition[];
};

export type RecipientStrategyTriggerReference = {
  kind: MessageTriggerKind;
  code: string;
  schemaVersion?: number;
  outcome?: string;
};

export type RecipientStrategyExample = {
  title: string;
  description?: string;
  configPayload: Record<string, unknown>;
};

export type RecipientStrategyDefinition = {
  strategyType: string;
  displayName: string;
  description?: string;
  sourceModule: string;
  supportedChannels: MessageChannel[];
  defaultChannels: MessageChannel[];
  configSchema: Record<string, unknown>;
  requiresBizReference: boolean;
  defaultConfigPayload: Record<string, unknown>;
  configUiSchema: Record<string, unknown>;
  applicableTriggers: RecipientStrategyTriggerReference[];
  examples: RecipientStrategyExample[];
  warnings: string[];
};

export type RecipientStrategyEstimatePayload = {
  strategyType: string;
  configPayload: Record<string, unknown>;
};

export type RecipientStrategyEstimateSample = {
  displayNameMasked?: string;
  primaryOrgName?: string;
};

export type RecipientStrategyEstimateResult = {
  strategyType: string;
  totalCount: number;
  samples: RecipientStrategyEstimateSample[];
  truncated: boolean;
};

export type RecipientLookupFieldDefinition = {
  fieldKey: string;
  displayName: string;
  description?: string;
  recipientType: MessageRecipientType;
  supportedChannels: MessageChannel[];
  required: boolean;
};

export type RecipientLookupDefinition = {
  lookupKey: string;
  displayName: string;
  description?: string;
  sourceModule: string;
  supportedBizTypes: string[];
  fields: RecipientLookupFieldDefinition[];
};

type RawMessageTemplate = {
  [K in keyof MessageTemplate]?: unknown;
};

type RawMessageEventRule = {
  [K in keyof MessageEventRule]?: unknown;
};

export async function getEmailSettings(): Promise<EmailChannelSettings> {
  const response = await requestJson<unknown>('/notifications/email-settings');
  return parseEmailChannelSettings(response);
}

export async function updateEmailSettings(
  payload: UpdateEmailChannelSettingsPayload
): Promise<EmailChannelSettings> {
  const response = await requestJson<unknown>('/notifications/email-settings', {
    method: 'PUT',
    body: JSON.stringify(payload)
  });
  return parseEmailChannelSettings(response);
}

export async function getSmtpCredentialSelection(): Promise<SmtpCredentialSelection | undefined> {
  return parseSmtpCredentialSelection(await requestJson<unknown>('/notifications/email-settings/smtp-credential'));
}

export async function bindSmtpCredential(selection: SmtpCredentialSelection, credentialId: string): Promise<SmtpCredentialSelection | undefined> {
  const { connectionId, connectionRevision } = selection;
  return parseSmtpCredentialSelection(await requestJson<unknown>('/notifications/email-settings/smtp-credential', {
    method: 'PUT',
    body: JSON.stringify({ connectionId, connectionRevision, credentialId })
  }));
}

function parseSmtpCredentialSelection(value: unknown): SmtpCredentialSelection | undefined {
  if (!value || typeof value !== 'object') return undefined;
  const raw = value as Record<string, unknown>;
  if (raw.ownerScope !== 'APP' && raw.ownerScope !== 'GLOBAL') return undefined;
  return {
    ownerScope: raw.ownerScope,
    connectionId: internalId(raw.connectionId),
    connectionRevision: internalId(raw.connectionRevision),
    credentialId: raw.credentialId == null ? undefined : internalId(raw.credentialId),
    canSelect: raw.canSelect === true
  };
}

const wrappedSmsCredentialPath = '/notifications/sms-providers/aliyun-wrapper-credentials';

export async function listWrappedSmsCredentials(): Promise<WrappedSmsCredentialSelection[]> {
  const response = await requestJson<unknown>(wrappedSmsCredentialPath);
  if (!Array.isArray(response)) throw new Error('Invalid SMS credential selections');
  return response.map(parseWrappedSmsCredential);
}

export async function bindWrappedSmsCredential(selection: WrappedSmsCredentialSelection, credentialId: string): Promise<WrappedSmsCredentialSelection> {
  const { providerId, policyRevision } = selection;
  return parseWrappedSmsCredential(await requestJson<unknown>(wrappedSmsCredentialPath, {
    method: 'PUT',
    body: JSON.stringify({ providerId, policyRevision, credentialId })
  }));
}

export async function unbindWrappedSmsCredential(selection: WrappedSmsCredentialSelection): Promise<void> {
  const { ownerScope, bindingId, bindingVersion } = selection;
  await requestJson<unknown>(`${wrappedSmsCredentialPath}/unbind`, {
    method: 'POST',
    body: JSON.stringify({ ownerScope, bindingId, bindingVersion })
  });
}

function parseWrappedSmsCredential(value: unknown): WrappedSmsCredentialSelection {
  if (!value || typeof value !== 'object') throw new Error('Invalid SMS credential selection');
  const raw = value as Record<string, unknown>;
  if ((raw.route !== 'ALIYUN_DOMESTIC' && raw.route !== 'ALIYUN_GLOBAL') ||
      (raw.ownerScope !== 'APP' && raw.ownerScope !== 'GLOBAL')) throw new Error('Invalid SMS credential selection');
  return {
    route: raw.route,
    ownerScope: raw.ownerScope,
    providerId: internalId(raw.providerId),
    policyRevision: internalId(raw.policyRevision),
    credentialId: raw.credentialId == null ? undefined : internalId(raw.credentialId),
    bindingId: raw.bindingId == null ? undefined : internalId(raw.bindingId),
    bindingVersion: raw.bindingVersion == null ? undefined : internalId(raw.bindingVersion),
    canChange: raw.canChange === true
  };
}

export async function listDingTalkGroups(query?: { keyword?: string }): Promise<DingTalkGroupOption[]> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'keyword', query?.keyword);
  const suffix = params.toString() ? `?${params.toString()}` : '';
  const response = await requestJson<unknown>(`/notifications/dingtalk/groups${suffix}`);
  if (!Array.isArray(response)) {
    throw new Error('Invalid DingTalk group options');
  }
  return response.map(parseDingTalkGroupOption);
}

export async function listMessageChannelAccounts(
  query: ListMessageChannelAccountsQuery
): Promise<PageResult<MessageChannelAccount>> {
  const params = toPageQuerySearchParams(query);
  setOptionalTextParam(params, 'channel', query.channel);
  setOptionalTextParam(params, 'keyword', query.keyword);
  setOptionalTextParam(params, 'status', query.status);
  const response = await requestJson<unknown>(`/notifications/channel-accounts?${params.toString()}`);
  return parsePageResult(response, parseMessageChannelAccount);
}

export async function createMessageChannelAccount(
  payload: MessageChannelAccountPayload
): Promise<MessageChannelAccount> {
  const response = await requestJson<unknown>('/notifications/channel-accounts', {
    method: 'POST',
    body: JSON.stringify(payload)
  });
  return parseMessageChannelAccount(response);
}

export async function updateMessageChannelAccount(
  accountId: string,
  payload: MessageChannelAccountPayload
): Promise<MessageChannelAccount> {
  const response = await requestJson<unknown>(`/notifications/channel-accounts/${encodeURIComponent(validateInternalId(accountId))}`, {
    method: 'PUT',
    body: JSON.stringify(payload)
  });
  return parseMessageChannelAccount(response);
}

export async function disableMessageChannelAccount(accountId: string): Promise<MessageChannelAccount> {
  const response = await requestJson<unknown>(
    `/notifications/channel-accounts/${encodeURIComponent(validateInternalId(accountId))}/disable`,
    { method: 'POST' }
  );
  return parseMessageChannelAccount(response);
}

export async function enableMessageChannelAccount(accountId: string): Promise<MessageChannelAccount> {
  const response = await requestJson<unknown>(
    `/notifications/channel-accounts/${encodeURIComponent(validateInternalId(accountId))}/enable`,
    { method: 'POST' }
  );
  return parseMessageChannelAccount(response);
}

export async function listMessageDeliveries(
  query: ListMessageDeliveriesQuery
): Promise<PageResult<MessageDelivery>> {
  const params = toPageQuerySearchParams(query);
  setOptionalTextParam(params, 'keyword', query.keyword);
  setOptionalTextParam(params, 'channel', query.channel);
  setOptionalTextParam(params, 'messageType', query.messageType);
  setOptionalTextParam(params, 'status', query.status);
  setOptionalTextParam(params, 'requestId', query.requestId);

  const response = await requestJson<unknown>(`/notifications/deliveries?${params.toString()}`);
  return parsePageResult(response, parseMessageDelivery);
}

export async function getMessageDelivery(deliveryId: string): Promise<MessageDelivery> {
  const response = await requestJson<unknown>(`/notifications/deliveries/${encodeURIComponent(validateInternalId(deliveryId))}`);
  return parseMessageDelivery(response);
}

export type DeliverySelection = { deliveryId: string; versionNo: string };
export type DeliveryDispatchItem = { deliveryId: string; status: 'DISPATCHED' | 'FAILED' | 'SKIPPED' | 'UNKNOWN' };

export async function dispatchSelectedDeliveries(selected: DeliverySelection[]): Promise<{ items: DeliveryDispatchItem[] }> {
  const selections = selected.map(({ deliveryId, versionNo }) => ({
    deliveryId: internalId(deliveryId), versionNo: versionString(versionNo)
  }));
  const remaining = new Set(selections.map(item => item.deliveryId));
  if (!remaining.size || remaining.size !== selections.length || remaining.size > 100) throw new Error('Invalid delivery selection');
  const raw = objectValue(await requestJson<unknown>('/notifications/deliveries/dispatch-selected', {
    method: 'POST', body: JSON.stringify({ selections })
  }));
  if (!Array.isArray(raw.items) || raw.items.length !== selections.length) throw new Error('Incomplete dispatch result');
  return { items: raw.items.map(value => {
    const item = objectValue(value);
    const deliveryId = internalId(item.deliveryId);
    if (!remaining.delete(deliveryId)) throw new Error('Unexpected delivery result');
    return { deliveryId, status: parseEnum<DeliveryDispatchItem['status']>(item.status, ['DISPATCHED', 'FAILED', 'SKIPPED', 'UNKNOWN']) };
  }) };
}

export async function dispatchMessageDelivery(deliveryId: string): Promise<MessageDelivery> {
  const response = await requestJson<unknown>(`/notifications/deliveries/${encodeURIComponent(validateInternalId(deliveryId))}/dispatch`, {
    method: 'POST'
  });
  return parseMessageDelivery(response);
}

export async function batchDispatchMessageDeliveries(
  payload: BatchDispatchMessageDeliveriesPayload
): Promise<BatchDispatchMessageDeliveriesResult> {
  const body = JSON.stringify(omitUndefined({
    status: payload.status,
    channel: payload.channel,
    templateCode: payload.templateCode,
    createdFrom: payload.createdFrom,
    createdTo: payload.createdTo,
    limit: payload.limit
  }));
  const response = await requestJson<unknown>('/notifications/deliveries/batch-dispatch', {
    method: 'POST',
    body
  });
  return parseBatchDispatchMessageDeliveriesResult(response);
}

export async function listMessageTemplates(
  query: ListMessageTemplatesQuery,
  signal?: AbortSignal
): Promise<PageResult<MessageTemplate>> {
  const params = toPageQuerySearchParams(query);
  params.set('ownerScope', query.ownerScope);
  setOptionalTextParam(params, 'keyword', query.keyword);
  setOptionalTextParam(params, 'channel', query.channel);
  setOptionalTextParam(params, 'status', query.status);

  const response = await requestJson<unknown>(`/notifications/templates?${params.toString()}`, { signal });
  return parsePageResult(response, value => requireNotificationOwnerScope(parseMessageTemplate(value), query.ownerScope));
}

export async function createMessageTemplate(payload: MessageTemplatePayload): Promise<MessageTemplate> {
  const response = await requestJson<unknown>('/notifications/templates', {
    method: 'POST',
    body: JSON.stringify(payload)
  });
  return requireNotificationOwnerScope(parseMessageTemplate(response), payload.ownerScope);
}

export async function updateMessageTemplate(
  templateId: string,
  payload: MessageTemplatePayload
): Promise<MessageTemplate> {
  const response = await requestJson<unknown>(`/notifications/templates/${encodeURIComponent(validateInternalId(templateId))}`, {
    method: 'PUT',
    body: JSON.stringify(payload)
  });
  return requireNotificationOwnerScope(parseMessageTemplate(response), payload.ownerScope);
}

export async function deleteMessageTemplate(templateId: string, ownerScope: NotificationMetadataOwnerScope): Promise<MessageTemplate> {
  const response = await requestJson<unknown>(`/notifications/templates/${encodeURIComponent(validateInternalId(templateId))}?ownerScope=${ownerScope}`, {
    method: 'DELETE'
  });
  return requireNotificationOwnerScope(parseMessageTemplate(response), ownerScope);
}

export async function publishMessageTemplate(templateId: string, ownerScope: NotificationMetadataOwnerScope): Promise<MessageTemplate> {
  const response = await requestJson<unknown>(
    `/notifications/templates/${encodeURIComponent(validateInternalId(templateId))}/publish?ownerScope=${ownerScope}`,
    { method: 'POST' }
  );
  return requireNotificationOwnerScope(parseMessageTemplate(response), ownerScope);
}

export async function listMessageTemplateVersions(templateCode: string, ownerScope: NotificationMetadataOwnerScope): Promise<MessageTemplate[]> {
  const response = await requestJson<unknown>(
    `/notifications/templates/codes/${encodeURIComponent(templateCode)}/versions?ownerScope=${ownerScope}`
  );
  if (!Array.isArray(response)) {
    throw new Error('Invalid message template versions');
  }
  return response.map(value => requireNotificationOwnerScope(parseMessageTemplate(value), ownerScope));
}

export async function testMessageTemplate(
  templateId: string,
  ownerScope: NotificationMetadataOwnerScope,
  payload: MessageTemplateTestPayload
): Promise<MessageTemplateTestResult> {
  const recipient = payload.testRecipient == null
    ? undefined
    : omitUndefined({
        phoneNumber: payload.testRecipient.phoneNumber ?? undefined,
        emailAddress: payload.testRecipient.emailAddress ?? undefined,
        channelAccountId: payload.testRecipient.channelAccountId ?? undefined
      });
  const response = await requestJson<unknown>(
    `/notifications/templates/${encodeURIComponent(validateInternalId(templateId))}/test?ownerScope=${ownerScope}`,
    {
      method: 'POST',
      body: JSON.stringify(omitUndefined({
        variables: payload.variables,
        liveSend: payload.liveSend === undefined ? undefined : Boolean(payload.liveSend),
        testChannel: payload.testChannel ?? undefined,
        testRecipient: recipient && Object.keys(recipient).length > 0 ? recipient : undefined,
        testSignName: payload.testSignName ?? undefined
      }))
    }
  );
  return parseMessageTemplateTestResult(response);
}

export async function createMessageEventRule(
  payload: CreateMessageEventRulePayload
): Promise<MessageEventRule> {
  const response = await requestJson<unknown>('/notifications/event-rules', {
    method: 'POST',
    body: JSON.stringify(payload)
  });
  return requireNotificationOwnerScope(parseMessageEventRule(response), payload.ownerScope);
}

export async function listMessageEventRules(
  query: ListMessageEventRulesQuery
): Promise<PageResult<MessageEventRule>> {
  const params = toPageQuerySearchParams(query);
  params.set('ownerScope', query.ownerScope);
  setOptionalTextParam(params, 'keyword', query.keyword);
  setOptionalTextParam(params, 'status', query.status);
  const response = await requestJson<unknown>(`/notifications/event-rules?${params.toString()}`);
  return parsePageResult(response, value => requireNotificationOwnerScope(parseMessageEventRule(value), query.ownerScope));
}

export async function updateMessageEventRule(
  ruleId: string,
  payload: UpdateMessageEventRulePayload,
  expectedPublicationVersion: string
): Promise<MessageEventRule> {
  const response = await requestJson<unknown>(`/notifications/event-rules/${encodeURIComponent(validateInternalId(ruleId))}`, {
    method: 'PUT',
    body: JSON.stringify({ ...payload, expectedPublicationVersion })
  });
  return requireNotificationOwnerScope(parseMessageEventRule(response), payload.ownerScope);
}

export async function validateMessageEventRule(
  payload: CreateMessageEventRulePayload | UpdateMessageEventRulePayload
): Promise<MessageEventRuleValidationResult> {
  const response = await requestJson<unknown>('/notifications/event-rules/validate', {
    method: 'POST',
    body: JSON.stringify({ ownerScope: payload.ownerScope, triggerKind: payload.triggerKind,
      triggerCode: payload.triggerCode, triggerSchemaVersion: payload.triggerSchemaVersion,
      triggerOutcome: payload.triggerOutcome, bizType: payload.bizType, bizId: payload.bizId,
      templateBindings: payload.templateBindings, recipientStrategies: payload.recipientStrategies,
      contextEnrichments: payload.contextEnrichments })
  });
  return parseMessageEventRuleValidationResult(response);
}

export async function publishMessageEventRule(ruleId: string, ownerScope: NotificationMetadataOwnerScope, metadataRevisionId: string, expectedContentRevision: string): Promise<MessageEventRule> {
  const response = await requestJson<unknown>(`/notifications/event-rules/${encodeURIComponent(validateInternalId(ruleId))}/publish?ownerScope=${ownerScope}`, {
    method: 'POST', body: JSON.stringify({ metadataRevisionId, expectedContentRevision })
  });
  return requireNotificationOwnerScope(parseMessageEventRule(response), ownerScope);
}

export async function disableMessageEventRule(ruleId: string, ownerScope: NotificationMetadataOwnerScope): Promise<MessageEventRule> {
  const response = await requestJson<unknown>(
    `/notifications/event-rules/${encodeURIComponent(validateInternalId(ruleId))}/disable?ownerScope=${ownerScope}`,
    { method: 'POST' }
  );
  return requireNotificationOwnerScope(parseMessageEventRule(response), ownerScope);
}

export async function enableMessageEventRule(ruleId: string, ownerScope: NotificationMetadataOwnerScope): Promise<MessageEventRule> {
  const response = await requestJson<unknown>(
    `/notifications/event-rules/${encodeURIComponent(validateInternalId(ruleId))}/enable?ownerScope=${ownerScope}`,
    { method: 'POST' }
  );
  return requireNotificationOwnerScope(parseMessageEventRule(response), ownerScope);
}

export async function testMessageEventRule(
  ruleId: string,
  ownerScope: NotificationMetadataOwnerScope,
  payload: MessageEventRuleTestPayload
): Promise<MessageEventRuleTestResult> {
  const response = await requestJson<unknown>(
    `/notifications/event-rules/${encodeURIComponent(validateInternalId(ruleId))}/test?ownerScope=${ownerScope}`,
    {
      method: 'POST',
      body: JSON.stringify({
        ...omitUndefined({
          variables: payload.variables,
          bizType: payload.bizType ?? undefined,
          bizId: payload.bizId ?? undefined,
          liveSend: Boolean(payload.liveSend),
          testChannel: payload.testChannel ?? undefined,
          testRecipient: payload.testRecipient ?? undefined,
          testSignName: payload.testSignName ?? undefined
        })
      })
    }
  );
  return parseMessageEventRuleTestResult(response);
}

export async function listTriggerDefinitions(query?: {
  kind?: MessageTriggerKind;
  sourceModule?: string;
  keyword?: string;
}, signal?: AbortSignal): Promise<TriggerDefinition[]> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'kind', query?.kind);
  setOptionalTextParam(params, 'sourceModule', query?.sourceModule);
  setOptionalTextParam(params, 'keyword', query?.keyword);
  const suffix = params.toString() ? `?${params.toString()}` : '';
  const response = await requestJson<unknown>(`/notifications/trigger-definitions${suffix}`, { signal });
  if (!Array.isArray(response)) {
    throw new Error('Invalid trigger definitions');
  }
  return response.map(parseTriggerDefinition);
}

export async function listRecipientStrategies(query?: {
  sourceModule?: string;
  channel?: MessageChannel;
  keyword?: string;
}, signal?: AbortSignal): Promise<RecipientStrategyDefinition[]> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'sourceModule', query?.sourceModule);
  setOptionalTextParam(params, 'channel', query?.channel);
  setOptionalTextParam(params, 'keyword', query?.keyword);
  const suffix = params.toString() ? `?${params.toString()}` : '';
  const response = await requestJson<unknown>(`/notifications/recipient-strategies${suffix}`, { signal });
  if (!Array.isArray(response)) {
    throw new Error('Invalid recipient strategies');
  }
  return response.map(parseRecipientStrategyDefinition);
}

export async function estimateRecipientStrategy(
  payload: RecipientStrategyEstimatePayload
): Promise<RecipientStrategyEstimateResult> {
  const response = await requestJson<unknown>('/notifications/recipient-strategies/estimate', {
    method: 'POST',
    body: JSON.stringify(payload)
  });
  return parseRecipientStrategyEstimateResult(response);
}

export async function listRecipientLookups(query?: {
  sourceModule?: string;
  bizType?: string;
  keyword?: string;
}, signal?: AbortSignal): Promise<RecipientLookupDefinition[]> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'sourceModule', query?.sourceModule);
  setOptionalTextParam(params, 'bizType', query?.bizType);
  setOptionalTextParam(params, 'keyword', query?.keyword);
  const suffix = params.toString() ? `?${params.toString()}` : '';
  const response = await requestJson<unknown>(`/notifications/recipient-lookups${suffix}`, { signal });
  if (!Array.isArray(response)) {
    throw new Error('Invalid recipient lookup definitions');
  }
  return response.map(parseRecipientLookupDefinition);
}

function parseMessageDelivery(value: unknown): MessageDelivery {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid message delivery');
  }
  const raw = value as Record<string, unknown>;
  return {
    asyncJobId: raw.asyncJobId == null ? undefined : internalId(raw.asyncJobId),
    id: internalId(raw.id),
    tenantId: internalId(raw.tenantId),
    requestId: internalId(raw.requestId),
    channel: parseEnum<MessageChannel>(raw.channel, messageChannelValues),
    contentFormat: parseEnum<MessageContentFormat>(raw.contentFormat, messageContentFormatValues),
    messageType: parseEnum<MessageType>(raw.messageType, [
      'TRANSACTIONAL',
      'COMPLIANCE',
      'SECURITY',
      'VERIFICATION',
      'OPERATIONS'
    ]),
    templateId: internalId(raw.templateId),
    templateCode: parseString(raw.templateCode),
    templateVersion: parseNumber(raw.templateVersion),
    recipientType: parseEnum<MessageRecipientType>(raw.recipientType, messageRecipientTypeValues),
    recipientId: parseOptionalString(raw.recipientId),
    recipientAddressMask: parseOptionalString(raw.recipientAddressMask),
    subjectSnapshot: parseOptionalString(raw.subjectSnapshot),
    bodySnapshot: parseString(raw.bodySnapshot),
    status: parseEnum<MessageDeliveryStatus>(raw.status, messageDeliveryStatusValues),
    attempts: parseNumber(raw.attempts),
    maxAttempts: parseNumber(raw.maxAttempts),
    providerCode: parseOptionalString(raw.providerCode),
    providerMessageId: parseOptionalString(raw.providerMessageId),
    providerStatus: parseOptionalString(raw.providerStatus),
    providerErrorCode: parseOptionalString(raw.providerErrorCode),
    providerErrorMessage: parseOptionalString(raw.providerErrorMessage),
    sentAt: parseOptionalString(raw.sentAt),
    deliveredAt: parseOptionalString(raw.deliveredAt),
    failedAt: parseOptionalString(raw.failedAt),
    createdAt: parseString(raw.createdAt),
    updatedAt: parseString(raw.updatedAt),
    versionNo: versionString(raw.versionNo)
  };
}

function parseBatchDispatchMessageDeliveriesResult(value: unknown): BatchDispatchMessageDeliveriesResult {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid batch dispatch result');
  }
  const raw = value as Record<string, unknown>;
  const rawItems = Array.isArray(raw.items) ? raw.items : [];
  return {
    requestedCount: parseNumber(raw.requestedCount),
    dispatchedCount: parseNumber(raw.dispatchedCount),
    skippedCount: parseNumber(raw.skippedCount),
    items: rawItems.map((item) => {
      if (!item || typeof item !== 'object' || Array.isArray(item)) {
        throw new Error('Invalid batch dispatch item');
      }
      const rawItem = item as Record<string, unknown>;
      return {
        deliveryId: internalId(rawItem.deliveryId),
        status: parseString(rawItem.status),
        message: parseOptionalString(rawItem.message)
      };
    })
  };
}

function parseEmailChannelSettings(value: unknown): EmailChannelSettings {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid email channel settings');
  }
  const raw = value as Record<string, unknown>;
  return {
    accountId: internalId(raw.accountId),
    providerCode: parseString(raw.providerCode),
    senderName: parseOptionalString(raw.senderName),
    senderAddress: parseString(raw.senderAddress),
    defaultSignature: parseEmailDefaultSignature(raw.defaultSignature)
  };
}

function parseEmailDefaultSignature(value: unknown): EmailDefaultSignature {
  if (value == null) {
    return {};
  }
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('Invalid email default signature');
  }
  const raw = value as Record<string, unknown>;
  return {
    textTemplate: parseOptionalString(raw.textTemplate),
    htmlTemplate: parseOptionalString(raw.htmlTemplate),
    inlineImages: parseEmailInlineImages(raw.inlineImages)
  };
}

function parseEmailInlineImages(value: unknown): EmailInlineImage[] {
  if (value == null) {
    return [];
  }
  if (!Array.isArray(value)) {
    throw new Error('Invalid email default signature');
  }
  return value.map((item) => {
    if (!item || typeof item !== 'object' || Array.isArray(item)) {
      throw new Error('Invalid email default signature');
    }
    const raw = item as Record<string, unknown>;
    return {
      cid: parseString(raw.cid),
      fileCode: parseString(raw.fileCode)
    };
  });
}

function parseDingTalkGroupOption(value: unknown): DingTalkGroupOption {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid DingTalk group option');
  }
  const raw = value as Record<string, unknown>;
  return {
    accountId: internalId(raw.accountId),
    groupCode: parseString(raw.groupCode),
    groupName: parseString(raw.groupName),
    robotName: parseOptionalString(raw.robotName)
  };
}

function parseDingTalkRobotConfiguration(value: unknown): DingTalkRobotConfiguration | undefined {
  if (value == null) return undefined;
  const raw = objectValue(value);
  return {
    endpoint: parseString(raw.endpoint),
    tokenCredentialId: raw.tokenCredentialId == null ? undefined : internalId(raw.tokenCredentialId),
    signingCredentialId: raw.signingCredentialId == null ? undefined : internalId(raw.signingCredentialId),
    tokenBindingId: raw.tokenBindingId == null ? undefined : internalId(raw.tokenBindingId),
    signingBindingId: raw.signingBindingId == null ? undefined : internalId(raw.signingBindingId),
    policyRevision: versionString(raw.policyRevision)
  };
}

function parseMessageChannelAccount(value: unknown): MessageChannelAccount {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid message channel account');
  }
  const raw = value as Record<string, unknown>;
  return {
    httpEndpointProfileId: raw.httpEndpointProfileId == null ? undefined : internalId(raw.httpEndpointProfileId),
    callbackPath: parseOptionalString(raw.callbackPath),
    dingTalkConfiguration: parseDingTalkRobotConfiguration(raw.dingTalkConfiguration),
    id: internalId(raw.id),
    channel: parseEnum<MessageChannel>(raw.channel, messageChannelValues),
    providerCode: parseString(raw.providerCode),
    accountName: parseString(raw.accountName),
    senderName: parseOptionalString(raw.senderName),
    senderAddress: parseOptionalString(raw.senderAddress),
    priority: parseNumber(raw.priority),
    status: parseEnum<MessageChannelAccountStatus>(raw.status, messageChannelAccountStatusValues),
    configPayload: parseOptionalString(raw.configPayload) ?? '{}',
    robotName: parseOptionalString(raw.robotName),
    atAll: parseBoolean(raw.atAll),
    credentialConfigured: parseBoolean(raw.credentialConfigured),
    dailyQuota: parseOptionalNumber(raw.dailyQuota),
    monthlyQuota: parseOptionalNumber(raw.monthlyQuota),
    createdAt: parseString(raw.createdAt),
    updatedAt: parseString(raw.updatedAt),
    versionNo: versionString(raw.versionNo)
  };
}

function requireNotificationOwnerScope<T extends { tenantId: string | null }>(
  value: T, ownerScope: NotificationMetadataOwnerScope
): T {
  if (notificationOwnerScope(value) !== ownerScope) throw new Error('Notification owner scope mismatch');
  return value;
}

function parseMessageTemplate(value: unknown): MessageTemplate {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid message template');
  }
  const raw = value as RawMessageTemplate;

  return {
    id: internalId(raw.id),
    appId: internalId(raw.appId),
    tenantId: raw.tenantId === null ? null : internalId(raw.tenantId),
    templateCode: parseString(raw.templateCode),
    templateName: parseString(raw.templateName),
    channels: parseChannels(raw.channels),
    contentFormat: parseEnum<MessageContentFormat>(raw.contentFormat, messageContentFormatValues),
    messageType: parseEnum<MessageType>(raw.messageType, [
      'TRANSACTIONAL',
      'COMPLIANCE',
      'SECURITY',
      'VERIFICATION',
      'OPERATIONS'
    ]),
    languageTag: parseString(raw.languageTag),
    version: parseNumber(raw.version),
    status: parseEnum<MessageTemplateStatus>(raw.status, ['DRAFT', 'PUBLISHED', 'ARCHIVED']),
    subjectTemplate: parseOptionalString(raw.subjectTemplate),
    bodyTemplate: parseString(raw.bodyTemplate),
    providerTemplateId: parseOptionalString(raw.providerTemplateId),
    variablesSchema: parseString(raw.variablesSchema),
    configPayload: parseString(raw.configPayload),
    publishedAt: parseOptionalString(raw.publishedAt),
    publishedBy: raw.publishedBy == null ? undefined : internalId(raw.publishedBy),
    createdBy: internalId(raw.createdBy),
    updatedBy: internalId(raw.updatedBy),
    createdAt: parseString(raw.createdAt),
    updatedAt: parseString(raw.updatedAt),
    versionNo: versionString(raw.versionNo),
    livePublishedVersion: parseOptionalNumber(raw.livePublishedVersion),
    latestVersion: parseOptionalNumber(raw.latestVersion),
    versionCount: parseOptionalNumber(raw.versionCount)
  };
}

function parseMessageEventRule(value: unknown): MessageEventRule {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid message event rule');
  }
  const raw = value as RawMessageEventRule;
  return {
    id: internalId(raw.id),
    appId: internalId(raw.appId),
    tenantId: raw.tenantId === null ? null : internalId(raw.tenantId),
    ruleCode: parseString(raw.ruleCode),
    mqBindingCode: parseMqBindingCode(raw.mqBindingCode),
    ruleName: parseString(raw.ruleName),
    triggerKind: parseEnum<MessageTriggerKind>(raw.triggerKind, ['EVENT', 'ACTION']),
    triggerCode: parseString(raw.triggerCode),
    triggerOutcome: parseOptionalString(raw.triggerOutcome),
    triggerSchemaVersion: parseNumber(raw.triggerSchemaVersion),
    status: parseEnum<MessageEventRuleStatus>(raw.status, ['DRAFT', 'ENABLED', 'DISABLED', 'WITHDRAWN']),
    priority: parseNumber(raw.priority),
    conditionPayload: parseString(raw.conditionPayload),
    recipientStrategy: parseString(raw.recipientStrategy),
    templateBindings: parseString(raw.templateBindings),
    contextEnrichments: parseOptionalString(raw.contextEnrichments) ?? '[]',
    throttlePolicy: parseString(raw.throttlePolicy),
    idempotencyPolicy: parseString(raw.idempotencyPolicy),
    bizType: parseOptionalString(raw.bizType),
    bizId: parseOptionalString(raw.bizId),
    createdBy: internalId(raw.createdBy),
    updatedBy: internalId(raw.updatedBy),
    createdAt: parseString(raw.createdAt),
    updatedAt: parseString(raw.updatedAt),
    versionNo: versionString(raw.versionNo),
    publicationVersion: versionString(raw.publicationVersion),
    draftRevisionId: raw.draftRevisionId === null ? null : internalId(raw.draftRevisionId),
    publishedRevisionId: raw.publishedRevisionId === null ? null : internalId(raw.publishedRevisionId)
  };
}

function parseTriggerDefinition(value: unknown): TriggerDefinition {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid trigger definition');
  }
  const raw = value as Record<string, unknown>;
  const fields = parseTriggerArray(raw.fields, parseTriggerField);
  return {
    kind: parseEnum<MessageTriggerKind>(raw.kind, ['EVENT', 'ACTION']),
    code: parseString(raw.code),
    displayName: parseString(raw.displayName),
    description: parseOptionalString(raw.description),
    sourceModule: parseString(raw.sourceModule),
    schemaVersion: parseNumber(raw.schemaVersion),
    outcome: parseOptionalString(raw.outcome),
    fields,
    templateVariables: parseTriggerArray(raw.templateVariables, parseTriggerVariable),
    eventPayloadVariables: parseTriggerArray(raw.eventPayloadVariables, parseTriggerVariable),
    conditionFields: parseTriggerArray(raw.conditionFields, parseTriggerField),
    defaultBizType: parseOptionalString(raw.defaultBizType),
    recommendedStrategyTypes: parseStringArray(raw.recommendedStrategyTypes),
    sampleVariables: parseStringRecord(raw.sampleVariables),
    availableContextEnrichers: parseTriggerArray(raw.availableContextEnrichers, parseContextEnrichmentDefinition),
    resolvedTemplateVariables: parseTriggerArray(raw.resolvedTemplateVariables, parseTriggerVariable)
  };
}

function parseTriggerArray<T>(value: unknown, parse: (item: unknown) => T): T[] {
  if (!Array.isArray(value)) {
    throw new Error('Invalid trigger definition');
  }
  return value.map(parse);
}

function parseContextEnrichmentDefinition(value: unknown): ContextEnrichmentDefinition {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid context enrichment definition');
  }
  const raw = value as Record<string, unknown>;
  return {
    enricherType: parseString(raw.enricherType),
    displayName: parseString(raw.displayName),
    description: parseOptionalString(raw.description),
    sourceModule: parseString(raw.sourceModule),
    applicableTriggerCodes: parseStringArray(raw.applicableTriggerCodes),
    requiredFields: parseStringArray(raw.requiredFields),
    variables: Array.isArray(raw.variables) ? raw.variables.map(parseTriggerVariable) : []
  };
}

function parseTriggerField(value: unknown): TriggerFieldDefinition {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid trigger field');
  }
  const raw = value as Record<string, unknown>;
  return {
    fieldName: parseString(raw.fieldName),
    fieldType: parseString(raw.fieldType),
    required: parseBoolean(raw.required),
    conditionAllowed: parseBoolean(raw.conditionAllowed),
    templateAllowed: parseBoolean(raw.templateAllowed),
    description: parseOptionalString(raw.description)
  };
}

function parseTriggerVariable(value: unknown): TriggerVariableDefinition {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid trigger variable');
  }
  const raw = value as Record<string, unknown>;
  return {
    fieldName: parseString(raw.fieldName),
    fieldType: parseString(raw.fieldType),
    required: parseBoolean(raw.required),
    description: parseOptionalString(raw.description)
  };
}

function parseRecipientStrategyDefinition(value: unknown): RecipientStrategyDefinition {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid recipient strategy');
  }
  const raw = value as Record<string, unknown>;
  return {
    strategyType: parseString(raw.strategyType),
    displayName: parseString(raw.displayName),
    description: parseOptionalString(raw.description),
    sourceModule: parseString(raw.sourceModule),
    supportedChannels: parseChannels(raw.supportedChannels),
    defaultChannels: Array.isArray(raw.defaultChannels)
      ? raw.defaultChannels.map((item) => parseEnum<MessageChannel>(item, messageChannelValues))
      : [],
    configSchema:
      raw.configSchema && typeof raw.configSchema === 'object' && !Array.isArray(raw.configSchema)
        ? (raw.configSchema as Record<string, unknown>)
        : {},
    requiresBizReference: parseBoolean(raw.requiresBizReference),
    defaultConfigPayload: parseObject(raw.defaultConfigPayload),
    configUiSchema: parseObject(raw.configUiSchema),
    applicableTriggers: Array.isArray(raw.applicableTriggers)
      ? raw.applicableTriggers.map(parseRecipientStrategyTriggerReference)
      : [],
    examples: Array.isArray(raw.examples) ? raw.examples.map(parseRecipientStrategyExample) : [],
    warnings: parseStringArray(raw.warnings)
  };
}

function parseRecipientStrategyTriggerReference(value: unknown): RecipientStrategyTriggerReference {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid recipient strategy trigger reference');
  }
  const raw = value as Record<string, unknown>;
  return {
    kind: parseEnum<MessageTriggerKind>(raw.kind, ['EVENT', 'ACTION']),
    code: parseString(raw.code),
    schemaVersion: parseOptionalNumber(raw.schemaVersion),
    outcome: parseOptionalString(raw.outcome)
  };
}

function parseRecipientStrategyExample(value: unknown): RecipientStrategyExample {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid recipient strategy example');
  }
  const raw = value as Record<string, unknown>;
  return {
    title: parseString(raw.title),
    description: parseOptionalString(raw.description),
    configPayload: parseObject(raw.configPayload)
  };
}

function parseRecipientLookupDefinition(value: unknown): RecipientLookupDefinition {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid recipient lookup definition');
  }
  const raw = value as Record<string, unknown>;
  const fields = Array.isArray(raw.fields) ? raw.fields.map(parseRecipientLookupFieldDefinition) : [];
  if (fields.length === 0) {
    throw new Error('Invalid recipient lookup definition');
  }
  return {
    lookupKey: parseString(raw.lookupKey),
    displayName: parseString(raw.displayName),
    description: parseOptionalString(raw.description),
    sourceModule: parseString(raw.sourceModule),
    supportedBizTypes: parseStringArray(raw.supportedBizTypes),
    fields
  };
}

function parseRecipientLookupFieldDefinition(value: unknown): RecipientLookupFieldDefinition {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid recipient lookup field');
  }
  const raw = value as Record<string, unknown>;
  return {
    fieldKey: parseString(raw.fieldKey),
    displayName: parseString(raw.displayName),
    description: parseOptionalString(raw.description),
    recipientType: parseEnum<MessageRecipientType>(raw.recipientType, messageRecipientTypeValues),
    supportedChannels: parseChannels(raw.supportedChannels),
    required: parseBoolean(raw.required)
  };
}

function parseMessageEventRuleTestResult(value: unknown): MessageEventRuleTestResult {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid message event rule test result');
  }
  const raw = value as Record<string, unknown>;
  const renderedBindings = Array.isArray(raw.renderedBindings)
    ? raw.renderedBindings.map((item) => {
        if (!item || typeof item !== 'object') {
          throw new Error('Invalid rendered binding');
        }
        const binding = item as Record<string, unknown>;
        return {
          channel: parseEnum<MessageChannel>(binding.channel, messageChannelValues),
          contentFormat: parseEnum<MessageContentFormat>(
            binding.contentFormat,
            messageContentFormatValues
          ),
          templateCode: parseString(binding.templateCode),
          templateVersion: parseOptionalNumber(binding.templateVersion),
          subject: parseOptionalString(binding.subject),
          body: parseString(binding.body)
        };
      })
    : [];
  const recipientDiagnostics = Array.isArray(raw.recipientDiagnostics)
    ? raw.recipientDiagnostics.map((item) => {
        if (!item || typeof item !== 'object') {
          throw new Error('Invalid recipient diagnostic');
        }
        const diagnostic = item as Record<string, unknown>;
        return {
          strategyType: parseString(diagnostic.strategyType),
          status: parseString(diagnostic.status),
          resolvedCount: parseNumber(diagnostic.resolvedCount),
          detail: parseOptionalString(diagnostic.detail)
        };
      })
    : [];
  const deliveries = Array.isArray(raw.deliveries)
    ? raw.deliveries.map(parseMessageTestDeliverySummary)
    : [];
  const triggerKey =
    raw.triggerKey && typeof raw.triggerKey === 'object' && !Array.isArray(raw.triggerKey)
      ? (raw.triggerKey as MessageEventRuleTestResult['triggerKey'])
      : undefined;
  return {
    dryRun: parseBoolean(raw.dryRun),
    success: parseBoolean(raw.success),
    status: parseString(raw.status),
    message: parseOptionalString(raw.message),
    ruleCode: parseOptionalString(raw.ruleCode),
    triggerKey,
    ruleStatus:
      raw.ruleStatus == null
        ? undefined
        : parseEnum<MessageEventRuleStatus>(raw.ruleStatus, ['DRAFT', 'ENABLED', 'DISABLED', 'WITHDRAWN']),
    renderedBindings,
    recipientDiagnostics,
    requestId: raw.requestId == null ? undefined : internalId(raw.requestId),
    deliveries
  };
}

function parseMessageTemplateTestResult(value: unknown): MessageTemplateTestResult {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('Invalid message template test result');
  }
  const raw = value as Record<string, unknown>;
  if (!Array.isArray(raw.renderedTemplates) || !Array.isArray(raw.deliveries)) {
    throw new Error('Invalid message template test result');
  }
  return {
    dryRun: parseBoolean(raw.dryRun),
    success: parseBoolean(raw.success),
    status: parseString(raw.status),
    message: parseOptionalString(raw.message),
    templateId: internalId(raw.templateId),
    templateCode: parseString(raw.templateCode),
    templateVersion: parseNumber(raw.templateVersion),
    templateStatus: parseEnum<MessageTemplateStatus>(raw.templateStatus, ['DRAFT', 'PUBLISHED', 'ARCHIVED']),
    renderedTemplates: raw.renderedTemplates.map(parseMessageTemplateTestPreview),
    requestId: raw.requestId == null ? undefined : internalId(raw.requestId),
    deliveries: raw.deliveries.map(parseMessageTestDeliverySummary)
  };
}

function parseMessageTemplateTestPreview(value: unknown): MessageTemplateTestPreview {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('Invalid message template test preview');
  }
  const raw = value as Record<string, unknown>;
  if (!Array.isArray(raw.inlineImages) || !Array.isArray(raw.attachments)) {
    throw new Error('Invalid message template test preview');
  }
  return {
    channel: parseEnum<MessageChannel>(raw.channel, messageChannelValues),
    contentFormat: parseEnum<MessageContentFormat>(raw.contentFormat, messageContentFormatValues),
    subject: parseOptionalString(raw.subject),
    body: parseString(raw.body),
    emailSignatureMode: parseOptionalString(raw.emailSignatureMode),
    inlineImages: raw.inlineImages.map((item) => {
      if (!item || typeof item !== 'object' || Array.isArray(item)) {
        throw new Error('Invalid email inline image summary');
      }
      const image = item as Record<string, unknown>;
      return {
        cid: parseString(image.cid),
        filename: parseString(image.filename),
        contentType: parseOptionalString(image.contentType),
        sizeBytes: image.sizeBytes == null ? undefined : longNumber(image.sizeBytes)
      };
    }),
    attachments: raw.attachments.map((item) => {
      if (!item || typeof item !== 'object' || Array.isArray(item)) {
        throw new Error('Invalid email attachment summary');
      }
      const attachment = item as Record<string, unknown>;
      return {
        filename: parseOptionalString(attachment.filename) ?? '未命名附件',
        contentType: parseOptionalString(attachment.contentType),
        sizeBytes: attachment.sizeBytes == null ? undefined : longNumber(attachment.sizeBytes),
        resolutionStatus: parseOptionalString(attachment.resolutionStatus),
        errorCode: parseOptionalString(attachment.errorCode)
      };
    })
  };
}

function parseMessageTestDeliverySummary(value: unknown): MessageTestDeliverySummary {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('Invalid delivery summary');
  }
  const delivery = value as Record<string, unknown>;
  return {
    asyncJobId: delivery.asyncJobId == null ? undefined : internalId(delivery.asyncJobId),
    id: internalId(delivery.id),
    channel: parseEnum<MessageChannel>(delivery.channel, messageChannelValues),
    status: parseEnum<MessageDeliveryStatus>(delivery.status, messageDeliveryStatusValues),
    target: parseString(delivery.target),
    providerCode: parseOptionalString(delivery.providerCode),
    providerStatus: parseOptionalString(delivery.providerStatus),
    providerErrorCode: parseOptionalString(delivery.providerErrorCode)
  };
}

function parseMessageEventRuleValidationResult(value: unknown): MessageEventRuleValidationResult {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid message event rule validation result');
  }
  const raw = value as Record<string, unknown>;
  return {
    valid: parseBoolean(raw.valid),
    issues: parseValidationIssues(raw.issues),
    warnings: parseValidationIssues(raw.warnings)
  };
}

function parseValidationIssues(value: unknown): MessageEventRuleValidationIssue[] {
  if (value == null) {
    return [];
  }
  if (!Array.isArray(value)) {
    throw new Error('Invalid message event rule validation issues');
  }
  return value.map((item) => {
    if (!item || typeof item !== 'object' || Array.isArray(item)) {
      throw new Error('Invalid message event rule validation issue');
    }
    const raw = item as Record<string, unknown>;
    return {
      field: parseOptionalString(raw.field),
      errorCode: parseString(raw.errorCode),
      message: parseString(raw.message)
    };
  });
}

function parseRecipientStrategyEstimateResult(value: unknown): RecipientStrategyEstimateResult {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid recipient strategy estimate result');
  }
  const raw = value as Record<string, unknown>;
  const samples = Array.isArray(raw.samples) ? raw.samples : [];
  return {
    strategyType: parseString(raw.strategyType),
    totalCount: parseNumber(raw.totalCount),
    truncated: parseBoolean(raw.truncated),
    samples: samples.map((item) => {
      if (!item || typeof item !== 'object' || Array.isArray(item)) {
        throw new Error('Invalid recipient strategy estimate sample');
      }
      const sample = item as Record<string, unknown>;
      return {
        displayNameMasked: parseOptionalString(sample.displayNameMasked),
        primaryOrgName: parseOptionalString(sample.primaryOrgName)
      };
    })
  };
}

function omitUndefined<T extends Record<string, unknown>>(value: T): Record<string, unknown> {
  return Object.fromEntries(Object.entries(value).filter(([, item]) => item !== undefined));
}

function parseString(value: unknown) {
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error('Invalid message template');
  }
  return value;
}

function parseOptionalString(value: unknown) {
  if (value == null) {
    return undefined;
  }
  if (typeof value !== 'string') {
    throw new Error('Invalid message template');
  }
  return value;
}

function parseStringArray(value: unknown) {
  if (value == null) {
    return [];
  }
  if (!Array.isArray(value)) {
    throw new Error('Invalid message template');
  }
  return value.map(parseString);
}

function parseStringRecord(value: unknown) {
  if (value == null) {
    return {};
  }
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('Invalid message template');
  }
  return Object.entries(value as Record<string, unknown>).reduce<Record<string, string>>((result, [key, item]) => {
    if (typeof item !== 'string') {
      throw new Error('Invalid message template');
    }
    result[key] = item;
    return result;
  }, {});
}

function parseObject(value: unknown) {
  if (value == null) {
    return {};
  }
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('Invalid message template');
  }
  return value as Record<string, unknown>;
}

function parseChannels(value: unknown) {
  if (!Array.isArray(value) || value.length === 0) {
    throw new Error('Invalid message template');
  }
  return value.map((item) => parseEnum<MessageChannel>(item, messageChannelValues));
}

function parseNumber(value: unknown) {
  if (typeof value === 'number' && Number.isInteger(value) && value >= -2147483648 && value <= 2147483647) return value;
  throw new Error('Invalid message template');
}

function parseOptionalNumber(value: unknown) {
  if (value == null) {
    return undefined;
  }
  return parseNumber(value);
}

function parseEnum<T extends string>(value: unknown, candidates: readonly T[]) {
  if (typeof value !== 'string' || !candidates.includes(value as T)) {
    throw new Error('Invalid message template');
  }
  return value as T;
}


export type NotificationMqTarget = { code: string; name: string; brokerType: string; destinationLabel: string };
export type NotificationDeliveryOptions = {
  mode: 'THREAD' | 'MQ'; canSelectTarget: boolean; defaultAvailable: boolean;
  defaultState: 'UNCONFIGURED' | 'AVAILABLE' | 'UNAVAILABLE';
  defaultTarget: NotificationMqTarget | null; selectedTarget: NotificationMqTarget | null;
  items: NotificationMqTarget[]; total: number; pageNo: number; pageSize: number;
};
export type SendManualNotificationPayload = {
  messageType: MessageType; bizType: string; bizId: string; variables: Record<string, string>;
  templateBindings: TemplateBinding[]; recipientStrategies: RecipientStrategyBinding[];
  idempotencyKey: string; rateLimitSeconds: number; mqBindingCode: string | null;
};
export type NotificationRequestStatus = 'CREATED' | 'RENDERED' | 'DISPATCHING' | 'COMPLETED' | 'PARTIAL_FAILED' | 'FAILED' | 'CANCELLED';
export type ManualNotificationAcceptance = { requestId: string; requestStatus: NotificationRequestStatus; deliveries: Array<Pick<MessageDelivery,'id' | 'requestId' | 'channel' | 'status'>> };
function parseMqBindingCode(value: unknown): string | null {
  if (value === null) return null;
  if (typeof value !== 'string' || !/^[a-z0-9][a-z0-9._-]{1,127}$/.test(value)) throw new Error('Invalid notification MQ target');
  return value;
}
function parseMqTarget(value: unknown): NotificationMqTarget {
  const raw = objectValue(value); const code = parseMqBindingCode(raw.code);
  if (!code) throw new Error('Invalid notification MQ target');
  return { code, name: parseString(raw.name), brokerType: parseEnum(raw.brokerType, ['KAFKA','ROCKETMQ','RABBITMQ']), destinationLabel: parseString(raw.destinationLabel) };
}
export async function listNotificationDeliveryOptions(query: { keyword?: string; selectedCode?: string | null; pageNo: number; pageSize: number }): Promise<NotificationDeliveryOptions> {
  integerValue(query.pageNo,1); integerValue(query.pageSize,1);
  if (query.pageSize > 100) throw new Error('Invalid target page size');
  const params = new URLSearchParams({ pageNo: String(query.pageNo), pageSize: String(query.pageSize) });
  if (query.keyword) params.set('keyword',query.keyword);
  if (query.selectedCode != null) params.set('selectedCode',parseMqBindingCode(query.selectedCode)!);
  const raw = objectValue(await requestJson<unknown>(`/notifications/delivery-options?${params}`));
  if (!Array.isArray(raw.items) || raw.items.length > 100) throw new Error('Invalid notification target page');
  const pageSize = integerValue(raw.pageSize,1);
  if (pageSize > 100 || raw.items.length > pageSize) throw new Error('Invalid notification target page');
  const defaultState = parseEnum(raw.defaultState, ['UNCONFIGURED', 'AVAILABLE', 'UNAVAILABLE']);
  const defaultAvailable = parseBoolean(raw.defaultAvailable);
  const defaultTarget = raw.defaultTarget === null ? null : parseMqTarget(raw.defaultTarget);
  if (defaultAvailable !== (defaultState === 'AVAILABLE') || defaultAvailable !== (defaultTarget !== null)) throw new Error('Invalid notification default state');
  return { mode: parseEnum(raw.mode,['THREAD','MQ']), canSelectTarget: parseBoolean(raw.canSelectTarget), defaultAvailable, defaultState, defaultTarget,
    selectedTarget: raw.selectedTarget === null ? null : parseMqTarget(raw.selectedTarget),
    items: raw.items.map(parseMqTarget), total: longNumber(raw.total), pageNo: integerValue(raw.pageNo,1), pageSize };
}
export async function sendManualNotification(payload: SendManualNotificationPayload): Promise<ManualNotificationAcceptance> {
  parseString(payload.bizType); parseString(payload.bizId);
  const code = parseMqBindingCode(payload.mqBindingCode);
  const raw = objectValue(await requestJson<unknown>('/notifications/requests/manual', { method: 'POST', body: JSON.stringify({ ...payload, mqBindingCode: code }) }));
  const request = objectValue(raw.request);
  if (!Array.isArray(raw.deliveries)) throw new Error('Invalid notification admission');
  const requestId = internalId(request.id);
  const deliveries = raw.deliveries.map(value => {
    const row = objectValue(value);
    const deliveryRequestId = internalId(row.requestId);
    if (deliveryRequestId !== requestId) throw new Error('Invalid notification admission');
    return { id: internalId(row.id), requestId: deliveryRequestId, channel: parseEnum(row.channel,messageChannelValues), status: parseEnum(row.status,messageDeliveryStatusValues) };
  });
  return { requestId, requestStatus: parseEnum(request.status, ['CREATED','RENDERED','DISPATCHING','COMPLETED','PARTIAL_FAILED','FAILED','CANCELLED'] as const), deliveries };
}
