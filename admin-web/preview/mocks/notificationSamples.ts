import type { Fields } from './runtime';

// Keep the short onboarding catalog in the default tenant. The development tenant also exercises paging.
export const notificationTopics = [
  ['import', '文件导入'],
  ['export', '文件导出'],
  ['sync', '目录同步'],
  ['validation', '数据校验'],
  ['summary', '日报汇总'],
  ['statistics', '用量统计'],
  ['archive', '资料归档'],
  ['verification', '合同核验'],
  ['rotation', '凭据轮换'],
  ['release', '版本发布'],
  ['index', '索引更新'],
  ['dashboard', '看板刷新'],
  ['audit', '访问审计'],
  ['sign', '合同签署'],
  ['approval', '流程审批'],
  ['evaluation', '模型评测'],
  ['dispatch', '消息投递'],
  ['reminder', '审批催办'],
  ['cleanup', '日志清理'],
  ['restore', '备份恢复']
] as const;

export function notificationSamples(tenantId: string, next: () => string) {
  const recipient = { strategyType: 'TASK_OWNER', channels: ['INBOX'], configPayload: {}, required: true };
  const templates: Fields[] = [],
    rules: Fields[] = [];
  const started = Date.now();
  const now = (offset = 0) => new Date(started - offset * 60000).toISOString();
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
        createdAt: now(1),
        updatedAt: now(1),
        publishedAt: now(1),
        channels: ['HTTP_CALLBACK'],
        bodyTemplate: '{"status":"completed"}'
      }
    );
    const rule = {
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
    };
    rules.push(rule);
    if (owner !== '102') continue;
    notificationTopics.forEach(([key, name], index) => {
      const templateCode = 'task-' + key;
      const at = now(index + 2);
      const count = key === 'restore' ? 22 : 1;
      for (let version = 1; version <= count; version++) {
        const draft = count > 1 && version === count;
        const changed = now(index + 2 + (count - version) * 60);
        templates.push({
          ...template,
          id: String(16000 + index * 100 + version),
          templateCode,
          templateName: name + '通知',
          subjectTemplate: name,
          bodyTemplate: name + '已完成' + (version > 1 ? '，请核对运行记录（第 ' + version + ' 版）' : ''),
          version,
          status: draft ? 'DRAFT' : 'PUBLISHED',
          publishedAt: draft ? undefined : changed,
          updatedAt: changed,
          createdAt: changed
        });
      }
      rules.push({
        ...rule,
        id: String(19000 + index),
        ruleCode: templateCode + '-done',
        ruleName: name + '提醒',
        status: 'DISABLED',
        updatedAt: at,
        createdAt: at,
        publishedRevisionId: next(),
        templateBindings: JSON.stringify([{ channel: 'INBOX', templateCode, required: true }])
      });
    });
  }
  return { templates, rules };
}

const challengeFields = [
  { fieldName: 'challengeId', description: '验证码挑战 ID', fieldType: 'LONG_ID' },
  { fieldName: 'code', description: '一次性验证码', fieldType: 'STRING' },
  { fieldName: 'bizType', description: '可选业务类型过滤', fieldType: 'STRING' },
  { fieldName: 'bizId', description: '可选业务标识过滤', fieldType: 'STRING' }
].map((field) => ({
  ...field,
  required: true,
  conditionAllowed: ['bizType', 'bizId'].includes(field.fieldName),
  templateAllowed: field.fieldName === 'code'
}));
const challengeVariables = challengeFields.filter((field) => field.templateAllowed);
export const verificationTriggers = [
  { code: 'verification.sms-code-requested', displayName: '验证码短信请求' },
  { code: 'verification.email-code-requested', displayName: '验证码邮件请求' }
].map((event) => ({
  ...event,
  kind: 'EVENT',
  schemaVersion: 1,
  sourceModule: 'verification',
  fields: challengeFields,
  templateVariables: challengeVariables,
  eventPayloadVariables: challengeVariables,
  conditionFields: challengeFields.filter((field) => field.conditionAllowed),
  recommendedStrategyTypes: ['VERIFICATION_CHALLENGE_RECIPIENT'],
  sampleVariables: { challengeId: '3001', code: '123456', bizType: 'verification', bizId: '1001' },
  availableContextEnrichers: [],
  resolvedTemplateVariables: challengeVariables
}));

export const verificationRecipient = {
  strategyType: 'VERIFICATION_CHALLENGE_RECIPIENT',
  displayName: 'Verification challenge recipient',
  description: 'Resolves the verification challenge recipient referenced by the trigger id',
  sourceModule: 'verification',
  supportedChannels: ['SMS', 'EMAIL'],
  defaultChannels: ['SMS', 'EMAIL'],
  configSchema: {},
  requiresBizReference: false,
  defaultConfigPayload: {},
  configUiSchema: { editor: 'NONE', hidden: true, emptyText: '该策略无需配置，会根据触发上下文解析收件人' },
  applicableTriggers: verificationTriggers.map(({ kind, code, schemaVersion }) => ({ kind, code, schemaVersion })),
  examples: [
    {
      title: '验证码挑战收件人',
      description: '按 verification challenge 的触发上下文解析手机号或邮箱',
      configPayload: {}
    }
  ],
  warnings: ['该策略只能用于 verification 验证码请求事件']
};
