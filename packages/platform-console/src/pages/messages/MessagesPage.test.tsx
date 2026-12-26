import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { ApiError } from '../../shared/api/httpClient';
const refreshMe = vi.hoisted(() => vi.fn().mockResolvedValue(null));
const authFlags = vi.hoisted(() => ({ canManage: true, explicitManage: false, hasScope: false }));
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantId: '9', tenantType: 'ADMIN' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: authFlags.hasScope ? [{ resourceCode: 'notification:message', scopeType: 'ALL' }] : [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'test-session', refreshMe, rolesSet: new Set(authFlags.canManage ? ['SUPER_ADMIN'] : []), permissionsSet: new Set(authFlags.explicitManage ? ['notification:message:manage'] : ['notification:message:read']), isAuthenticated: true }) }));
import { act, cleanup, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ComponentType } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const apiMocks = vi.hoisted(() => {
  const emptyPage = {
    items: [],
    total: 0,
    pageNo: 1,
    pageSize: 20,
    totalPages: 0,
    hasNext: false
  };
  return {
    listNotificationDeliveryOptions: vi.fn().mockResolvedValue({ mode: 'MQ', canSelectTarget: true, defaultAvailable: true, defaultState: 'AVAILABLE', defaultTarget: { code: 'default-jobs', name: 'Default', brokerType: 'KAFKA', destinationLabel: 'jobs' }, selectedTarget: null, items: [], total: 0, pageNo: 1, pageSize: 20 }),
    sendManualNotification: vi.fn(),
    notificationOwnerScope: vi.fn((value: { tenantId: string | null }) => value.tenantId === null ? 'APP' : 'TENANT'),
    batchDispatchMessageDeliveries: vi.fn(),
    dispatchSelectedDeliveries: vi.fn(),
    createMessageChannelAccount: vi.fn(),
    createMessageEventRule: vi.fn(),
    createMessageTemplate: vi.fn(),
    deleteMessageTemplate: vi.fn(),
    disableMessageChannelAccount: vi.fn(),
    dispatchMessageDelivery: vi.fn(),
    disableMessageEventRule: vi.fn(),
    enableMessageChannelAccount: vi.fn(),
    enableMessageEventRule: vi.fn(),
    estimateRecipientStrategy: vi.fn(),
    getEmailSettings: vi.fn().mockResolvedValue({}),
    getMessageDelivery: vi.fn(),
    listMessageChannelAccounts: vi.fn().mockResolvedValue(emptyPage),
    listMessageDeliveries: vi.fn().mockResolvedValue(emptyPage),
    listMessageEventRules: vi.fn().mockResolvedValue(emptyPage),
    listMessageTemplateVersions: vi.fn().mockResolvedValue([]),
    listMessageTemplates: vi.fn().mockResolvedValue(emptyPage),
    listRecipientLookups: vi.fn().mockResolvedValue([]),
    listRecipientStrategies: vi.fn().mockResolvedValue([]),
    listTriggerDefinitions: vi.fn().mockResolvedValue([]),
    publishMessageTemplate: vi.fn(),
    testMessageEventRule: vi.fn(),
    testMessageTemplate: vi.fn(),
    updateEmailSettings: vi.fn(),
    updateMessageChannelAccount: vi.fn(),
    updateMessageEventRule: vi.fn(),
    updateMessageTemplate: vi.fn(),
    validateMessageEventRule: vi.fn()
  };
});

vi.mock('../../shared/api/notificationApi', () => apiMocks);

vi.mock('../../shared/api/fileApi', () => ({
  directUploadFile: vi.fn()
}));

import { MessagesPage } from './MessagesPage';
import { getNotificationHttpDetail } from '../../shared/api/notificationHttpApi';
vi.mock('../../shared/api/notificationHttpApi', () => ({ getNotificationHttpDetail: vi.fn() }));
import * as messagePageExports from './MessagesPage';

describe('MessagesPage', () => {
  afterEach(() => {
    cleanup();
  });

  beforeEach(() => {
    authFlags.canManage = true; authFlags.explicitManage = false; authFlags.hasScope = false;
    vi.mocked(getNotificationHttpDetail).mockReset();
    Object.values(apiMocks).forEach((mock) => mock.mockClear());
  });

  it('shows unaccepted HTTP deliveries without requesting a nonexistent Job binding', async () => {
    const user = userEvent.setup();
    const delivery = { id:'30',tenantId:'7',requestId:'20',channel:'HTTP_CALLBACK',contentFormat:'PLAIN_TEXT',messageType:'OPERATIONS',
      templateId:'10',templateCode:'notice',templateVersion:1,recipientType:'HTTP_CALLBACK_TARGET',recipientId:'40',bodySnapshot:'body',providerMessageId:'upstream-80',
      status:'SUPPRESSED',attempts:0,maxAttempts:3,createdAt:'2026-11-07T00:00:00Z',updatedAt:'2026-11-07T00:00:00Z',versionNo:'0' };
    apiMocks.listMessageDeliveries.mockResolvedValueOnce({items:[delivery],total:1,pageNo:1,pageSize:20,totalPages:1,hasNext:false});
    apiMocks.getMessageDelivery.mockResolvedValueOnce(delivery);
    render(<MessagesPage />);
    await user.click(await screen.findByRole('button',{name:'详情'}));
    expect(await screen.findByText('尚未受理 HTTP 投递，未创建发送任务')).toBeInTheDocument();
    const detail = within(screen.getByRole('dialog', { name: '投递详情 · 30' }));
    expect(detail.getByText('正文预览')).toBeVisible();
    expect(detail.getByRole('region', { name: 'HTTP 回调预览' })).toHaveTextContent('body');
    expect(detail.queryByRole('region', { name: '站内信预览' })).not.toBeInTheDocument();
    expect(detail.queryByText('upstream-80')).not.toBeInTheDocument();
    await user.click(detail.getByRole('button', { name: /供应商与投递时间/ }));
    expect(detail.getByText('upstream-80')).toBeVisible();
    expect(getNotificationHttpDetail).not.toHaveBeenCalled();
  });

  it.each([
    {status:'UNKNOWN' as const,canManage:true},
    {status:'UNKNOWN' as const,canManage:false},
    {status:'FAILED' as const,canManage:true}
  ])('shows the accepted callback Job and protects $status replay with permission $canManage', async ({status,canManage}) => {
    authFlags.canManage = canManage;
    const delivery = { id:'30',tenantId:'7',requestId:'20',channel:'HTTP_CALLBACK',contentFormat:'PLAIN_TEXT',messageType:'OPERATIONS',
      templateId:'10',templateCode:'notice',templateVersion:1,recipientType:'HTTP_CALLBACK_TARGET',recipientId:'40',bodySnapshot:'body',asyncJobId:'9007199254740993',
      status,attempts:1,maxAttempts:3,createdAt:'2026-11-07T00:00:00Z',updatedAt:'2026-11-07T00:00:00Z',versionNo:'0' };
    apiMocks.listMessageDeliveries.mockResolvedValueOnce({items:[delivery],total:1,pageNo:1,pageSize:20,totalPages:1,hasNext:false});
    apiMocks.getMessageDelivery.mockResolvedValueOnce(delivery);
    vi.mocked(getNotificationHttpDetail).mockResolvedValue({binding:{id:'60',deliveryId:'30',activeJobId:'9007199254740993',accountId:'40',profileId:'50',generation:1,versionNo:'1',
      generationDeadline:'2026-11-07T01:05:00Z',generationAcceptedAt:'2026-11-07T01:00:00Z',secret:false,origin:'https://example.com:443',finalPath:'/notify',
      bodyDigest:'a'.repeat(64),targetDigest:'b'.repeat(64),idempotencyKey:'notification:30'},attempts:[],actions:[],safeResumeAvailable:false});
    render(<MessagesPage allowedTabs={['send-records']} />);
    await userEvent.click(await screen.findByRole('button',{name:'详情'}));
    expect(await screen.findByRole('link',{name:'异步任务 9007199254740993'})).toHaveAttribute('href','/platform/async-jobs?jobId=9007199254740993');
    expect(getNotificationHttpDetail).toHaveBeenCalledWith('30');
    expect(screen.queryByRole('button',{name:'重发'})).not.toBeInTheDocument();
    expect(screen.queryByText('尚未受理 HTTP 投递，未创建发送任务')).not.toBeInTheDocument();
    if (status === 'UNKNOWN') expect(screen.getByText('自动重试已停止，远端效果待核对')).toBeInTheDocument();
    if (status === 'UNKNOWN' && canManage) expect(screen.getByRole('button',{name:/记录核对/})).toBeInTheDocument();
    else expect(screen.queryByRole('button',{name:/记录核对/})).not.toBeInTheDocument();
  });

  it('does not prefetch editor catalogs when the delivery list also offers management tabs', async () => {
    const user = userEvent.setup();
    render(<MessagesPage />);
    await waitFor(() => expect(apiMocks.listMessageDeliveries).toHaveBeenCalledOnce());
    expect(apiMocks.listTriggerDefinitions).not.toHaveBeenCalled();
    expect(apiMocks.listRecipientLookups).not.toHaveBeenCalled();
    expect(apiMocks.listRecipientStrategies).not.toHaveBeenCalled();
    expect(apiMocks.listMessageTemplates).not.toHaveBeenCalled();

    await user.click(screen.getByRole('button', { name: '手动发送' }));
    await screen.findByRole('dialog', { name: '手动发送' });
    await waitFor(() => expect(apiMocks.listRecipientStrategies).toHaveBeenCalledOnce());
    expect(apiMocks.listRecipientLookups).toHaveBeenCalledOnce();
    expect(apiMocks.listTriggerDefinitions).not.toHaveBeenCalled();
    await waitFor(() => expect(apiMocks.listMessageTemplates).toHaveBeenCalledTimes(2));
    expect(apiMocks.listMessageTemplates.mock.calls.map(args => args[0].ownerScope).sort()).toEqual(['APP', 'TENANT']);
  });

  it('offers formal manual sending from the records page and loads its composition catalogs on demand', async () => {
    const user = userEvent.setup();
    render(<MessagesPage allowedTabs={['send-records']} />);
    expect(apiMocks.listRecipientStrategies).not.toHaveBeenCalled();
    expect(screen.getByRole('tablist')).not.toContainElement(screen.getByRole('button', { name: '手动发送' }));
    await user.click(screen.getByRole('button', { name: '手动发送' }));
    expect(await screen.findByRole('dialog', { name: '手动发送' })).toBeInTheDocument();
    await waitFor(() => expect(apiMocks.listRecipientStrategies).toHaveBeenCalled());
  });

  it('keeps the manual draft read-only on management permission loss in the same session', async () => {
    const user = userEvent.setup();
    const view = render(<MessagesPage allowedTabs={['send-records']} />);
    await user.click(screen.getByRole('button', { name: '手动发送' }));
    await user.type(await screen.findByLabelText('业务类型 bizType'), 'notice');
    authFlags.canManage = false;
    view.rerender(<MessagesPage allowedTabs={['send-records']} />);
    expect(screen.getByLabelText('业务类型 bizType')).toHaveValue('notice');
    expect(screen.getByLabelText('业务类型 bizType')).toBeDisabled();
    expect(screen.queryByRole('button', { name: '发送通知' })).toBeNull();
  });

  it('hides formal manual sending when the operator lacks notification management permission', () => {
    authFlags.canManage = false;
    render(<MessagesPage allowedTabs={['send-records']} />);
    expect(screen.queryByRole('button', { name: '手动发送' })).not.toBeInTheDocument();
    expect(apiMocks.sendManualNotification).not.toHaveBeenCalled();
  });

  it.each([
    { explicitManage: false, hasScope: true, allowed: false },
    { explicitManage: true, hasScope: false, allowed: false },
    { explicitManage: true, hasScope: true, allowed: true }
  ])('requires management permission and ALL scope for composing a rule ($explicitManage / $hasScope)', async flags => {
    Object.assign(authFlags, { canManage: false, explicitManage: flags.explicitManage, hasScope: flags.hasScope });
    const item = { id: '102', appId: '2', tenantId: '9', ruleCode: 'scope-rule', ruleName: 'Scope rule', triggerKind: 'EVENT',
      triggerCode: 'example', triggerSchemaVersion: 1, status: 'ENABLED', templateBindings: '[]', recipientStrategy: '[]', throttlePolicy: '{}' };
    apiMocks.listMessageEventRules.mockResolvedValueOnce({ items: [item], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    render(<MessagesPage allowedTabs={['rules']} />);
    await screen.findByText('scope-rule');
    for (const name of ['新增规则', /编\s*辑/, '链路调试', /停\s*用/]) {
      expect(Boolean(screen.queryByRole('button', { name }))).toBe(flags.allowed);
    }
    if (!flags.allowed) {
      await userEvent.click(screen.getByRole('button', { name: /查\s*看/ }));
      expect(await screen.findByRole('dialog', { name: '查看事件规则' })).toBeInTheDocument();
      expect(screen.getByLabelText('规则名称')).toBeDisabled();
      expect(screen.queryByRole('button', { name: '保存草稿' })).toBeNull();
      expect(apiMocks.validateMessageEventRule).not.toHaveBeenCalled();
    }
  });

  it('preserves authored debug inputs when the trigger catalog recovers', async () => {
    const user = userEvent.setup();
    const rule = { id: '12', appId: '2', tenantId: '4', ruleCode: 'sample', ruleName: 'Sample', triggerKind: 'EVENT',
      triggerCode: 'test', triggerSchemaVersion: 1, status: 'ENABLED',
      templateBindings: '[{"channel":"INBOX","templateCode":"sample"}]', recipientStrategy: '[]', throttlePolicy: '{}' };
    apiMocks.listMessageEventRules.mockResolvedValueOnce({ items: [rule], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    apiMocks.listTriggerDefinitions.mockRejectedValueOnce(new Error('Offline')).mockResolvedValueOnce([
      { kind: 'EVENT', code: 'test', schemaVersion: 1, fields: [], sampleVariables: { code: '424242' } }
    ]);
    render(<MessagesPage allowedTabs={['rules']} />);
    await user.click(await screen.findByRole('button', { name: '链路调试' }));
    const field = screen.getByLabelText('验证码 code');
    await user.clear(field);
    await user.type(field, '103102');
    (await screen.findByRole('button', { name: '重试加载触发定义' })).focus();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(screen.queryByRole('button', { name: '重试加载触发定义' })).toBeNull());
    expect(await screen.findByText('触发定义已加载')).toHaveFocus();
    expect(field).toHaveValue('103102');
    expect(apiMocks.listTriggerDefinitions).toHaveBeenCalledTimes(2);
    expect(apiMocks.listRecipientStrategies).not.toHaveBeenCalled();
    expect(apiMocks.listMessageTemplates).not.toHaveBeenCalled();
  });

  it('requests only triggers for template editing and retains changes after a retry', async () => {
    const user = userEvent.setup();
    apiMocks.listTriggerDefinitions.mockRejectedValueOnce(new Error('Offline'));
    render(<MessagesPage allowedTabs={['templates']} />);
    await waitFor(() => expect(apiMocks.listMessageTemplates).toHaveBeenCalledOnce());
    expect(apiMocks.listTriggerDefinitions).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '新增模板' }));
    const field = screen.getByLabelText('模板名称');
    await user.type(field, 'Retained template');
    await user.click(await screen.findByRole('button', { name: '重试加载触发定义' }));
    await waitFor(() => expect(screen.queryByRole('button', { name: '重试加载触发定义' })).toBeNull());
    expect(field).toHaveValue('Retained template');
    expect(apiMocks.listTriggerDefinitions).toHaveBeenCalledTimes(2);
    expect(apiMocks.listRecipientLookups).not.toHaveBeenCalled();
    expect(apiMocks.listRecipientStrategies).not.toHaveBeenCalled();
    expect(apiMocks.listMessageTemplates).toHaveBeenCalledOnce();
  });

  it('retries only the failed published page without losing a rule draft', async () => {
    const user = userEvent.setup();
    const first = { items: [], total: 124, pageNo: 1, pageSize: 100, totalPages: 2, hasNext: true };
    apiMocks.listMessageTemplates.mockResolvedValueOnce(first)
      .mockResolvedValueOnce({ ...first, hasNext: false }).mockRejectedValueOnce(new Error('Offline'));
    render(<MessagesPage allowedTabs={['rules']} />);
    await user.click(await screen.findByRole('button', { name: '新增规则' }));
    await user.type(screen.getByLabelText('规则名称'), 'Draft');
    await user.click(screen.getByRole('tab', { name: '模板绑定' }));
    await user.click(await screen.findByRole('button', { name: '加载更多已发布模板' }));
    await user.click(await screen.findByRole('button', { name: '重试加载已发布模板' }));
    await waitFor(() => expect(screen.queryByRole('button', { name: '重试加载已发布模板' })).toBeNull());
    expect(apiMocks.listMessageTemplates.mock.calls.map(([request]) => [request.ownerScope, request.pageNo])).toEqual([
      ['APP', 1], ['TENANT', 1], ['APP', 2], ['APP', 2]
    ]);
    expect(screen.getByLabelText('规则名称')).toHaveValue('Draft');
    expect(apiMocks.listRecipientLookups).toHaveBeenCalledOnce();
  });

  it('retries the failed recipient catalog in the drawer without discarding the rule draft', async () => {
    apiMocks.listRecipientStrategies.mockRejectedValueOnce(new Error('Offline'));
    const user = userEvent.setup();
    render(<MessagesPage allowedTabs={['rules']} />);
    await user.click(await screen.findByRole('button', { name: '新增规则' }));
    await user.type(screen.getByLabelText('规则名称'), 'Saved input');
    expect(await screen.findByText(/收件人策略目录加载失败/)).toBeVisible();
    const retry = screen.getByRole('button', { name: '重试加载目录' });
    await user.click(retry);
    await waitFor(() => expect(apiMocks.listRecipientStrategies).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.queryByRole('button', { name: '重试加载目录' })).toBeNull());
    expect(screen.getByLabelText('规则名称')).toHaveValue('Saved input');
    expect(apiMocks.listTriggerDefinitions).toHaveBeenCalledOnce();
    expect(apiMocks.listRecipientLookups).toHaveBeenCalledOnce();
  });

  it('shows the full message management tabs on the admin configuration page', () => {
    render(<MessagesPage />);

    expect(screen.getByRole('tab', { name: '发送消息记录' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '消息模板' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '事件规则' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '通道账号' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '邮件设置' })).toBeInTheDocument();
  });

  it('associates the new account channel label with the editor even after opening the delivery and template filters', async () => {
    const user = userEvent.setup();
    render(<MessagesPage />);
    await user.click(screen.getByRole('tab', { name: '消息模板' }));
    await user.click(screen.getByRole('tab', { name: '通道账号' }));
    const filter = screen.getByRole('combobox', { name: '通道' });
    await user.click(screen.getByRole('button', { name: '新增通道账号' }));
    const dialog = await screen.findByRole('dialog', { name: '新增通道账号' });
    const channel = within(dialog).getByRole('combobox', { name: /通道$/ });
    expect(channel.id).not.toEqual(filter.id);
    expect(document.getElementById(channel.id)).toBe(channel);
  });

  it('reloads the published template choices for the rule owner without resetting authored fields', async () => {
    const user = userEvent.setup();
    render(<MessagesPage />);
    await user.click(screen.getByRole('tab', { name: '事件规则' }));
    await user.click(screen.getByRole('button', { name: '新增规则' }));
    await user.type(screen.getByLabelText('规则名称'), 'Retained rule');
    apiMocks.listMessageTemplates.mockClear();
    await user.click(screen.getByRole('combobox', { name: '作用域' }));
    await user.click(await screen.findByText('当前应用', { selector: '.ant-select-item-option-content' }));
    await waitFor(() => expect(apiMocks.listMessageTemplates).toHaveBeenCalledWith(
      expect.objectContaining({ ownerScope: 'APP', status: 'PUBLISHED' }), expect.any(AbortSignal)
    ));
    expect(apiMocks.listMessageTemplates.mock.calls.every(([query]) => query.ownerScope === 'APP')).toBe(true);
    expect(screen.getByLabelText('规则名称')).toHaveValue('Retained rule');
  });

  it('shows only delivery records on the runtime page and does not load configuration catalogs', async () => {
    const MessageRecordsPage =
      (messagePageExports as Record<string, unknown>).MessageRecordsPage as ComponentType;

    expect(MessageRecordsPage).toBeTypeOf('function');

    render(<MessageRecordsPage />);

    expect(screen.getByRole('tab', { name: '发送消息记录' })).toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '消息模板' })).not.toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '事件规则' })).not.toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '通道账号' })).not.toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '邮件设置' })).not.toBeInTheDocument();

    await waitFor(() => expect(apiMocks.listMessageDeliveries).toHaveBeenCalledTimes(1));
    expect(apiMocks.listTriggerDefinitions).not.toHaveBeenCalled();
    expect(apiMocks.listRecipientLookups).not.toHaveBeenCalled();
    expect(apiMocks.listRecipientStrategies).not.toHaveBeenCalled();
    expect(apiMocks.listMessageTemplates).not.toHaveBeenCalled();
  });
});


describe('MessagesPage mutation confirmations', () => {
  beforeEach(() => {
    authFlags.canManage = true; authFlags.explicitManage = false; authFlags.hasScope = false;
    Object.values(apiMocks).forEach(mock => mock.mockClear());
    apiMocks.getMessageDelivery.mockReset();
    apiMocks.dispatchSelectedDeliveries.mockReset();
    refreshMe.mockClear();
  });
  afterEach(() => {
    cleanup();
    for (const list of [apiMocks.listMessageTemplates, apiMocks.listMessageEventRules, apiMocks.listMessageChannelAccounts]) {
      list.mockResolvedValue({ items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false });
    }
  });
  it.each(['DRAFT', 'WITHDRAWN'] as const)('shows the %s publication entry without native enable or disable actions', async (status) => {
    apiMocks.listMessageEventRules.mockResolvedValue({ items: [{ id: '101', appId: '2', tenantId: '9', ruleCode: 'pending',
      ruleName: '待发布规则', triggerKind: 'EVENT', triggerCode: 'event', triggerSchemaVersion: 1, status, priority: 0,
      templateBindings: '[]', recipientStrategy: '[]', contextEnrichments: '[]', publicationVersion: '1', draftRevisionId: '102', publishedRevisionId: null }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    const user = userEvent.setup(); render(<MessagesPage />);
    await user.click(screen.getByRole('tab', { name: '事件规则' }));
    const row = await screen.findByRole('row', { name: /待发布规则/ });
    expect(within(row).getByText(status === 'WITHDRAWN' ? '已撤回' : '未发布')).toBeInTheDocument();
    expect(within(row).getByRole('button', { name: '版本与发布' })).toBeInTheDocument();
    expect(within(row).queryByRole('button', { name: /启用|停用/ })).not.toBeInTheDocument();
  });
  const failedDelivery = { id: '9007199254740993', tenantId: '9', requestId: '20', channel: 'INBOX', contentFormat: 'TEXT',
    messageType: 'OPERATIONS', templateCode: 'notice', templateVersion: 1, recipientType: 'SYS_USER',
    recipientId: '42', bodySnapshot: 'body', status: 'FAILED', attempts: 1, maxAttempts: 3, versionNo: '7' };
  const failures = { items: [failedDelivery], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false };

  it.each([false, true])('does not expose retry without both management permission and scope, manage=%s', async manage => {
    authFlags.canManage = false;
    authFlags.explicitManage = manage;
    authFlags.hasScope = !manage;
    apiMocks.listMessageDeliveries.mockResolvedValueOnce(failures);
    apiMocks.getMessageDelivery.mockResolvedValueOnce(failedDelivery);
    render(<MessagesPage allowedTabs={['send-records']} />);
    await userEvent.click(await screen.findByRole('button', { name: '详情' }));
    expect(screen.queryByRole('button', { name: /重\s*发/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '手动发送' })).not.toBeInTheDocument();
  });

  it('cannot dispatch an empty filtered result', async () => {
    const user = userEvent.setup();
    render(<MessagesPage allowedTabs={['send-records']} />);
    await user.type(screen.getByRole('textbox', { name: /模板编码/ }), 'NO_MATCH');
    await user.click(screen.getByRole('combobox', { name: '状态' }));
    await user.click(await screen.findByText('失败', { selector: '.ant-select-item-option-content' }));
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));
    await waitFor(() => expect(apiMocks.listMessageDeliveries).toHaveBeenCalledWith(expect.objectContaining({ keyword: 'NO_MATCH', status: 'FAILED' })));
    expect(screen.getByRole('button', { name: /批量重发/ })).toBeDisabled();
    expect(apiMocks.batchDispatchMessageDeliveries).not.toHaveBeenCalled();
  });

  it.each([403, 409])('locks a rejected single confirmation and reconciles status or access after %i', async status => {
    apiMocks.listMessageDeliveries.mockResolvedValueOnce(failures);
    apiMocks.getMessageDelivery.mockResolvedValueOnce(failedDelivery);
    if (status === 409) apiMocks.getMessageDelivery.mockResolvedValueOnce({ ...failedDelivery, status: 'SENT' });
    apiMocks.dispatchSelectedDeliveries.mockRejectedValueOnce(new ApiError('permission', 'denied', status));
    const user = userEvent.setup();
    render(<MessagesPage allowedTabs={['send-records']} />);
    await user.click(await screen.findByRole('button', { name: '详情' }));
    await user.click(await screen.findByRole('button', { name: /^(重\s*发)$/ }));
    const confirm = await screen.findByRole('button', { name: '确认重发' });
    await user.click(confirm);
    expect(await screen.findByText(status === 403 ? /已无权重发通知/ : /投递状态或范围已变化/)).toBeVisible();
    expect(apiMocks.dispatchSelectedDeliveries).toHaveBeenCalledWith([{ deliveryId: failedDelivery.id, versionNo: '7' }]);
    if (status === 403) {
      expect(refreshMe).toHaveBeenCalled();
      expect(screen.queryByRole('button', { name: /批量重发/ })).not.toBeInTheDocument();
    } else {
      expect(confirm).toBeDisabled();
      expect(apiMocks.getMessageDelivery).toHaveBeenCalledTimes(2);
    }
  });

  it('requires a fresh query after editing the current filter or when the query fails', async () => {
    apiMocks.listMessageDeliveries.mockResolvedValueOnce(failures).mockResolvedValueOnce(failures)
      .mockRejectedValueOnce(new Error('unavailable')).mockResolvedValueOnce(failures);
    const user = userEvent.setup();
    render(<MessagesPage allowedTabs={['send-records']} />);
    await user.click(screen.getByRole('combobox', { name: '状态' }));
    await user.click(await screen.findByText('失败', { selector: '.ant-select-item-option-content' }));
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));
    const retry = screen.getByRole('button', { name: /批量重发/ });
    await waitFor(() => expect(retry).toBeEnabled());
    await user.type(screen.getByRole('textbox', { name: /模板编码/ }), 'notice');
    expect(retry).toBeDisabled();
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));
    expect(await screen.findByText('发送消息记录加载失败')).toBeVisible();
    expect(retry).toBeDisabled();
    await user.click(screen.getByRole('button', { name: /重\s*试/ }));
    await waitFor(() => expect(retry).toBeEnabled());
    expect(apiMocks.dispatchSelectedDeliveries).not.toHaveBeenCalled();
  });

  it('confirms only the eligible page revisions, holds the lock and reports individual outcomes', async () => {
    authFlags.canManage = false; authFlags.explicitManage = true; authFlags.hasScope = true;
    let resolve!: (value: unknown) => void;
    apiMocks.dispatchSelectedDeliveries.mockReturnValueOnce(new Promise(r => { resolve = r; }));
    apiMocks.listMessageDeliveries.mockResolvedValueOnce(failures).mockResolvedValueOnce({
      ...failures, items: [failedDelivery, { ...failedDelivery, id: '87' }, { ...failedDelivery, id: '88', channel: 'HTTP_CALLBACK' }], total: 3
    });
    const user = userEvent.setup();
    render(<MessagesPage allowedTabs={['send-records']} />);
    await user.type(screen.getByRole('textbox', { name: /模板编码/ }), 'notice');
    await user.click(screen.getByRole('combobox', { name: '状态' }));
    await user.click(await screen.findByText('失败', { selector: '.ant-select-item-option-content' }));
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));
    const retry = screen.getByRole('button', { name: /批量重发/ });
    await waitFor(() => expect(retry).toBeEnabled());
    await user.click(retry);
    const popup = await screen.findByRole('dialog');
    expect(popup).toHaveAccessibleName(/本页 2 条/);
    await waitFor(() => expect(within(popup).getByText(/9007199254740993/)).toBeVisible());
    const confirm = within(popup).getByRole('button', { name: '确认重发' });
    await user.dblClick(confirm);
    expect(apiMocks.dispatchSelectedDeliveries).toHaveBeenCalledOnce();
    expect(apiMocks.dispatchSelectedDeliveries).toHaveBeenCalledWith([
      { deliveryId: '9007199254740993', versionNo: '7' }, { deliveryId: '87', versionNo: '7' }
    ]);
    await act(async () => resolve({ items: [{ deliveryId: failedDelivery.id, status: 'DISPATCHED' }, { deliveryId: '87', status: 'FAILED' }] }));
    expect(await screen.findByText(/已受理 1 条，失败 1 条，跳过 0 条/)).toBeVisible();
    await waitFor(() => expect(screen.getByRole('group', { name: '批量重发结果' })).toHaveFocus());
    expect(apiMocks.batchDispatchMessageDeliveries).not.toHaveBeenCalled();
  });

  it.each([
    { tab: '消息模板', name: 'generic-template', title: '确认删除该模板？', action: '删除', confirm: '确定删除', list: apiMocks.listMessageTemplates, mutate: apiMocks.deleteMessageTemplate,
      ownerScope: 'APP', item: { id: '101', appId: '2', templateCode: 'generic-template', templateName: 'Generic template', channels: ['INBOX'], messageType: 'SYSTEM', contentFormat: 'TEXT', status: 'DRAFT', version: 1, tenantId: null } },
    { tab: '事件规则', name: 'generic-rule', title: '确认停用该规则？', action: '停用', confirm: '确定停用', list: apiMocks.listMessageEventRules, mutate: apiMocks.disableMessageEventRule,
      ownerScope: 'TENANT', item: { id: '102', appId: '2', tenantId: '9', ruleCode: 'generic-rule', ruleName: 'Generic rule', triggerKind: 'EVENT', triggerCode: 'test.event', triggerSchemaVersion: 1, status: 'ENABLED', templateBindings: '[]' } },
    { tab: '通道账号', name: 'generic-channel', title: '确认停用该通道账号？', action: '停用', confirm: '确定停用', list: apiMocks.listMessageChannelAccounts, mutate: apiMocks.disableMessageChannelAccount,
      ownerScope: undefined, item: { id: '103', channel: 'SMS', providerCode: 'generic-channel', accountName: 'Generic channel', status: 'ENABLED', credentialConfigured: true } }
  ])('awaits the server response for $tab', async ({ tab, name, title, action, confirm, list, mutate, item, ownerScope }) => {
    list.mockResolvedValue({ items: [item], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    let resolve!: () => void;
    mutate.mockReturnValueOnce(new Promise<void>(r => { resolve = r; }));
    const user = userEvent.setup(); render(<MessagesPage />);
    await user.click(screen.getByRole('tab', { name: tab }));
    const row = await screen.findByRole('row', { name: new RegExp(name) });
    await user.click(within(row).getByRole('button', { name: action }));
    const popup = await screen.findByRole('tooltip');
    await user.click(within(popup).getByRole('button', { name: confirm }));
    await waitFor(() => expect(mutate).toHaveBeenCalledWith(...(ownerScope ? [item.id, ownerScope] : [item.id])));
    expect(screen.getByText(title)).toBeVisible();
    await act(async () => resolve());
  });
});
