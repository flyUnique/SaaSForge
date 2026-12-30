import type { ReleaseRootInput } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { expect, it, vi } from 'vitest';
import { createDirectory } from './directory';
import { createPermissionCatalog } from './security';
import { createTenantCatalog } from './tenants';
import { createMessagingCatalog } from './messaging';
import { createNotifications } from './notifications';
import type { Fields } from './runtime';
import { createCredentialCatalog, createCredentialsDemo } from './credentials';
import { createNotificationAccounts } from './notificationAccounts';
import { createNotificationApplication } from './notificationApplication';
import { requirementsFor } from './portableResources';
import { createEmailRenderer, type DescribeUpload } from './notificationEmail';
import {
  matchesRuleTest,
  ruleTestBindings,
  templateTestChannels,
  templateTestVariables
} from './notificationValidation';

it('matches explicit rule filters exactly, using the saved condition for missing debug values', () => {
  const rule = { bizType: 'task', bizId: 'A2' };
  expect(matchesRuleTest(rule, { bizType: ' task ', bizId: '  ' })).toBe(true);
  expect(matchesRuleTest(rule, { bizType: 'Task' })).toBe(false);
  expect(matchesRuleTest(rule, { bizId: 'A20' })).toBe(false);
  expect(matchesRuleTest({}, { bizType: 'other', bizId: 'A2' })).toBe(true);
});

it('keeps dry runs available but rejects stale, unsupported or ambiguous test channels before delivery', () => {
  const template = { ...draft, channels: ['EMAIL', 'SMS'], status: 'ARCHIVED' };
  const bindings = [{ channel: 'EMAIL' }, { channel: 'INBOX' }];
  const rule = { status: 'ENABLED', templateBindings: JSON.stringify(bindings) };
  const send = { liveSend: true, testChannel: 'EMAIL' };
  const failure = (code: string) => expect.objectContaining({ code, status: 400 });
  expect(templateTestChannels(template, {})).toEqual(template.channels);
  expect(templateTestChannels(template, { testChannel: 'SMS' })).toEqual(['SMS']);
  expect(() => templateTestChannels(template, send)).toThrow(failure('NOTIFICATION_TEMPLATE_TEST_ARCHIVED'));
  expect(() => templateTestChannels(draft, { liveSend: true })).toThrow(
    failure('NOTIFICATION_TEMPLATE_TEST_CHANNEL_REQUIRED')
  );
  expect(() => templateTestChannels(draft, { testChannel: 'SMS' })).toThrow(
    failure('NOTIFICATION_TEMPLATE_TEST_CHANNEL_NOT_SUPPORTED')
  );
  expect(ruleTestBindings(rule, { testChannel: 'EMAIL' })).toEqual(bindings);
  expect(ruleTestBindings(rule, send)).toEqual([bindings[0]]);
  expect(() => ruleTestBindings({ ...rule, status: 'DISABLED' }, send)).toThrow(failure('NOTIFICATION_RULE_DISABLED'));
  expect(() => ruleTestBindings(rule, { liveSend: true })).toThrow(failure('NOTIFICATION_RULE_TEST_CHANNEL_REQUIRED'));
  expect(() => ruleTestBindings(rule, { ...send, testChannel: 'SMS' })).toThrow(
    failure('NOTIFICATION_RULE_TEST_CHANNEL_NOT_BOUND')
  );
  expect(() => ruleTestBindings({ templateBindings: JSON.stringify([...bindings, bindings[0]]) }, send)).toThrow(
    failure('NOTIFICATION_RULE_TEST_CHANNEL_NOT_BOUND')
  );
});

it('normalizes test values before rendering and reports invalid inputs with service error codes', () => {
  const template = {
    variablesSchema: JSON.stringify({
      owner: { type: 'long_id', required: true },
      amount: { type: 'decimal', required: false },
      enabled: { type: 'boolean', required: false },
      day: { type: 'date', required: false }
    })
  };
  expect(
    templateTestVariables(template, { owner: '+009223372036854775807', amount: '001.200e1', enabled: 'FALSE' })
  ).toEqual({ owner: '9223372036854775807', amount: '12.00', enabled: 'false' });
  for (const [values, code] of [
    [{ owner: '1', day: '2027-02-29' }, 'NOTIFICATION_TEMPLATE_TEST_VARIABLE_TYPE_INVALID'],
    [{ owner: '1', extra: 'ignored' }, 'NOTIFICATION_TEMPLATE_TEST_VARIABLE_UNKNOWN'],
    [{}, 'NOTIFICATION_TEMPLATE_VARIABLE_MISSING']
  ] as const) {
    expect(() => templateTestVariables(template, values)).toThrow(expect.objectContaining({ status: 400, code }));
  }
});

const draft = {
  channels: ['EMAIL'],
  templateCode: 'summary',
  templateName: '月报',
  bodyTemplate: '已完成',
  variablesSchema: '{}',
  contentFormat: 'PLAIN_TEXT',
  configPayload: '{}'
};

it('publishes an App template to an already open tenant, preserves local precedence and isolates the same IDs in another App', async () => {
  const app = createNotificationApplication('10');
  const a = app.forTenant('101', vi.fn());
  const other = createNotificationApplication('20').forTenant('101', vi.fn());
  const local = await a.catalog.save(draft, '101');
  const first = await other.catalog.save(draft, '101');
  expect(first.id).toBe(local.id);
  const b = app.forTenant('102', vi.fn());
  const shared = await a.catalog.save({ ...draft, version: 3 }, null);
  b.catalog.changeStatus(shared, 'PUBLISHED');
  const current = () => a.catalog.requirePublished('101', 'EMAIL', 'summary');
  expect(current()).toBe(shared);
  a.catalog.changeStatus(local, 'PUBLISHED');
  expect(current()).toBe(local);
  expect(b.catalog.requirePublished('102', 'EMAIL', 'summary')).toBe(shared);
  expect(() => b.catalog.scoped('101')).toThrow();
  expect(() => other.catalog.requirePublished('101', 'EMAIL', 'summary')).toThrow();
  expect(() => other.catalog.changeStatus(shared, 'ARCHIVED')).toThrow();
  await expect(other.catalog.save(draft, '101', local)).rejects.toThrow();
  expect(other.catalog.scoped('101').find((row) => row.id === first.id)).toMatchObject({
    appId: '20',
    status: 'DRAFT'
  });
  a.catalog.changeStatus(local, 'ARCHIVED');
  expect(current()).toBe(shared);
  expect(a.metadata(null).ruleHistory).toBe(b.metadata(null).ruleHistory);
  expect(a.metadata(null).ruleHistory).not.toBe(other.metadata(null).ruleHistory);
  expect(a.metadata('101').ruleHistory).not.toBe(b.metadata('102').ruleHistory);
});

it('uses the original uploader only for shared static files and resolves context attachments in the receiving tenant', async () => {
  const app = createNotificationApplication('10');
  const file = { filename: 'summary.pdf', contentType: 'application/pdf', sizeBytes: '1000' };
  const lookup = vi.fn(() => file);
  const owner = app.forTenant('101', lookup);
  const peer = app.forTenant('102', () => undefined);
  const other = createNotificationApplication('20').forTenant('102', () => undefined);
  const payload = {
    ...draft,
    variablesSchema: JSON.stringify({
      attachment: { type: 'STRING', required: false },
      type: { type: 'STRING', required: false },
      id: { type: 'STRING', required: false }
    }),
    configPayload: JSON.stringify({
      email: {
        attachments: [
          { source: 'STATIC_FILE', fileCode: 'summary' },
          {
            source: 'CONTEXT_FILE',
            variableName: 'attachment',
            required: false,
            binding: { bizRole: 'document', bizTypeField: 'type', bizIdField: 'id' }
          }
        ]
      }
    })
  };
  const shared = await owner.catalog.save(payload, null);
  const local = await peer.catalog.save(payload, '102');
  const item = await other.catalog.save(payload, null);
  const render = (target: typeof peer, template: typeof shared) =>
    createEmailRenderer(target.describe, () => undefined, target.sharedFile)(template, '正文', {
      attachment: 'summary',
      type: 'report',
      id: '3'
    });
  expect(render(peer, shared).attachments).toMatchObject([
    { filename: 'summary.pdf', resolutionStatus: 'RESOLVED' },
    { resolutionStatus: 'SKIPPED', errorCode: 'EMAIL_ATTACHMENT_FORBIDDEN' }
  ]);
  expect(() => render(peer, local)).toThrow();
  expect(() => render(other, item)).toThrow();
  expect(lookup).toHaveBeenCalledTimes(1);
  expect(lookup).toHaveBeenCalledWith('summary', {
    bizType: 'message_template',
    bizId: shared.id,
    bizRole: 'email_attachment'
  });
});

it.each([
  ...[
    { obsolete: true },
    { signature: { mode: null } },
    { signature: { mode: 'none', contentTemplate: '' } },
    { signature: { unknown: 'x' } },
    { inlineImages: [{ cid: 'cid', fileCode: 'img', name: 'extra' }] },
    ...[
      { variableName: '' },
      { unused: 0 },
      { displayName: 2 },
      { displayName: '账单\u007f.txt' },
      { displayName: '账单\u0085.txt' },
      { displayName: '账\u001f单.txt' }
    ].map((extra) => ({
      attachments: [{ source: 'STATIC_FILE', fileCode: 'txt', ...extra }]
    }))
  ].map((email) => [{ configPayload: JSON.stringify({ email }) }, 'EMAIL_TEMPLATE_CONFIG_INVALID'] as const),
  [{ variablesSchema: '{"note":"pending"}' }, 'NOTIFICATION_TEMPLATE_SCHEMA_INVALID'],
  [{ bodyTemplate: '通知 {{missing}}' }, 'NOTIFICATION_TEMPLATE_VARIABLE_INVALID'],
  [{ subjectTemplate: '{{ missing }}' }, 'NOTIFICATION_TEMPLATE_VARIABLE_INVALID'],
  [
    {
      configPayload: JSON.stringify({
        email: { signature: { mode: 'TEMPLATE_CUSTOM', contentTemplate: '{{missing}}' } }
      })
    },
    'EMAIL_TEMPLATE_CONFIG_INVALID'
  ],
  [
    {
      configPayload: JSON.stringify({
        email: {
          attachments: [
            {
              source: 'CONTEXT_FILE',
              variableName: 'receipt',
              binding: { bizTypeField: 'type', bizIdField: 'id', bizRole: 'document' }
            }
          ]
        }
      })
    },
    'EMAIL_TEMPLATE_CONFIG_INVALID'
  ]
] as const)('keeps the editable draft when publishing %o fails in either entry', async (invalid, code) => {
  const { catalog } = createNotificationApplication('10').forTenant('101', () => undefined);
  const item = await catalog.save({ ...draft, ...invalid }, '101');
  expect(() => catalog.changeStatus(item, 'PUBLISHED')).toThrow(expect.objectContaining({ code }));
  expect(() => catalog.revisions('101', draft.templateCode)[0].apply()).toThrow(expect.objectContaining({ code }));
  expect(item).toMatchObject({ status: 'DRAFT', versionNo: '0' });
  const fixed = await catalog.save(draft, '101', item);
  catalog.changeStatus(fixed, 'PUBLISHED');
  expect(fixed.status).toBe('PUBLISHED');
});

it('SMTP 仅允许本 App 有权限的管理员占用当前连接修订一次，两应用的同名连接互不影响', () => {
  const applications = createCredentialCatalog(['10', '21']);
  function session(appId: string, canRead = true, canWrite = true) {
    const app = applications.forApp(appId);
    const credentialId = app.app.entries.find((row) => row.kind === 'USERNAME_PASSWORD')!.id;
    const credentials = createCredentialsDemo(() => {
      throw new Error('绑定不发起任务');
    }, app);
    const accounts = createNotificationAccounts(
      '101',
      () => {
        throw new Error('SMTP 不发起 HTTP 回调');
      },
      credentials,
      (_permission, adminOnly) => (adminOnly ? canWrite : canRead)
    );
    const smtp = (id?: string, revision = '1', connection = '701') =>
      accounts.handle({
        path: '/notifications/email-settings/smtp-credential',
        method: id ? 'PUT' : 'GET',
        headers: new Headers(),
        signal: new AbortController().signal,
        params: new URLSearchParams(),
        body: { connectionId: connection, connectionRevision: revision, credentialId: id }
      });
    return { credentialId, smtp };
  }
  const a = session('10'),
    b = session('21'),
    reader = session('10', true, false);
  expect(a.credentialId).not.toBe(b.credentialId);
  expect(session('10', false).smtp()).toBeNull();
  expect(reader.smtp()).toMatchObject({ canSelect: false });
  expect(() => reader.smtp(a.credentialId)).toThrow('SMTP');
  expect(() => a.smtp(b.credentialId)).toThrow('记录不存在');
  expect(() => a.smtp(a.credentialId, '2')).toThrow('SMTP');
  expect(() => a.smtp(a.credentialId, '1', '702')).toThrow('SMTP');
  expect(a.smtp(a.credentialId)).toMatchObject({
    credentialId: a.credentialId,
    connectionRevision: '1',
    canSelect: false
  });
  expect(reader.smtp()).toEqual(a.smtp());
  expect(() => a.smtp(a.credentialId)).toThrow('SMTP');
  expect(b.smtp()).toMatchObject({ credentialId: undefined, canSelect: true });
  expect(b.smtp(b.credentialId)).toMatchObject({ credentialId: b.credentialId, canSelect: false });
  expect(session('10').smtp()).toMatchObject({ credentialId: a.credentialId, canSelect: false });
});

function notificationFixture(describe: DescribeUpload = vi.fn(), canAccess = () => true) {
  const app = createCredentialCatalog(['10']).forApp('10');
  const enqueue = vi.fn();
  const credentials = createCredentialsDemo(enqueue, app);
  const resources = createNotificationApplication('10').forTenant('101', describe);
  const { handle: notify, releases } = createNotifications(
    resources,
    createMessagingCatalog().forApp(app),
    enqueue,
    createDirectory('101', createPermissionCatalog(), '10', createTenantCatalog()),
    vi.fn(),
    credentials,
    canAccess
  );

  return { resources, notify, releases, credentials, enqueue };
}
it('rejects invalid integer inputs before changing account order, rule revisions, template versions or deliveries', async () => {
  const { notify, credentials, enqueue } = notificationFixture();
  const request = (path: string, body?: Fields) =>
    notify({
      path: '/notifications/' + path,
      method: body ? 'POST' : 'GET',
      headers: new Headers(),
      params: new URLSearchParams(),
      signal: new AbortController().signal,
      body: body ?? {}
    });
  try {
    const lists = () => ['channel-accounts', 'event-rules', 'templates'].map((path) => request(path));
    const initial = structuredClone(lists());
    for (const input of [-1, 1.5, 2147483648]) {
      expect(() => request('channel-accounts', { channel: 'EMAIL', providerCode: 'BACKUP', priority: input })).toThrow(
        '优先级'
      );
      expect(() => request('event-rules', { priority: input })).toThrow('规则优先级');
      expect(request('event-rules/validate', { rateLimitSeconds: input })).toMatchObject({ valid: false });
      expect(() => request('event-rules', { rateLimitSeconds: input })).toThrow('限流秒数');
      await expect(request('templates', { ...draft, version: input })).rejects.toThrow('模板版本号');
    }
    for (const input of [-2147483649, 1.5, 2147483648]) {
      expect(() => request('requests/manual', { rateLimitSeconds: input })).toThrow('限流秒数');
    }
    expect(lists()).toEqual(initial);
    expect(enqueue).not.toHaveBeenCalled();
    expect(
      request('channel-accounts', { channel: 'EMAIL', providerCode: 'BACKUP', priority: 2147483647 })
    ).toMatchObject({ priority: 2147483647 });
  } finally {
    credentials.close();
  }
});

const messageRoot = {
  originDomain: 'preview',
  appCode: 'demo',
  metadataScope: 'APP',
  resourceType: 'MESSAGE_TEMPLATE',
  resourceCode: 'task-notice',
  localVersionId: '611'
} as const;
const providerBindings = [
  { kind: 'MESSAGE_PROVIDER', code: 'local-inbox' },
  { kind: 'MESSAGE_PROVIDER', code: 'SMTP' }
];
const refFor = (root: ReleaseRootInput, version = '1') => {
  const { resourceCode, metadataScope, resourceType, appCode, tenantCode, originDomain } = root;
  return {
    key: { resourceCode, metadataScope, resourceType, appCode, tenantCode },
    version,
    originDomain,
    portableDigest: 'frozen'
  };
};

it('releases published rules only, restores the selected content underneath a newer draft and guards disabled targets', async () => {
  const { resources, releases, credentials } = notificationFixture();
  try {
    const { rules, ruleHistory, publishedRules } = resources.metadata(null);
    const rule = rules[0],
      key = String(rule.id);
    const root = {
      ...messageRoot,
      resourceType: 'MESSAGE_EVENT_RULE',
      resourceCode: 'task-completion',
      localVersionId: String(rule.publishedRevisionId)
    };
    const frozen = await releases.exportVersion(root);
    expect(frozen.dependencies).toEqual([messageRoot]);
    expect(frozen.capabilities?.map((item) => item.code)).toEqual(['task.completed', 'TASK_OWNER']);
    const ref = refFor(root);
    const plan = () => releases.publication(ref, frozen.payloadJson, [], true);
    expect(plan()).toBeUndefined();
    rule.status = 'DISABLED';
    expect(plan).toThrow('已停用');
    const disabled = await releases.exportVersion(root);
    rule.status = 'ENABLED';
    const changed = releases.publication(ref, disabled.payloadJson, [], true)!(vi.fn());
    expect(rule.status).toBe('DISABLED');
    changed.restore();
    expect(rule).toMatchObject({
      status: 'ENABLED',
      publishedRevisionId: root.localVersionId,
      publicationVersion: '3',
      versionNo: '3'
    });
    const newer = { ...rule, ruleName: '新版规则', publishedRevisionId: resources.next() };
    publishedRules.add(newer.publishedRevisionId);
    const draft = { ...newer, ruleName: '未发布的规则草稿', draftRevisionId: resources.next() };
    ruleHistory.get(key)!.push(newer, draft);
    Object.assign(rule, draft);
    const ids = () => releases.sources(root.resourceType, 'APP', '规则')[0].versions.map((item) => item.id);
    expect(ids()).toEqual([newer.publishedRevisionId, changed.versionId, root.localVersionId]);
    await expect(releases.exportVersion({ ...root, localVersionId: draft.draftRevisionId })).rejects.toThrow();
    const publish = plan()!;
    expect(ruleHistory.get(key)).toHaveLength(4);
    const applied = publish(vi.fn());
    expect(rule).toMatchObject({
      ruleName: draft.ruleName,
      draftRevisionId: draft.draftRevisionId,
      publishedRevisionId: applied.versionId
    });
    expect(ruleHistory.get(key)?.at(-1)).toMatchObject({ ruleName: '任务完成提醒' });
    expect(ids()[0]).toBe(applied.versionId);
    applied.verifyRestore?.();
    applied.restore();
    expect(rule).toMatchObject({
      ruleName: draft.ruleName,
      draftRevisionId: draft.draftRevisionId,
      publishedRevisionId: newer.publishedRevisionId
    });
    expect(resources.metadata('101').rules[0].ruleName).toBe('任务完成提醒');
  } finally {
    credentials.close();
  }
});

it('resolves channels separately, preserves the tenant draft and falls back to an App dependency only for the missing channel', async () => {
  const { resources, releases, credentials } = notificationFixture();
  try {
    const { catalog } = resources;
    const { rules, ruleHistory, templates } = resources.metadata('101');
    const source = templates[0];
    const root = { ...messageRoot, metadataScope: 'TENANT' as const, tenantCode: 'demo', localVersionId: '601' };
    const first = await releases.exportVersion(root);
    const ref = refFor(root);
    expect(releases.publication(ref, first.payloadJson, providerBindings, true)).toBeUndefined();
    const email = { ...source, id: resources.next(), channels: ['EMAIL'], version: 2 };
    const draft = { ...email, id: resources.next(), status: 'DRAFT', version: 3 };
    templates.unshift(email, draft);
    expect(catalog.selected('101', 'INBOX', 'task-notice')).toBe(source);
    expect(catalog.selected('101', 'EMAIL', 'task-notice')).toBe(email);
    expect(() => releases.publication(ref, first.payloadJson, providerBindings.slice(0, 1), true)).toThrow('绑定');
    const publish = releases.publication(ref, first.payloadJson, providerBindings, true)!;
    expect(templates).toHaveLength(4);
    const installed = publish(vi.fn());
    for (const channel of ['INBOX', 'EMAIL'])
      expect(catalog.selected('101', channel, 'task-notice')).toMatchObject({ id: installed.versionId, version: 4 });
    expect(templates).toContain(draft);
    installed.restore();
    expect(catalog.selected('101', 'EMAIL', 'task-notice')).toBe(email);
    catalog.changeStatus(source, 'ARCHIVED');
    const published = ruleHistory.get(String(rules[0].id))![0];
    published.templateBindings = JSON.stringify(
      ['INBOX', 'EMAIL'].map((channel) => ({ templateCode: root.resourceCode, channel, required: true }))
    );
    const rulesRoot = {
      ...root,
      resourceType: 'MESSAGE_EVENT_RULE',
      resourceCode: 'task-completion',
      localVersionId: String(rules[0].publishedRevisionId)
    };
    const mixed = await releases.exportVersion(rulesRoot);
    expect(mixed.dependencies).toEqual([messageRoot, { ...root, localVersionId: email.id }]);
    expect(
      releases.sources(root.resourceType, 'TENANT', '模板')[0].versions.map((row) => [row.id, row.lifecycle])
    ).toEqual([
      [installed.versionId, 'ARCHIVED'],
      [draft.id, 'DRAFT'],
      [email.id, 'PUBLISHED'],
      ['601', 'ARCHIVED']
    ]);
    await expect(releases.exportVersion(root)).resolves.toMatchObject({ version: '1' });
    await expect(releases.exportVersion({ ...root, localVersionId: draft.id })).rejects.toThrow();
    expect(() => releases.publication(refFor(messageRoot), first.payloadJson, providerBindings, true)).toThrow(
      '消息发布内容'
    );
  } finally {
    credentials.close();
  }
});

it('keeps private references out of portable JSON and pins copied static files to their installed template and role', async () => {
  const attachment = { filename: 'notice.pdf', sizeBytes: '42', contentType: 'application/pdf' };
  const { resources, releases, credentials } = notificationFixture((code, binding) =>
    code === 'notice-file' && binding.bizId === '611' && binding.bizRole === 'email_attachment' ? attachment : undefined
  );
  try {
    const source = resources.metadata(null).templates[0];
    source.configPayload = JSON.stringify({
      email: { attachments: [{ source: 'STATIC_FILE', fileCode: 'notice-file' }] }
    });
    const frozen = await releases.exportVersion(messageRoot);
    expect(JSON.stringify(frozen)).not.toContain('notice-file');
    const ref = refFor(messageRoot);
    const requirements = await requirementsFor(ref, frozen);
    expect(requirements.flatMap((item) => releases.bindingCandidates?.(item)?.map((entry) => entry.label))).toEqual([
      'SMTP',
      'local-inbox'
    ]);
    resources.catalog.changeStatus(source, 'ARCHIVED');
    const { versionId } = releases.publication(ref, frozen.payloadJson, providerBindings, true)!(vi.fn());
    const binding = { bizType: 'message_template', bizId: versionId, bizRole: 'email_attachment' };
    expect(resources.sharedFile('notice-file', binding)).toEqual(attachment);
    expect(resources.sharedFile('notice-file', { ...binding, bizRole: 'email_inline_image' })).toBeUndefined();
    expect(resources.describe('notice-file', binding)).toBeUndefined();
    const callback = await releases.exportVersion({ ...messageRoot, resourceCode: 'job-hook', localVersionId: '614' });
    const [missing] = await requirementsFor(ref, callback);
    expect(releases.bindingCandidates?.(missing)).toEqual([]);
  } finally {
    credentials.close();
  }
});
