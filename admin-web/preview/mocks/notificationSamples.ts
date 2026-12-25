import type { Fields } from './runtime';

export function newestNotificationFirst(a: Fields, b: Fields) {
  return (
    Date.parse(String(b.updatedAt)) - Date.parse(String(a.updatedAt)) ||
    String(b.id).localeCompare(String(a.id), 'en', { numeric: true })
  );
}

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
