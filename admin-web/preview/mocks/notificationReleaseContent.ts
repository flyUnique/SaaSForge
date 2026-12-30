import type { TemplateBinding } from '../../../packages/platform-console/src/shared/api/notificationApi';
import type { NotificationCatalog } from './notificationApplication';
import type { DescribeUpload } from './notificationEmail';
import type { ReleaseSnapshot } from './portableResources';
import { canonicalChecksum, MockFailure, type Fields } from './runtime';

export function ruleSnapshot(row: Fields) {
  return {
    ruleCode: row.ruleCode,
    ruleName: row.ruleName,
    triggerKey: {
      kind: row.triggerKind,
      code: row.triggerCode,
      outcome: row.triggerOutcome ?? null,
      schemaVersion: row.triggerSchemaVersion
    },
    priority: row.priority,
    conditionPayload: row.conditionPayload,
    recipientStrategy: row.recipientStrategy,
    templateBindings: row.templateBindings,
    contextEnrichments: row.contextEnrichments,
    throttlePolicy: row.throttlePolicy,
    idempotencyPolicy: row.idempotencyPolicy,
    bizType: row.bizType ?? null,
    bizId: row.bizId ?? null,
    mqBindingCode: row.mqBindingCode
  };
}

export function templateCodes(binding: TemplateBinding) {
  return new Set([binding.templateCode, ...(binding.templateRoutes ?? []).map((item) => item.templateCode)]);
}
function contracts() {
  const requirements: NonNullable<ReleaseSnapshot['requirements']> = [];
  const capabilities: NonNullable<ReleaseSnapshot['capabilities']> = [];
  async function capability(kind: string, code: string, facts: Fields, contractVersion = '1') {
    if (!capabilities.some((item) => item.kind === kind && item.code === code))
      capabilities.push({ kind, code, contractVersion, contractDigest: await canonicalChecksum(facts) });
  }
  async function reference(namespace: string, facts: Fields) {
    const contract = { schemaVersion: 1, namespace, schemaDigest: await canonicalChecksum(facts) };
    requirements.push({ kind: 'BUSINESS_REFERENCE', slot: namespace + '.' + requirements.length, contract });
  }
  return { requirements, capabilities, capability, reference };
}

export async function ruleContracts(rule: Fields, bindings: TemplateBinding[]) {
  const { requirements, capabilities, capability, reference } = contracts();
  const trigger = ruleSnapshot(rule).triggerKey;
  await capability('NOTIFICATION_' + trigger.kind, String(trigger.code), trigger, String(trigger.schemaVersion));
  if (rule.mqBindingCode) await reference('notification.rule.mq-target', { schemaVersion: 1 });
  if (rule.bizId) await reference('notification.rule.business.' + rule.bizType, { bizType: rule.bizType });
  for (const item of JSON.parse(String(rule.recipientStrategy))) {
    const config = item.configPayload ?? {};
    await capability('NOTIFICATION_RECIPIENT', item.strategyType, { channels: item.channels });
    if (item.strategyType === 'FIXED_RECIPIENTS') {
      for (const recipient of config.recipients ?? []) {
        const { recipientType, channels } = recipient;
        await reference('notification.rule.recipient.' + recipientType, { recipientType, channels });
      }
    }
    if (item.strategyType === 'IAM_AUDIENCE') {
      for (const field of ['userIds', 'roleIds', 'orgIds'])
        for (let i = 0; i < (config[field]?.length ?? 0); i++)
          await reference('notification.rule.iam.' + field, { field });
    }
    if (item.strategyType === 'BIZ_REFERENCE_RECIPIENT')
      await capability('NOTIFICATION_BIZ_LOOKUP', config.lookupKey, { schemaVersion: 1 });
  }
  for (const binding of bindings)
    if (binding.routeStrategy)
      await capability('NOTIFICATION_TEMPLATE_ROUTE', binding.routeStrategy.strategyType, { channel: binding.channel });
  for (const item of JSON.parse(String(rule.contextEnrichments)))
    await capability('NOTIFICATION_CONTEXT_ENRICHER', item.enricherType, { schemaVersion: 1 });
  return { requirements, capabilities };
}

const configReferences = {
  signName: 'SIGN_NAME',
  globalFrom: 'GLOBAL_FROM',
  globalRegion: 'GLOBAL_REGION',
  globalEndpointOverride: 'GLOBAL_ENDPOINT',
  globalChannelId: 'GLOBAL_CHANNEL',
  globalTaskId: 'GLOBAL_TASK'
};
export async function templateContracts(row: Fields) {
  const { requirements, capabilities, capability, reference } = contracts();
  const config = JSON.parse(String(row.configPayload));
  const channels = [...(row.channels as string[])].sort();
  const sendMode = config.providerSendMode ?? 'TEMPLATE_CODE';
  for (const channel of channels) {
    requirements.push({
      kind: 'MESSAGE_PROVIDER',
      slot: 'message-provider.' + channel.toLowerCase(),
      contract: {
        schemaVersion: 1,
        channel,
        contentFormat: row.contentFormat,
        providerSendMode: channel === 'SMS' ? sendMode : null,
        routingMode: channel === 'DINGTALK' ? 'RUNTIME_GROUP' : null
      }
    });
  }
  const refs: Record<string, unknown> = {
    PROVIDER_TEMPLATE: row.providerTemplateId,
    NAVIGATION_TARGET: config.actionPayload?.target,
    NAVIGATION_PATH: config.actionPayload?.path
  };
  for (const [key, name] of Object.entries(configReferences)) refs[name] = config[key];
  for (const [referenceType, value] of Object.entries(refs)) {
    if (value != null)
      await reference('notification.template.' + referenceType.toLowerCase(), {
        schemaVersion: 1,
        referenceType,
        channels,
        contentFormat: row.contentFormat,
        sendMode,
        providerParameterKeys: config.providerParameterKeys ?? [],
        variablesSchema: JSON.parse(String(row.variablesSchema))
      });
  }
  await capability('MESSAGE_TEMPLATE_RENDERER', 'native', {
    schemaVersion: 1,
    formats: ['HTML', 'MARKDOWN', 'PLAIN_TEXT'],
    staticResources: ['EMAIL_ATTACHMENT', 'EMAIL_INLINE_IMAGE', 'EMAIL_SIGNATURE_IMAGE']
  });
  return { requirements, capabilities };
}

export type StaticFiles = Map<string, NonNullable<ReturnType<DescribeUpload>>>;
export function templateFiles(resources: NotificationCatalog, row: Fields) {
  const email = JSON.parse(String(row.configPayload)).email;
  const lookup = row.tenantId === null ? resources.sharedFile : resources.describe;
  const files: StaticFiles = new Map();
  function capture(items: Fields[] | undefined, bizRole: string) {
    for (const entry of items ?? []) {
      if (bizRole === 'email_attachment' && entry.source !== 'STATIC_FILE') continue;
      const code = String(entry.fileCode);
      const file = lookup(code, { bizType: 'message_template', bizId: String(row.id), bizRole });
      if (!file) throw new MockFailure('模板中的静态文件已不可用', 409);
      files.set(bizRole + ':' + code, file);
    }
  }
  capture(email?.attachments, 'email_attachment');
  capture(email?.inlineImages, 'email_inline_image');
  capture(email?.signature?.inlineImages, 'email_signature_image');
  return files;
}
