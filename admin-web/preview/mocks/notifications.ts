import { isInt32, isNonNegativeInt32 } from '../../../packages/platform-console/src/shared/utils/int32';
import type {
  RecipientStrategyBinding,
  TemplateBinding
} from '../../../packages/platform-console/src/shared/api/notificationApi';
import type { Directory } from './directory';
import { estimate, lookups, resolveRecipients, taskFields, taskSample, testTarget } from './notificationRecipients';
import { createNotificationAccounts, type NotificationTarget, type AccountCredentials } from './notificationAccounts';
import { createEmailRenderer, renderFragment } from './notificationEmail';
import { createDeliveries } from './deliveries';
import { createNotificationMqTargets } from './notificationTargets';
import type { createMessaging } from './messaging';
import type { Enqueue } from './operations';
import {
  matchesRuleTest,
  ruleTestBindings,
  templateTestChannels,
  templateTestVariables,
  validateEmailDefinition
} from './notificationValidation';
import type { PublicationAccess } from './intelligencePublication';
import type { NotificationCatalog } from './notificationApplication';
import { verificationRecipient, verificationTriggers } from './notificationSamples';
import { historyResult } from './history';
import { deliveryTemplateCode, notificationPublicationActions } from './notificationTemplates';
import {
  advance,
  keywordMatches,
  matchesFields,
  recentlyUpdatedFirst,
  pageOf,
  record,
  MockFailure,
  type DemoRequest,
  type Fields
} from './runtime';

const now = () => new Date().toISOString();
const recipientStrategies = [
  { strategyType: 'TASK_OWNER', displayName: '任务负责人', configUiSchema: {} },
  {
    strategyType: 'BIZ_REFERENCE_RECIPIENT',
    displayName: '业务对象收件人',
    configUiSchema: { editor: 'BIZ_REFERENCE_RECIPIENT' }
  },
  {
    strategyType: 'TRIGGER_FIELD_RECIPIENT',
    displayName: '触发字段收件人',
    configUiSchema: { editor: 'TRIGGER_FIELD_RECIPIENT' }
  },
  { strategyType: 'IAM_AUDIENCE', displayName: '组织与用户', configUiSchema: { editor: 'IAM_AUDIENCE' } },
  { strategyType: 'FIXED_RECIPIENTS', displayName: '固定收件人', configUiSchema: { editor: 'FIXED_RECIPIENTS' } }
].map((item) => ({
  ...item,
  sourceModule: 'iam',
  supportedChannels:
    item.strategyType === 'FIXED_RECIPIENTS' || item.strategyType === 'TRIGGER_FIELD_RECIPIENT'
      ? ['INBOX', 'EMAIL', 'SMS', 'DINGTALK', 'HTTP_CALLBACK']
      : ['INBOX', 'EMAIL'],
  defaultChannels: ['INBOX'],
  configSchema: {},
  requiresBizReference: item.strategyType === 'BIZ_REFERENCE_RECIPIENT',
  defaultConfigPayload: {},
  applicableTriggers: [],
  examples: [],
  warnings: []
}));
const definitions = ['EVENT', 'ACTION'].map((kind) => ({
  kind,
  code: kind === 'EVENT' ? 'task.completed' : 'task.assign',
  outcome: kind === 'ACTION' ? 'SUCCEEDED' : undefined,
  schemaVersion: 1,
  sourceModule: 'async-task',
  displayName: kind === 'EVENT' ? '任务完成' : '分配任务',
  fields: taskFields,
  templateVariables: taskFields,
  eventPayloadVariables: taskFields,
  defaultBizType: 'task',
  conditionFields: taskFields,
  recommendedStrategyTypes: ['TASK_OWNER'],
  sampleVariables: taskSample,
  availableContextEnrichers: [],
  resolvedTemplateVariables: taskFields
}));

function ruleSnapshot(row: Fields) {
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

function render(item: Fields, channel: unknown, variables: Fields = {}) {
  return {
    channel,
    templateCode: item.templateCode,
    templateVersion: item.version,
    templateId: item.id,
    messageType: item.messageType,
    contentFormat: item.contentFormat,
    subject: renderFragment(item.subjectTemplate, variables),
    body: renderFragment(item.bodyTemplate, variables),
    inlineImages: [],
    attachments: []
  };
}

export function createNotifications(
  resources: NotificationCatalog,
  messaging: ReturnType<typeof createMessaging>,
  enqueue: Enqueue,
  directory: Directory,
  notificationTarget: NotificationTarget,
  credentials: AccountCredentials,
  canAccess: PublicationAccess
) {
  const { appId, tenantId, metadata, catalog, next, describe, sharedFile } = resources;
  const accounts = createNotificationAccounts(tenantId, notificationTarget, credentials, canAccess);
  const email = createEmailRenderer(describe, accounts.signatureAccount, sharedFile);
  const targets = createNotificationMqTargets(messaging, canAccess);
  const deliveries = createDeliveries(tenantId, targets, enqueue, accounts.target);
  function validateRule(rule: Fields, owner: string | null) {
    if (!isNonNegativeInt32(rule.priority ?? 0)) throw new MockFailure('规则优先级必须是非负整数');
    if (!isNonNegativeInt32(rule.rateLimitSeconds ?? 0)) throw new MockFailure('限流秒数必须是非负整数');
    targets.planDelivery(rule.mqBindingCode);
    if (rule.triggerKind === 'ACTION' ? rule.triggerOutcome !== 'SUCCEEDED' : rule.triggerOutcome != null)
      throw new MockFailure('动作结果与触发类型不匹配', 400, 'NOTIFICATION_TRIGGER_INVALID');
    const bindings =
      typeof rule.templateBindings === 'string' ? JSON.parse(rule.templateBindings) : rule.templateBindings;
    for (const binding of bindings ?? []) catalog.validateBinding(owner, binding);
  }
  function publish(item: Fields) {
    if (!item.ruleCode) return catalog.changeStatus(item, 'PUBLISHED');
    if (!item.draftRevisionId) throw new MockFailure('请先保存草稿');
    validateRule(item, item.tenantId as string | null);
    Object.assign(item, {
      status: item.status === 'DISABLED' ? 'DISABLED' : 'ENABLED',
      publishedRevisionId: item.draftRevisionId,
      draftRevisionId: null,
      publicationVersion: String(Number(item.publicationVersion) + 1)
    });
    item.versionNo = String(Number(item.versionNo) + 1);
    item.updatedAt = now();
    return item;
  }
  function versions(request: DemoRequest) {
    const [, , , key] = request.path.split('/');
    const isRule = request.path.startsWith('/metadata-changes/MESSAGE_EVENT_RULE/');
    const scope = request.params.get('metadataScope') === 'APP' ? null : tenantId;
    const { rules, ruleHistory } = metadata(scope);
    const rule = isRule ? record(rules, (row) => row.id === key) : null;
    const owner = scope;
    return historyResult(
      request,
      () => {
        if (rule) {
          return (ruleHistory.get(key) ?? []).map((row, i) => {
            const id = String(row.draftRevisionId ?? row.publishedRevisionId);
            const draft = rule.draftRevisionId === id;
            const published = rule.publishedRevisionId === id;
            return {
              id,
              revisionNo: i + 1,
              versionNo: id,
              status: draft ? 'DRAFT' : published ? 'PUBLISHED' : 'HISTORICAL',
              effective: published && rule.status === 'ENABLED',
              changedAt: String(row.updatedAt),
              snapshot: ruleSnapshot(row),
              schemaVersion: 2,
              actions: notificationPublicationActions(draft),
              apply: () => publish(rule)
            };
          });
        }
        return catalog.revisions(scope, decodeURIComponent(key));
      },
      owner ? { scope: 'TENANT', tenantId, appId } : { scope: 'APP', appId }
    );
  }
  return (request: DemoRequest) => {
    const { path, params, method, body } = request;
    if (/^\/metadata-changes\/MESSAGE_(TEMPLATE|EVENT_RULE)\//.test(path)) return versions(request);
    if (method === 'GET' && (path.startsWith('/async-jobs') || path.startsWith('/notifications/deliveries')))
      deliveries.advance();
    if (!path.startsWith('/notifications/')) return;
    const result = deliveries.handle(request) ?? accounts.handle(request);
    if (result !== undefined) return result;
    const [, , resource, id, action] = path.split('/');
    const owner = (params.get('ownerScope') ?? body.ownerScope) === 'APP' ? null : tenantId;
    if (resource === 'templates' && !id && method === 'GET') return catalog.list(owner, params);
    const scoped = catalog.scoped(owner);
    // Publication checks the owner. Preview and delivery use the current tenant.
    const renderTemplate = (binding: TemplateBinding, code: string) =>
      render(catalog.requirePublished(tenantId, binding.channel, code), binding.channel, body.variables as Fields);
    function renderPreview(item: Fields, channel: string, variables: Fields, delivery = false) {
      const result = render(item, channel, variables);
      if (channel !== 'EMAIL') return result;
      try {
        validateEmailDefinition(item);
        return { ...result, ...email(item, result.body, variables) };
      } catch (error) {
        if (!delivery || !(error instanceof MockFailure)) throw error;
        return { ...result, providerErrorCode: error.code, providerErrorMessage: 'message delivery creation failed' };
      }
    }
    const renderDelivery = (binding: TemplateBinding, phone?: string) => {
      const code = deliveryTemplateCode(binding, phone);
      if (code)
        return renderPreview(
          catalog.requirePublished(tenantId, binding.channel, code),
          binding.channel,
          body.variables as Fields,
          true
        );
      return {
        ...renderTemplate(binding, binding.templateCode),
        providerErrorCode: 'NOTIFICATION_TEMPLATE_ROUTE_UNRESOLVED',
        providerErrorMessage: 'message delivery creation failed'
      };
    };
    if (resource === 'trigger-definitions')
      return [...definitions, ...verificationTriggers].filter((row) => matchesFields(params, row, ['kind', 'code']));
    if (resource === 'recipient-lookups')
      return lookups.filter(
        (row) =>
          matchesFields(params, row, ['sourceModule']) &&
          (!params.get('bizType') || row.supportedBizTypes.includes(params.get('bizType')!))
      );
    if (resource === 'recipient-strategies') {
      if (id === 'estimate') return estimate(directory, body);
      return [...recipientStrategies, verificationRecipient];
    }
    if (resource === 'requests' && id === 'manual') {
      if (!isInt32(body.rateLimitSeconds ?? 0)) throw new MockFailure('限流秒数必须是整数');
      const templates = (body.templateBindings as TemplateBinding[]).map((binding) => {
        // As in filterManualVariables, a missing candidate rejects the whole request before any delivery.
        catalog.requirePublished(tenantId, binding.channel, binding.templateCode);
        for (const route of binding.templateRoutes ?? [])
          catalog.requirePublished(tenantId, binding.channel, route.templateCode);
        return { channel: binding.channel, render: (phone?: string) => renderDelivery(binding, phone) };
      });
      const { messages } = resolveRecipients(
        directory,
        body.recipientStrategies as RecipientStrategyBinding[],
        body,
        templates
      );
      return deliveries.send(messages, String(body.idempotencyKey), body.mqBindingCode);
    }
    if (resource !== 'templates' && resource !== 'event-rules') return;
    const isRule = resource === 'event-rules';
    const { rules, ruleHistory } = metadata(owner);
    const list = isRule ? rules : scoped;
    if (id === 'codes') return scoped.filter((row) => row.templateCode === decodeURIComponent(action));
    if (id === 'validate') {
      try {
        if (isRule) validateRule(body, owner);
        return { valid: true, issues: [], warnings: [] };
      } catch (error) {
        if (!(error instanceof MockFailure)) throw error;
        const errorCode = error.code ?? 'NOTIFICATION_RULE_VALIDATION_FAILED';
        const field = errorCode.includes('TEMPLATE')
          ? 'templateBindings'
          : errorCode.includes('TRIGGER')
            ? 'trigger'
            : 'rule';
        return { valid: false, issues: [{ field, errorCode, message: error.message }], warnings: [] };
      }
    }
    if (!id && method === 'GET') {
      return pageOf(
        list
          .filter(
            (row) =>
              matchesFields(params, row, ['status']) &&
              keywordMatches(params, [String(row.ruleCode), String(row.ruleName), String(row.triggerCode ?? '')])
          )
          .sort(recentlyUpdatedFirst),
        params
      );
    }
    const current = id ? record(list, (row) => row.id === id) : undefined;
    if (current && action === 'test') {
      const identity = isRule
        ? {
            ruleCode: current.ruleCode,
            ruleStatus: current.status,
            triggerKey: {
              kind: current.triggerKind,
              code: current.triggerCode,
              outcome: current.triggerOutcome,
              schemaVersion: current.triggerSchemaVersion
            }
          }
        : {
            templateId: current.id,
            templateCode: current.templateCode,
            templateVersion: current.version,
            templateStatus: current.status
          };
      if (isRule && !matchesRuleTest(current, body)) {
        return {
          ...identity,
          dryRun: !body.liveSend,
          success: false,
          status: 'NO_MATCH',
          message: 'rule conditions do not match provided bizType/bizId',
          renderedBindings: [],
          recipientDiagnostics: [],
          deliveries: []
        };
      }
      if (isRule) validateRule(current, tenantId);
      const bindings = isRule ? ruleTestBindings(current, body) : [];
      const channels = isRule ? [] : templateTestChannels(current, body);
      const variables = isRule ? (body.variables as Fields) : templateTestVariables(current, body.variables);
      // A rule preview always renders the default template, even when a trial recipient is provided.
      const rendered = isRule
        ? bindings.map((binding) => renderTemplate(binding, binding.templateCode))
        : channels.map((channel) => renderPreview(current, channel, variables));
      const disabled = isRule && current.status === 'DISABLED';
      const target = body.liveSend
        ? testTarget(body.testChannel, accounts.enabled, body.testRecipient as Fields)
        : null;
      const diagnostics = !isRule
        ? []
        : target
          ? [
              {
                strategyType: 'FIXED_RECIPIENTS',
                status: 'RESOLVED',
                resolvedCount: 1,
                detail: '本次真发临时覆盖为 ' + target.description + '（规则原策略未改库）'
              }
            ]
          : resolveRecipients(directory, JSON.parse(String(current.recipientStrategy)), body, bindings).diagnostics;
      const sent = target
        ? deliveries.send(
            rendered.map((item, index) => ({
              ...(isRule
                ? renderDelivery(
                    bindings[index],
                    (body.testRecipient as { phoneNumber?: string } | undefined)?.phoneNumber
                  )
                : item),
              ...target.recipient
            })),
            undefined,
            isRule ? current.mqBindingCode : undefined
          )
        : null;
      const accepted = sent?.request.status === 'DISPATCHING';
      const failed = sent?.deliveries.find((item) => item.status === 'FAILED');
      return {
        dryRun: !body.liveSend,
        success: !failed,
        status: disabled ? 'RULE_DISABLED' : failed ? 'FAILED' : accepted ? 'ACCEPTED' : 'OK',
        message: disabled
          ? '规则已停用，干跑校验通过，真实发送将被拒绝'
          : failed
            ? failed.channel + ' 通道已调用但失败：' + failed.providerErrorCode + '。收件人：' + target?.description
            : undefined,
        requestId: sent?.request.id,
        deliveries:
          sent?.deliveries.map(
            ({ id, channel, status, providerCode, providerStatus, providerErrorCode, asyncJobId }) => ({
              id,
              channel,
              status,
              providerCode,
              providerStatus,
              providerErrorCode,
              target: target?.description,
              asyncJobId: channel === 'HTTP_CALLBACK' ? asyncJobId : undefined
            })
          ) ?? [],
        ...identity,
        ...(isRule
          ? { renderedBindings: rendered, recipientDiagnostics: diagnostics }
          : { renderedTemplates: rendered })
      };
    }
    if (current && action === 'publish') {
      if (
        isRule &&
        (body.metadataRevisionId !== current.draftRevisionId ||
          body.expectedContentRevision !== current.draftRevisionId)
      )
        throw new MockFailure('版本已变更，请刷新重试', 409);
      return publish(current);
    }
    if (current && isRule && (action === 'enable' || action === 'disable')) {
      if (!current.publishedRevisionId) throw new MockFailure('请先发布规则');
      const status = action === 'enable' ? 'ENABLED' : 'DISABLED';
      if (current.status === status) return current;
      if (status === 'ENABLED') {
        const published = record(
          ruleHistory.get(id) ?? [],
          (row) => (row.draftRevisionId ?? row.publishedRevisionId) === current.publishedRevisionId
        );
        validateRule(published, owner);
      }
      current.status = status;
      current.versionNo = String(Number(current.versionNo) + 1);
      current.updatedAt = now();
      return current;
    }
    if (current && !isRule && method === 'DELETE') return catalog.changeStatus(current, 'ARCHIVED');
    if (action || (!current && method !== 'POST') || (current && method !== 'PUT')) return;
    if (!isRule) return catalog.save(body, owner, current);
    const base = {
      ...current,
      ...body,
      appId,
      createdAt: current?.createdAt ?? now(),
      createdBy: '1001',
      updatedBy: '1001',
      id: current?.id ?? next(),
      tenantId: owner,
      updatedAt: now()
    };
    validateRule(body, owner);
    if (!current && list.some((r) => r.ruleCode === body.ruleCode)) throw new MockFailure('规则编码已存在');
    const item = {
      ...base,
      ruleCode: current?.ruleCode ?? body.ruleCode,
      priority: body.priority ?? 0,
      status: current?.status ?? 'DRAFT',
      versionNo: current?.versionNo ?? '1',
      triggerSchemaVersion: body.triggerSchemaVersion ?? 1,
      triggerOutcome: body.triggerOutcome ?? null,
      bizType: body.bizType ?? null,
      bizId: body.bizId ?? null,
      mqBindingCode: body.mqBindingCode ?? null,
      conditionPayload: '{}',
      recipientStrategy: JSON.stringify(body.recipientStrategies),
      templateBindings: JSON.stringify(body.templateBindings),
      contextEnrichments: JSON.stringify(body.contextEnrichments ?? []),
      throttlePolicy: JSON.stringify({ rateLimitSeconds: body.rateLimitSeconds }),
      idempotencyPolicy: '{}',
      publicationVersion: current ? advance(String(current.publicationVersion), body.expectedPublicationVersion) : '1',
      publishedRevisionId: current?.publishedRevisionId ?? null,
      draftRevisionId: next()
    };
    ruleHistory.set(String(item.id), [...(ruleHistory.get(id) ?? []), item]);
    if (current) Object.assign(current, item);
    else rules.unshift({ ...item });
    return item;
  };
}
