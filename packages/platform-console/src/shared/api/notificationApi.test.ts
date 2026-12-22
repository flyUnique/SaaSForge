import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { dispatchSelectedDeliveries, listNotificationDeliveryOptions, sendManualNotification, listMessageChannelAccounts, getMessageDelivery, testMessageTemplate, listMessageEventRules, listMessageTemplates, listMessageTemplateVersions, listTriggerDefinitions, listRecipientStrategies, listRecipientLookups, updateMessageEventRule, deleteMessageTemplate, publishMessageTemplate, disableMessageEventRule, enableMessageEventRule, publishMessageEventRule, validateMessageEventRule } from './notificationApi';

describe('notification configuration responses', () => {
  it('cancels editor reads before dispatch when the owning view has already closed', async () => {
    respondWith([]);
    const controller = new AbortController();
    controller.abort();
    const { signal } = controller;
    for (const load of [
      () => listMessageTemplates({ ownerScope: 'APP', pageNo: 1, pageSize: 20 }, signal),
      () => listTriggerDefinitions(undefined, signal),
      () => listRecipientStrategies(undefined, signal),
      () => listRecipientLookups(undefined, signal)
    ]) {
      await expect(load()).rejects.toMatchObject({ name: 'AbortError' });
    }
    expect(globalThis.fetch).not.toHaveBeenCalled();
  });

  it('sends only distinct delivery revisions and verifies the exact receipt set', async () => {
    const selection = { deliveryId: '9007199254740993', versionNo: '9007199254740994' };
    const item = { deliveryId: selection.deliveryId, status: 'DISPATCHED' };
    respondWith({ items: [item] });
    await expect(dispatchSelectedDeliveries([])).rejects.toThrow();
    await expect(dispatchSelectedDeliveries([selection, selection])).rejects.toThrow();
    expect(globalThis.fetch).not.toHaveBeenCalled();
    await expect(dispatchSelectedDeliveries([selection])).resolves.toEqual({ items: [item] });
    const [url, request] = vi.mocked(globalThis.fetch).mock.calls[0];
    expect(url).toContain('/notifications/deliveries/dispatch-selected');
    expect(JSON.parse(String(request?.body))).toEqual({ selections: [selection] });
    for (const items of [[], [item, item], [{ ...item, deliveryId: '5' }], [{ ...item, status: 'OTHER' }]]) {
      respondWith({ items });
      await expect(dispatchSelectedDeliveries([selection])).rejects.toThrow();
    }
  });

  it('preserves a known terminal request status and rejects unknown admission states', async () => {
    const payload={bizType:'test',bizId:'test-1',messageType:'TRANSACTIONAL' as const,variables:{},templateBindings:[],recipientStrategies:[],rateLimitSeconds:0,mqBindingCode:null,idempotencyKey:'terminal'};
    respondWith({request:{id:'99',status:'FAILED'},deliveries:[]});
    await expect(sendManualNotification(payload)).resolves.toMatchObject({requestId:'99',requestStatus:'FAILED'});
    respondWith({request:{id:'99',status:'UNKNOWN'},deliveries:[]});
    await expect(sendManualNotification(payload)).rejects.toThrow();
  });
  it('parses a RabbitMQ destination label for defaults, selected targets and mixed pages', async () => {
    const target={code:'rabbit-jobs',name:'Rabbit',brokerType:'RABBITMQ',destinationLabel:'notifications / async-jobs'};
    respondWith({mode:'MQ',canSelectTarget:true,defaultAvailable:true,defaultState:"AVAILABLE",defaultTarget:target,selectedTarget:target,items:[target],total:'1',pageNo:1,pageSize:20});
    await expect(listNotificationDeliveryOptions({selectedCode:'rabbit-jobs',pageNo:1,pageSize:20})).resolves.toMatchObject({defaultTarget:target,selectedTarget:target,items:[target]});
  });
  it.each([undefined, 'UNKNOWN', 1])('rejects an absent or unknown default state: %j', async defaultState => {
    respondWith({ mode: 'THREAD', canSelectTarget: true, defaultState, defaultAvailable: false, defaultTarget: null, selectedTarget: null, items: [], total: '0', pageNo: 1, pageSize: 20 });
    await expect(listNotificationDeliveryOptions({pageNo:1,pageSize:20})).rejects.toThrow();
  });
  it('rejects inconsistent available default facts', async () => {
    respondWith({ mode: 'MQ', canSelectTarget: true, defaultState: 'AVAILABLE', defaultAvailable: false, defaultTarget: null, selectedTarget: null, items: [], total: '0', pageNo: 1, pageSize: 20 });
    await expect(listNotificationDeliveryOptions({pageNo:1,pageSize:20})).rejects.toThrow();
  });
  it('rejects missing manual business references before a network request', async () => {
    const fetch = vi.fn(); vi.stubGlobal('fetch', fetch);
    await expect(sendManualNotification({messageType:'TRANSACTIONAL',variables:{},templateBindings:[],recipientStrategies:[],rateLimitSeconds:0,mqBindingCode:null,idempotencyKey:'invalid',bizType:'',bizId:' '})).rejects.toThrow();
    expect(fetch).not.toHaveBeenCalled();
  });
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('preserves HTTP target, UNKNOWN and the accepted AsyncJob identity', async () => {
    respondWith({ ...deliveryResponse('HTTP_CALLBACK_TARGET'), channel: 'HTTP_CALLBACK', status: 'UNKNOWN', recipientId: '40', asyncJobId: '9007199254740993' });
    await expect(getMessageDelivery('1')).resolves.toMatchObject({ channel: 'HTTP_CALLBACK', status: 'UNKNOWN', recipientType: 'HTTP_CALLBACK_TARGET', asyncJobId: '9007199254740993' });
  });

  it('parses the native admission delivery without requiring the enriched list-view messageType', async () => {
    const delivery = deliveryResponse('SYS_USER');
    Reflect.deleteProperty(delivery, 'messageType');
    respondWith({request:{id:String(delivery.requestId),status:'DISPATCHING'},deliveries:[delivery]});
    await expect(sendManualNotification({bizType:'test',bizId:'test-1',messageType:'TRANSACTIONAL',variables:{},templateBindings:[],recipientStrategies:[],rateLimitSeconds:0,mqBindingCode:'rocket-jobs',idempotencyKey:'accepted'}))
      .resolves.toMatchObject({requestId:delivery.requestId,deliveries:[{id:delivery.id,requestId:delivery.requestId,channel:delivery.channel,status:delivery.status}]});
  });

  it('uses the formal manual endpoint and preserves the logical target and string request ID', async () => {
    respondWith({request:{id:'9007199254740993',status:'DISPATCHING'},deliveries:[]});
    const payload = {bizType:'test',bizId:'test-1',messageType:'TRANSACTIONAL' as const,variables:{name:'Notice'},templateBindings:[],recipientStrategies:[],rateLimitSeconds:0,mqBindingCode:'rocket-jobs',idempotencyKey:'stable-draft'};
    await expect(sendManualNotification(payload)).resolves.toMatchObject({requestId:'9007199254740993'});
    const call = vi.mocked(globalThis.fetch).mock.calls[0];
    expect(call[0]).toContain('/notifications/requests/manual'); expect(call[1]?.method).toBe('POST');
    expect(JSON.parse(String(call[1]?.body))).toEqual(payload);
    respondWith({request:{id:9001},deliveries:[]});
    await expect(sendManualNotification(payload)).rejects.toThrow();
  });
  it('requests bounded target search and exact selected eligibility without management APIs', async () => {
    const target={code:'rocket-jobs',name:'Rocket',brokerType:'ROCKETMQ',destinationLabel:'notices'};
    respondWith({mode:'MQ',canSelectTarget:true,defaultAvailable:false,defaultState:"UNCONFIGURED",defaultTarget:null,selectedTarget:target,items:[target],total:'1',pageNo:1,pageSize:20});
    await expect(listNotificationDeliveryOptions({keyword:'rocket',selectedCode:'rocket-jobs',pageNo:1,pageSize:20})).resolves.toMatchObject({selectedTarget:target,total:1});
    const url=String(vi.mocked(globalThis.fetch).mock.calls[0][0]);
    expect(url).toContain('/notifications/delivery-options?');expect(url).toContain('selectedCode=rocket-jobs');expect(url).toContain('pageSize=20');
    respondWith({mode:'MQ',canSelectTarget:true,defaultAvailable:false,defaultState:"UNCONFIGURED",defaultTarget:null,selectedTarget:null,items:[{...target,code:12}],total:'1',pageNo:1,pageSize:20});
    await expect(listNotificationDeliveryOptions({pageNo:1,pageSize:20})).rejects.toThrow();
  });

  it.each(['rocket-jobs', null])('preserves the explicit nullable MQ target in rule views: %j', async mqBindingCode => {
    respondWith(page([{ ...ruleResponse(), mqBindingCode }]));
    const result = await listMessageEventRules({ ownerScope: 'APP', pageNo: 1, pageSize: 20 });
    expect(result.items[0]).toHaveProperty('mqBindingCode', mqBindingCode);
  });
  it.each([1, false, '', 'UPPER', undefined])('rejects malformed current MQ selection %j', async mqBindingCode => {
    respondWith(page([{ ...ruleResponse(), mqBindingCode }]));
    await expect(listMessageEventRules({ ownerScope: 'APP', pageNo: 1, pageSize: 20 })).rejects.toThrow();
  });

  it('preserves callback account and Profile IDs independently from the logical MQ target', async () => {
    respondWith(page([{id:'9007199254740993',channel:'HTTP_CALLBACK',providerCode:'http-callback',accountName:'Receiver',
      httpEndpointProfileId:'9007199254740995',callbackPath:'/notify/order',priority:0,status:'ENABLED',configPayload:'{}',atAll:false,
      credentialConfigured:false,createdAt:'2026-11-07T00:00:00Z',updatedAt:'2026-11-07T00:00:00Z',versionNo:'0'}]));
    await expect(listMessageChannelAccounts({channel:'HTTP_CALLBACK',status:'ENABLED',pageNo:1,pageSize:20})).resolves.toMatchObject({items:[{
      id:'9007199254740993',httpEndpointProfileId:'9007199254740995',callbackPath:'/notify/order',channel:'HTTP_CALLBACK'}]});
    expect(String(vi.mocked(globalThis.fetch).mock.calls[0][0])).toContain('channel=HTTP_CALLBACK');
  });

  it.each(['rocket-jobs', null])('preserves native callback UNKNOWN facts and manual routing %j', async mqBindingCode => {
    respondWith({request:{id:'9007199254740993',status:'DISPATCHING'},deliveries:[{id:'30',requestId:'9007199254740993',channel:'HTTP_CALLBACK',status:'UNKNOWN'}]});
    await expect(sendManualNotification({bizType:'callback-test',bizId:'callback-1',messageType:'TRANSACTIONAL',variables:{},templateBindings:[{channel:'HTTP_CALLBACK',templateCode:'callback',required:true}],
      recipientStrategies:[],rateLimitSeconds:0,mqBindingCode,idempotencyKey:'accepted-callback'})).resolves.toEqual({requestId:'9007199254740993',requestStatus:'DISPATCHING',
      deliveries:[{id:'30',requestId:'9007199254740993',channel:'HTTP_CALLBACK',status:'UNKNOWN'}]});
    expect(JSON.parse(String(vi.mocked(globalThis.fetch).mock.calls[0][1]?.body))).toMatchObject({mqBindingCode,templateBindings:[{channel:'HTTP_CALLBACK',templateCode:'callback'}]});
  });

  it.each(['1', undefined, 2147483648])('rejects invalid Java int template version %j', async templateVersion => {
    respondWith({ ...deliveryResponse('EXTERNAL_SUBJECT'), templateVersion });
    await expect(getMessageDelivery('1')).rejects.toThrow();
  });

  it.each([undefined, 'false', 0])('rejects invalid mandatory trigger flag %j', async templateAllowed => {
    const trigger = triggerResponse();
    trigger.fields = [{ ...(trigger.fields as Array<Record<string, unknown>>)[0], templateAllowed }];
    respondWith([trigger]);
    await expect(listTriggerDefinitions()).rejects.toThrow();
  });

  it.each([5, '9223372036854775808'])('rejects malformed Long attachment bytes %j', async sizeBytes => {
    respondWith({ dryRun: true, success: true, status: 'OK', templateId: '1', templateCode: 'notice', templateVersion: 1,
      templateStatus: 'PUBLISHED', requestId: null, deliveries: [], renderedTemplates: [{ channel: 'EMAIL', contentFormat: 'PLAIN_TEXT',
        subject: null, body: 'body', emailSignatureMode: null, inlineImages: [], attachments: [{ filename: 'a.txt', contentType: 'text/plain', sizeBytes, resolutionStatus: 'RESOLVED', errorCode: null }] }] });
    await expect(testMessageTemplate('1', 'APP', { liveSend: false, variables: {} })).rejects.toThrow();
  });

  it.each(['fields', 'templateVariables', 'eventPayloadVariables', 'conditionFields',
    'availableContextEnrichers', 'resolvedTemplateVariables'])('rejects missing current trigger array %s', async (field) => {
    const trigger = triggerResponse();
    delete trigger[field];
    respondWith([trigger]);
    await expect(listTriggerDefinitions()).rejects.toThrow('Invalid trigger definition');
  });

  it('keeps explicit empty variable and condition arrays despite field capability flags', async () => {
    respondWith([triggerResponse()]);
    await expect(listTriggerDefinitions()).resolves.toMatchObject([{
      fields: [{ fieldName: 'declaredId', templateAllowed: true, conditionAllowed: true }],
      eventPayloadVariables: [], conditionFields: [], templateVariables: []
    }]);
  });

  it.each(['CHANNEL', 'SUPPLIER'])('rejects the retired %s recipient identity', async (recipientType) => {
    respondWith(deliveryResponse(recipientType));
    await expect(getMessageDelivery('1')).rejects.toThrow();
  });

  it('preserves registered external subject identity independently of system users', async () => {
    respondWith(deliveryResponse('EXTERNAL_SUBJECT'));
    await expect(getMessageDelivery('1')).resolves.toMatchObject({ recipientType: 'EXTERNAL_SUBJECT', recipientId: 'subject-1' });
  });

  it('sends the captured publication CAS token when saving a draft', async () => {
    respondWith(ruleResponse());
    await updateMessageEventRule('2096838831520124940', { ownerScope: 'APP', ruleName: 'Edited',
      triggerKind: 'EVENT', triggerCode: 'payment.succeeded', triggerSchemaVersion: 1, priority: 0,
      templateBindings: [], recipientStrategies: [], contextEnrichments: [], rateLimitSeconds: 0 }, '9007199254740999');
    const fetchMock = vi.mocked(globalThis.fetch);
    const request = fetchMock.mock.calls[0][1];
    expect(JSON.parse(String(request?.body))).toMatchObject({ expectedPublicationVersion: '9007199254740999', ruleName: 'Edited' });
  });
  it('preserves staged publication facts and full revision IDs', async () => {
    respondWith(page([{ ...ruleResponse(), status: 'DRAFT', publicationVersion: '0', draftRevisionId: '9223372036854775807', publishedRevisionId: null }]));
    const result = await listMessageEventRules({ ownerScope: 'APP', pageNo: 1, pageSize: 20 });
    expect(result.items[0]).toMatchObject({ status: 'DRAFT', publicationVersion: '0', draftRevisionId: '9223372036854775807', publishedRevisionId: null });
  });
  it('preserves an explicit withdrawn rule with an authored draft and no running selection', async () => {
    respondWith(page([{ ...ruleResponse(), status: 'WITHDRAWN', publicationVersion: '9007199254741000',
      draftRevisionId: '9223372036854775807', publishedRevisionId: null }]));
    const result = await listMessageEventRules({ ownerScope: 'APP', pageNo: 1, pageSize: 20 });
    expect(result.items[0]).toMatchObject({ status: 'WITHDRAWN', publicationVersion: '9007199254741000',
      draftRevisionId: '9223372036854775807', publishedRevisionId: null });
  });
  it('rejects numeric publication revision IDs', async () => {
    respondWith(page([{ ...ruleResponse(), draftRevisionId: 42 }]));
    await expect(listMessageEventRules({ ownerScope: 'APP', pageNo: 1, pageSize: 20 })).rejects.toThrow();
  });

  it.each([
    { appId: '1', ownerScope: 'APP' as const, tenantId: null },
    { appId: '2', ownerScope: 'APP' as const, tenantId: null },
    { appId: '1', ownerScope: 'TENANT' as const, tenantId: '42' },
    { appId: '2', ownerScope: 'TENANT' as const, tenantId: '42' }
  ])('loads templates with explicit $ownerScope owner in App $appId', async ({ appId, ownerScope, tenantId }) => {
    respondWith(page([{ ...templateResponse(), appId, tenantId }]));
    const result = await listMessageTemplates({ ownerScope, pageNo: 1, pageSize: 20 });
    expect(result.items).toMatchObject([{ appId, tenantId, livePublishedVersion: 2, latestVersion: 2, versionCount: 2 }]);
    expect(String(vi.mocked(globalThis.fetch).mock.calls[0][0])).toContain(`ownerScope=${ownerScope}`);
  });

  it('loads shared template version history without inventing a tenant', async () => {
    respondWith([templateResponse()]);

    const versions = await listMessageTemplateVersions('shared-notice', 'APP');

    expect(versions).toMatchObject([{ appId: '1', tenantId: null, version: 2 }]);
  });

  it('preserves the complete registered actor Long string', async () => {
    respondWith(page([{ ...templateResponse(), createdBy: '9223372036854775807' }]));
    const result = await listMessageTemplates({ ownerScope: 'APP', pageNo: 1, pageSize: 20 });
    expect(result.items[0].createdBy).toBe('9223372036854775807');
  });

  it.each(['0', '-1', '9223372036854775808', '01', 1001])('rejects invalid registered actor %s', async createdBy => {
    respondWith(page([{ ...templateResponse(), createdBy }]));
    await expect(listMessageTemplates({ ownerScope: 'APP', pageNo: 1, pageSize: 20 })).rejects.toThrow();
  });

  it.each([
    { appId: '1', ownerScope: 'APP' as const, tenantId: null },
    { appId: '2', ownerScope: 'APP' as const, tenantId: null },
    { appId: '1', ownerScope: 'TENANT' as const, tenantId: '42' },
    { appId: '2', ownerScope: 'TENANT' as const, tenantId: '42' }
  ])('loads rules with explicit $ownerScope owner in App $appId', async ({ appId, ownerScope, tenantId }) => {
    respondWith(page([{ ...ruleResponse(), appId, tenantId }]));
    const result = await listMessageEventRules({ ownerScope, pageNo: 1, pageSize: 20 });
    expect(result.items).toMatchObject([{ appId, tenantId, status: 'ENABLED' }]);
    expect(String(vi.mocked(globalThis.fetch).mock.calls[0][0])).toContain(`ownerScope=${ownerScope}`);
  });

  it.each(['APP', 'TENANT'] as const)('preserves the %s owner through every metadata mutation', async ownerScope => {
    for (const mutate of [deleteMessageTemplate, publishMessageTemplate]) {
      respondWith({ ...templateResponse(), tenantId: ownerScope === 'APP' ? null : '42' });
      await mutate('9223372036854775807', ownerScope);
      expect(String(vi.mocked(globalThis.fetch).mock.calls[0][0])).toContain(`/9223372036854775807`);
      expect(String(vi.mocked(globalThis.fetch).mock.calls[0][0])).toContain(`ownerScope=${ownerScope}`);
    }
    for (const mutate of [disableMessageEventRule, enableMessageEventRule]) {
      respondWith({ ...ruleResponse(), tenantId: ownerScope === 'APP' ? null : '42' });
      await mutate('9223372036854775807', ownerScope);
      expect(String(vi.mocked(globalThis.fetch).mock.calls[0][0])).toContain(`ownerScope=${ownerScope}`);
    }
    respondWith({ ...ruleResponse(), tenantId: ownerScope === 'APP' ? null : '42' });
    await publishMessageEventRule('9223372036854775807', ownerScope, '9007199254740999', 'exact-digest');
    const [url, request] = vi.mocked(globalThis.fetch).mock.calls[0];
    expect(String(url)).toContain(`ownerScope=${ownerScope}`);
    expect(JSON.parse(String(request?.body))).toEqual({ metadataRevisionId: '9007199254740999', expectedContentRevision: 'exact-digest' });
  });

  it.each([listMessageTemplates, listMessageEventRules])('rejects a catalog response belonging to another declared owner', async load => {
    const item = load === listMessageTemplates ? templateResponse() : ruleResponse();
    respondWith(page([{ ...item, tenantId: '42' }]));
    await expect(load({ ownerScope: 'APP', pageNo: 1, pageSize: 20 })).rejects.toThrow('owner scope');
    respondWith(page([{ ...item, tenantId: null }]));
    await expect(load({ ownerScope: 'TENANT', pageNo: 1, pageSize: 20 })).rejects.toThrow('owner scope');
  });

  it('rejects version history and publication responses for another declared owner', async () => {
    respondWith([{ ...templateResponse(), tenantId: '42' }]);
    await expect(listMessageTemplateVersions('shared-notice', 'APP')).rejects.toThrow('owner scope');
    respondWith(ruleResponse());
    await expect(publishMessageEventRule('9223372036854775807', 'TENANT', '9007199254740999', 'digest')).rejects.toThrow('owner scope');
  });

  it('validates the declared owner and content using only the current validation fields', async () => {
    respondWith({ valid: true, issues: [], warnings: [] });
    await validateMessageEventRule({ ownerScope: 'APP', ruleCode: 'notice', ruleName: 'Notice',
      triggerKind: 'EVENT', triggerCode: 'changed', triggerSchemaVersion: 1, priority: 0,
      templateBindings: [], recipientStrategies: [], contextEnrichments: [], rateLimitSeconds: 0 });
    const request = vi.mocked(globalThis.fetch).mock.calls[0][1];
    expect(JSON.parse(String(request?.body))).toEqual({ ownerScope: 'APP', triggerKind: 'EVENT',
      triggerCode: 'changed', triggerSchemaVersion: 1, templateBindings: [], recipientStrategies: [], contextEnrichments: [] });
  });

  it.each([listMessageTemplates, listMessageEventRules])('rejects missing App context in configuration', async (load) => {
    const item = load === listMessageTemplates ? templateResponse() : ruleResponse();
    respondWith(page([{ ...item, appId: null, tenantId: '42' }]));

    await expect(load({ ownerScope: 'APP', pageNo: 1, pageSize: 20 })).rejects.toThrow();
  });

  it.each([listMessageTemplates, listMessageEventRules])('rejects malformed tenant references', async (load) => {
    const item = load === listMessageTemplates ? templateResponse() : ruleResponse();
    respondWith(page([{ ...item, tenantId: 42 }]));

    await expect(load({ ownerScope: 'APP', pageNo: 1, pageSize: 20 })).rejects.toThrow();
  });
});

function deliveryResponse(recipientType: string) {
  return {
    id: '101', tenantId: '1', requestId: '102', channel: 'EMAIL', contentFormat: 'PLAIN_TEXT',
    messageType: 'TRANSACTIONAL', templateId: '103', templateCode: 'notice', templateVersion: 1,
    recipientType, recipientId: 'subject-1', bodySnapshot: '通知', status: 'SENT', attempts: 1, maxAttempts: 3,
    createdAt: '2026-09-30T10:00:00Z', updatedAt: '2026-09-30T10:00:00Z', versionNo: '0'
  };
}

function respondWith(data: unknown) {
  setAuthSession({ accessToken: 'test-access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
    ok: true,
    json: async () => ({ success: true, data })
  }));
}

function page(items: unknown[]) {
  return { items, total: String(items.length), pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false };
}

function templateResponse() {
  return {
    id: '2096838831520124930',
    appId: '1',
    tenantId: null,
    templateCode: 'shared-notice',
    templateName: '共享通知模板',
    channels: ['INBOX'],
    messageType: 'TRANSACTIONAL',
    contentFormat: 'PLAIN_TEXT',
    languageTag: 'zh-CN',
    version: 2,
    status: 'PUBLISHED',
    subjectTemplate: '通知',
    bodyTemplate: '有新的进展',
    providerTemplateId: null,
    variablesSchema: '{}',
    configPayload: '{}',
    publishedAt: '2026-09-07T05:00:00Z',
    publishedBy: '1001',
    createdBy: '1001', updatedBy: '1002',
    createdAt: '2026-09-07T05:00:00Z',
    updatedAt: '2026-09-07T05:00:00Z',
    versionNo: '0',
    livePublishedVersion: 2,
    latestVersion: 2,
    versionCount: 2
  };
}

function ruleResponse() {
  return {
    id: '2096838831520124940',
    appId: '1',
    tenantId: null,
    mqBindingCode: null, ruleCode: 'shared-notice-rule',
    ruleName: '共享事件规则',
    triggerKind: 'EVENT',
    triggerCode: 'payment.succeeded',
    triggerOutcome: null,
    triggerSchemaVersion: 1,
    status: 'ENABLED',
    priority: 10,
    conditionPayload: '{}',
    recipientStrategy: '[]',
    templateBindings: '[]',
    contextEnrichments: '[]',
    throttlePolicy: '{}',
    idempotencyPolicy: '{}',
    bizType: null,
    bizId: null,
    createdBy: '1001', updatedBy: '1002',
    createdAt: '2026-09-07T05:00:00Z',
    updatedAt: '2026-09-07T05:00:00Z',
    versionNo: '0', publicationVersion: '2', draftRevisionId: null, publishedRevisionId: '2096838831520124940'
  };
}

function triggerResponse(): Record<string, unknown> {
  return {
    kind: 'EVENT', code: 'foundation.changed', displayName: 'Changed', sourceModule: 'test', schemaVersion: 1,
    fields: [{ fieldName: 'declaredId', fieldType: 'STRING', required: true, sensitive: false,
      templateAllowed: true, conditionAllowed: true }],
    templateVariables: [], eventPayloadVariables: [], conditionFields: [],
    recommendedStrategyTypes: [], sampleVariables: {}, availableContextEnrichers: [], resolvedTemplateVariables: []
  };
}
