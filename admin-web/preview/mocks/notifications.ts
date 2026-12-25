import type { RecipientStrategyBinding } from '../../../packages/platform-console/src/shared/api/notificationApi';
import type { Directory } from './directory';
import { estimate, lookups, resolveRecipients, taskFields, taskSample, testTarget } from './notificationRecipients';
import { createNotificationAccounts, type NotificationTarget } from './notificationAccounts';
import { createDeliveries } from './deliveries';
import type { createMessaging } from './messaging';
import type { Enqueue } from './operations';
import { historyResult, publicationActions } from './history';
import {
  advance,
  keywordMatches,
  matchesFields,
  pageOf,
  record,
  MockFailure,
  type DemoRequest,
  type Fields
} from './runtime';

const now = () => new Date().toISOString();
const recipient = { strategyType: 'TASK_OWNER', channels: ['INBOX'], configPayload: {}, required: true };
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
    item.strategyType === 'FIXED_RECIPIENTS'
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
  function interpolate(text: unknown) {
    return String(text ?? '').replace(/(?:\$\{|\{\{)\s*([\w.]+)\s*\}\}?/g, (match, key) =>
      String(variables[key] ?? match)
    );
  }
  return {
    channel,
    templateCode: item.templateCode,
    templateVersion: item.version,
    templateId: item.id,
    messageType: item.messageType,
    contentFormat: item.contentFormat,
    subject: interpolate(item.subjectTemplate),
    body: interpolate(item.bodyTemplate),
    inlineImages: [],
    attachments: []
  };
}

export function createNotifications(
  tenantId: string,
  messaging: ReturnType<typeof createMessaging>,
  enqueue: Enqueue,
  directory: Directory,
  notificationTarget: NotificationTarget
) {
  const accounts = createNotificationAccounts(notificationTarget);
  const deliveries = createDeliveries(tenantId, messaging, enqueue, accounts.target);
  let seq = 11900;
  const next = () => String(++seq);
  const templates: Fields[] = [],
    rules: Fields[] = [];
  const common = {
    appId: '10',
    createdBy: '1001',
    updatedBy: '1001',
    createdAt: now(),
    updatedAt: now(),
    versionNo: '1'
  };
  for (const owner of [tenantId, null]) {
    const template = {
      ...common,
      tenantId: owner,
      templateCode: 'task-notice',
      templateName: '任务状态通知',
      channels: ['INBOX', 'EMAIL'],
      contentFormat: 'PLAIN_TEXT',
      messageType: 'TRANSACTIONAL',
      languageTag: 'zh-CN',
      version: 1,
      status: 'PUBLISHED',
      subjectTemplate: '任务状态',
      bodyTemplate: '任务状态已更新',
      variablesSchema: '{}',
      configPayload: '{}',
      publishedAt: now()
    };
    templates.push(
      { ...template, id: owner ? '601' : '611' },
      {
        ...template,
        id: owner ? '604' : '614',
        templateCode: 'job-hook',
        templateName: '任务回调',
        channels: ['HTTP_CALLBACK'],
        bodyTemplate: '{"status":"completed"}'
      }
    );
    rules.push({
      ...common,
      tenantId: owner,
      id: owner ? '801' : '811',
      ruleCode: 'task-completion',
      ruleName: '任务完成提醒',
      triggerKind: 'EVENT',
      triggerCode: 'task.completed',
      triggerSchemaVersion: 1,
      status: 'ENABLED',
      priority: 1,
      conditionPayload: '{}',
      recipientStrategy: JSON.stringify([recipient]),
      templateBindings: JSON.stringify([{ channel: 'INBOX', templateCode: 'task-notice', required: true }]),
      contextEnrichments: '[]',
      throttlePolicy: '{}',
      idempotencyPolicy: '{}',
      mqBindingCode: null,
      publicationVersion: '1',
      draftRevisionId: null,
      publishedRevisionId: next()
    });
  }
  // Staging appends a content revision. Enabling or publishing only moves the runtime state or its head.
  const ruleHistory = new Map<string, Fields[]>(rules.map((rule) => [String(rule.id), [{ ...rule }]]));
  const related = (item: Fields) =>
    templates.filter((row) => row.templateCode === item.templateCode && row.tenantId === item.tenantId);
  function publish(item: Fields) {
    if (item.ruleCode ? !item.draftRevisionId : item.status !== 'DRAFT') throw new MockFailure('请先保存草稿');
    if (item.ruleCode) {
      messaging.deliveryMode(item.mqBindingCode);
      Object.assign(item, {
        status: item.status === 'DISABLED' ? 'DISABLED' : 'ENABLED',
        publishedRevisionId: item.draftRevisionId,
        draftRevisionId: null,
        publicationVersion: String(Number(item.publicationVersion) + 1)
      });
    } else {
      for (const row of related(item)) if (row.status === 'PUBLISHED') row.status = 'ARCHIVED';
      Object.assign(item, { status: 'PUBLISHED', publishedAt: now(), publishedBy: '1001' });
    }
    item.versionNo = String(Number(item.versionNo) + 1);
    item.updatedAt = now();
    return item;
  }
  function versions(request: DemoRequest) {
    const [, , , key] = request.path.split('/');
    const isRule = request.path.startsWith('/metadata-changes/MESSAGE_EVENT_RULE/');
    const scope = request.params.get('metadataScope') === 'APP' ? null : tenantId;
    const rule = isRule ? record(rules, (row) => row.id === key && row.tenantId === scope) : null;
    const owner = rule ? rule.tenantId : scope;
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
              actions: publicationActions(draft, true),
              apply: () => publish(rule)
            };
          });
        }
        const rows = templates
          .filter((row) => row.templateCode === decodeURIComponent(key) && row.tenantId === owner)
          .reverse();
        return rows.map((row, i) => ({
          id: String(row.id),
          revisionNo: i + 1,
          versionNo: String(row.versionNo),
          status: String(row.status),
          effective: row.status === 'PUBLISHED',
          snapshot: row,
          actions: publicationActions(row.status === 'DRAFT' && i === rows.length - 1, true),
          apply: () => publish(row)
        }));
      },
      owner ? { scope: 'TENANT', tenantId, appId: '10' } : { scope: 'APP', appId: '10' }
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
    const scoped = templates.filter((row) => row.tenantId === owner);
    const renderBindings = (bindings: Fields[]) =>
      bindings
        .filter((item) => !body.testChannel || item.channel === body.testChannel)
        .map((binding) => {
          const match = scoped.find(
            (row) =>
              row.status === 'PUBLISHED' &&
              row.templateCode === binding.templateCode &&
              (row.channels as string[]).includes(String(binding.channel))
          );
          if (!match) throw new MockFailure('该通道没有已发布模板 ' + binding.templateCode);
          return render(match, binding.channel, body.variables as Fields);
        });
    if (resource === 'trigger-definitions')
      return definitions.filter((row) => matchesFields(params, row, ['kind', 'code']));
    if (resource === 'recipient-lookups')
      return lookups.filter(
        (row) =>
          matchesFields(params, row, ['sourceModule']) &&
          (!params.get('bizType') || row.supportedBizTypes.includes(params.get('bizType')!))
      );
    if (resource === 'recipient-strategies') {
      if (id === 'estimate') return estimate(directory, body);
      return recipientStrategies;
    }
    if (resource === 'requests' && id === 'manual') {
      const { messages } = resolveRecipients(
        directory,
        body.recipientStrategies as RecipientStrategyBinding[],
        renderBindings(body.templateBindings as Fields[]),
        body
      );
      return deliveries.send(messages, String(body.idempotencyKey), body.mqBindingCode);
    }
    if (resource !== 'templates' && resource !== 'event-rules') return;
    const isRule = resource === 'event-rules';
    const list = isRule ? rules.filter((row) => row.tenantId === owner) : scoped;
    if (id === 'codes') return scoped.filter((row) => row.templateCode === decodeURIComponent(action));
    if (id === 'validate') {
      if (isRule) messaging.deliveryMode(body.mqBindingCode);
      const issues = ((body.templateBindings as Fields[]) ?? [])
        .filter(
          (binding) =>
            !scoped.some(
              (item) =>
                item.templateCode === binding.templateCode &&
                item.status === 'PUBLISHED' &&
                (item.channels as unknown[]).includes(binding.channel)
            )
        )
        .map(() => ({
          field: 'templateBindings',
          errorCode: 'TEMPLATE_NOT_FOUND',
          message: '请为当前通道选择已发布的模板'
        }));
      return { valid: !issues.length, issues, warnings: [] };
    }
    if (!id && method === 'GET') {
      const items = list.filter(
        (row) =>
          matchesFields(params, row, ['status']) &&
          keywordMatches(params, [
            String(row.templateCode ?? row.ruleCode),
            String(row.templateName ?? row.ruleName),
            String(row.triggerCode ?? '')
          ]) &&
          (!params.get('channel') || (row.channels as string[]).includes(String(params.get('channel'))))
      );
      if (isRule) return pageOf(items, params);
      const latest = items.filter(
        (item, index) => items.findIndex((row) => row.templateCode === item.templateCode) === index
      );
      return pageOf(
        latest.map((row) => {
          const group = related(row);
          return {
            ...row,
            latestVersion: group[0].version,
            versionCount: group.length,
            livePublishedVersion: group.find((item) => item.status === 'PUBLISHED')?.version
          };
        }),
        params
      );
    }
    const current = id ? record(list, (row) => row.id === id) : undefined;
    if (current && action === 'test') {
      const rendered = isRule
        ? renderBindings(JSON.parse(String(current.templateBindings)))
        : (current.channels as string[])
            .filter((channel) => !body.testChannel || body.testChannel === channel)
            .map((channel) => render(current, channel, body.variables as Fields));
      const disabled = isRule && current.status === 'DISABLED';
      if (disabled && body.liveSend) throw new MockFailure('已停用的规则仅支持干跑校验');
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
          : resolveRecipients(directory, JSON.parse(String(current.recipientStrategy)), rendered, body).diagnostics;
      const sent = target
        ? deliveries.send(
            rendered.map((item) => ({ ...item, ...target.recipient })),
            undefined,
            isRule ? current.mqBindingCode : undefined
          )
        : null;
      const accepted = sent?.request.status === 'DISPATCHING';
      return {
        dryRun: !body.liveSend,
        success: true,
        status: disabled ? 'RULE_DISABLED' : accepted ? 'ACCEPTED' : 'OK',
        message: disabled ? '规则已停用，干跑校验通过，真实发送将被拒绝' : undefined,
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
        ...(isRule
          ? {
              ruleCode: current.ruleCode,
              ruleStatus: current.status,
              triggerKey: {
                kind: current.triggerKind,
                code: current.triggerCode,
                schemaVersion: current.triggerSchemaVersion
              },
              renderedBindings: rendered,
              recipientDiagnostics: diagnostics
            }
          : {
              templateId: current.id,
              templateCode: current.templateCode,
              templateVersion: current.version,
              templateStatus: current.status,
              renderedTemplates: rendered
            })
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
        messaging.deliveryMode(published.mqBindingCode);
      }
      current.status = status;
      current.versionNo = String(Number(current.versionNo) + 1);
      current.updatedAt = now();
      return current;
    }
    if (current && !isRule && method === 'DELETE') {
      templates.splice(templates.indexOf(current), 1);
      return current;
    }
    if (action || (!current && method !== 'POST') || (current && method !== 'PUT')) return;
    const base = {
      ...common,
      ...current,
      ...body,
      id: current?.id ?? next(),
      tenantId: owner,
      status: 'DRAFT',
      versionNo: String(Number(current?.versionNo ?? 0) + 1),
      updatedAt: now()
    };
    if (isRule) {
      messaging.deliveryMode(body.mqBindingCode);
      if (!current && list.some((r) => r.ruleCode === body.ruleCode)) throw new MockFailure('规则编码已存在');
      const item = {
        ...base,
        ruleCode: current?.ruleCode ?? body.ruleCode,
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
        publicationVersion: current
          ? advance(String(current.publicationVersion), body.expectedPublicationVersion)
          : '1',
        publishedRevisionId: current?.publishedRevisionId ?? null,
        draftRevisionId: next()
      };
      ruleHistory.set(String(item.id), [...(ruleHistory.get(id) ?? []), item]);
      if (current) Object.assign(current, item);
      else rules.unshift({ ...item });
      return item;
    }
    const prior = scoped.find((item) => item.templateCode === (body.templateCode ?? current?.templateCode));
    if (!current && prior?.status === 'DRAFT') throw new MockFailure('同编码的草稿已存在');
    const draft = current?.status === 'DRAFT' ? current : undefined;
    const item = {
      ...base,
      id: draft?.id ?? next(),
      languageTag: body.languageTag ?? 'zh-CN',
      version: draft?.version ?? Number(prior?.version ?? 0) + 1,
      publishedAt: undefined
    };
    if (draft) Object.assign(draft, item);
    else templates.unshift(item);
    return item;
  };
}
