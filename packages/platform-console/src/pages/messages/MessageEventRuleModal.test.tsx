import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor} from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: 'rule-test', isAuthenticated: true, rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set() }) }));
vi.mock('../../shared/api/notificationApi', async () => ({ ...await vi.importActual<typeof import('../../shared/api/notificationApi')>('../../shared/api/notificationApi'),
  listMessageChannelAccounts: vi.fn().mockResolvedValue({items:[{id:'9007199254740993',accountName:'Callback receiver'}],total:1,pageNo:1,pageSize:50}),
  listNotificationDeliveryOptions: vi.fn().mockImplementation(async (query: { selectedCode?: string | null }) => ({ mode: 'MQ', canSelectTarget: true, defaultAvailable: true, defaultState: 'AVAILABLE', defaultTarget: { code: 'default-jobs', name: 'Default', brokerType: 'KAFKA', destinationLabel: 'jobs' }, selectedTarget: query.selectedCode ? { code: query.selectedCode, name: 'Rocket jobs', brokerType: 'ROCKETMQ', topic: 'notices' } : null, items: [], total: 0, pageNo: 1, pageSize: 20 })) }));

vi.mock('../../shared/api/iamApi', () => ({
  listEmployeeOrganizations: vi.fn().mockResolvedValue({ items: [] }),
  listRoles: vi.fn().mockResolvedValue([]),
  listOrgUnits: vi.fn().mockResolvedValue([])
}));

import { MessageEventRuleModal } from './MessageEventRuleModal';
import { MessageEventRuleDebugModal } from './MessageEventRuleDebugModal';
import type { RecipientStrategyDefinition, UpdateMessageEventRulePayload } from '../../shared/api/notificationApi';

const audience: RecipientStrategyDefinition = {
  strategyType: 'IAM_AUDIENCE', displayName: 'Explicit IAM audience', sourceModule: 'iam',
  supportedChannels: ['INBOX'], defaultChannels: ['INBOX'], configSchema: {}, requiresBizReference: false,
  defaultConfigPayload: {}, configUiSchema: { editor: 'IAM_AUDIENCE' }, applicableTriggers: [], examples: [], warnings: []
};

function modal(recipientStrategies: RecipientStrategyDefinition[]) {
  return <MessageEventRuleModal ownerScope="TENANT" open saving={false} editingRule={null} triggerDefinitions={[]}
    recipientStrategies={recipientStrategies} publishedTemplateOptions={[]} onCancel={() => undefined}
    onSubmit={() => undefined} />;
}

describe('MessageEventRuleModal capability catalog', () => {
  afterEach(cleanup);

  it('protects a JSON-only unfinished recipient strategy edit', async () => {
    const onCancel = vi.fn();
    const strategy = { ...audience, strategyType: 'CUSTOM', configUiSchema: {}, displayName: 'Custom' };
    render(<MessageEventRuleModal ownerScope="TENANT" open saving={false} editingRule={{
      mqBindingCode: null, id: '101', appId: '2', tenantId: null, ruleCode: 'test', ruleName: 'Test', triggerKind: 'EVENT', triggerCode: 'test', triggerSchemaVersion: 1,
      status: 'ENABLED', priority: 1, conditionPayload: '{}', recipientStrategy: JSON.stringify([{ strategyType: 'CUSTOM', channels: ['INBOX'], required: true, configPayload: {} }]),
      templateBindings: '[]', throttlePolicy: '{}', idempotencyPolicy: '{}', createdBy: '1', updatedBy: '1', createdAt: '', updatedAt: '', versionNo: '1', publicationVersion: '2', draftRevisionId: null, publishedRevisionId: '102'
    }} triggerDefinitions={[]} recipientStrategies={[strategy]} publishedTemplateOptions={[]} onCancel={onCancel} onSubmit={vi.fn()} />);
    fireEvent.click(await screen.findByRole('tab', { name: '收件人策略' }));
    fireEvent.click(await screen.findByRole('button', { name: /新增配置项/ }));
    fireEvent.click(screen.getByRole('tab', { name: '基础规则' }));
    fireEvent.click(screen.getByRole('tab', { name: '收件人策略' }));
    fireEvent.click(screen.getByRole('button', { name: /^取\s*消$/ }));
    expect(onCancel).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByLabelText('策略1配置键 1')).toHaveValue('');
  });
  it('does not synthesize IAM_AUDIENCE when the server catalog is empty', async () => {
    render(modal([]));
    fireEvent.click(await screen.findByRole('tab', { name: '收件人策略' }));
    fireEvent.mouseDown(await screen.findByRole('combobox', { name: '策略类型' }));
    await waitFor(() => expect(document.querySelector('.ant-select-dropdown .ant-empty')).not.toBeNull());
    expect(screen.queryByText('内部人群 (IAM_AUDIENCE)')).not.toBeInTheDocument();
  });

  it('offers the IAM audience only when explicitly declared in the server catalog', async () => {
    render(modal([audience]));
    fireEvent.click(await screen.findByRole('tab', { name: '收件人策略' }));
    fireEvent.mouseDown(await screen.findByRole('combobox', { name: '策略类型' }));
    expect(await screen.findByText('Explicit IAM audience (IAM_AUDIENCE)')).toBeInTheDocument();
  });
});

it.each([false, true])('locks rule composition and persists or explicitly clears its MQ choice: %s', async clear => {
  let validate!: (result: { valid: boolean; issues: []; warnings: [] }) => void;
  let save!: () => void;
  const onValidate = vi.fn<[UpdateMessageEventRulePayload], Promise<{ valid: boolean; issues: []; warnings: [] }>>(() => new Promise<{ valid: boolean; issues: []; warnings: [] }>(resolve => { validate = resolve; }));
  const onSubmit = vi.fn< [UpdateMessageEventRulePayload], Promise<void> >(() => new Promise<void>(resolve => { save = resolve; }));
  render(<MessageEventRuleModal ownerScope="TENANT" open saving={false} editingRule={{
    mqBindingCode: 'rocket-jobs', id: '101', appId: '2', tenantId: null, ruleCode: 'test', ruleName: 'Test', triggerKind: 'EVENT', triggerCode: 'test', triggerSchemaVersion: 1,
    status: 'ENABLED', priority: 1, conditionPayload: '{}', recipientStrategy: JSON.stringify([{ strategyType: 'IAM_AUDIENCE', channels: ['INBOX'], required: true, configPayload: { audienceMode: 'SELECTED', userIds: ['1'], includeChildOrgs: false, onlyActiveUsers: true } }]),
    templateBindings: JSON.stringify([{ channel: 'INBOX', templateCode: 'test', required: true }]), throttlePolicy: '{}', idempotencyPolicy: '{}', createdBy: '1', updatedBy: '1', createdAt: '', updatedAt: '', versionNo: '1', publicationVersion: '2', draftRevisionId: null, publishedRevisionId: '102'
  }} triggerDefinitions={[{ kind: 'EVENT', code: 'test', displayName: '测试事件', sourceModule: 'test', schemaVersion: 1, fields: [], templateVariables: [], eventPayloadVariables: [], conditionFields: [], recommendedStrategyTypes: ['IAM_AUDIENCE'], sampleVariables: {}, availableContextEnrichers: [], resolvedTemplateVariables: [] }]} recipientStrategies={[audience]} publishedTemplateOptions={[]} onCancel={vi.fn()} onSubmit={onSubmit} onValidate={onValidate} />);
  expect(await screen.findByText(/Rocket jobs/)).toBeInTheDocument();
  if (clear) fireEvent.click(screen.getByRole('button', { name: '自动选择（应用默认 MQ / 后台线程）' }));
  fireEvent.click(await screen.findByRole('button', { name: '保存草稿' }));
  await waitFor(() => expect(onValidate).toHaveBeenCalledOnce());
  expect(onValidate.mock.calls[0][0]).toMatchObject({ ownerScope: 'APP', mqBindingCode: clear ? null : 'rocket-jobs' });
  expect(screen.getByRole('combobox', { name: '作用域' })).toBeDisabled();
  expect(screen.getByLabelText('规则名称')).toBeDisabled();
  fireEvent.click(screen.getByRole('tab', { name: '收件人策略' }));
  for (const checkbox of await screen.findAllByRole('switch')) expect(checkbox).toBeDisabled();
  await act(async () => validate({ valid: true, issues: [], warnings: [] }));
  await waitFor(() => expect(onSubmit).toHaveBeenCalledOnce());
  expect(onSubmit.mock.calls[0]?.[0]).toMatchObject({ mqBindingCode: clear ? null : 'rocket-jobs' });
  expect(screen.getByLabelText('规则名称')).toBeDisabled();
  await act(async () => save());
  expect(screen.getByLabelText('规则名称')).not.toBeDisabled();
});

it('clears the stale strategy error after applying the first trigger recommendation', async () => {
  const trigger = {
    kind: 'EVENT' as const, code: 'task.completed', displayName: '任务完成', sourceModule: 'task', schemaVersion: 1,
    fields: [], templateVariables: [], eventPayloadVariables: [], conditionFields: [],
    recommendedStrategyTypes: ['TASK_OWNER'], sampleVariables: {}, availableContextEnrichers: [], resolvedTemplateVariables: []
  };
  const owner = { ...audience, strategyType: 'TASK_OWNER', displayName: '任务负责人', configUiSchema: {} };
  render(<MessageEventRuleModal ownerScope="TENANT" open saving={false} editingRule={null}
    triggerDefinitions={[trigger]} recipientStrategies={[owner]} publishedTemplateOptions={[]}
    onCancel={vi.fn()} onSubmit={vi.fn()} />);
  fireEvent.click(await screen.findByRole('button', { name: '保存草稿' }));
  await waitFor(() => expect(screen.getByLabelText('规则编码')).toHaveFocus());
  fireEvent.click(screen.getByRole('tab', { name: '触发与上下文' }));
  fireEvent.mouseDown(await screen.findByRole('combobox', { name: /触发定义/ }));
  fireEvent.click(await screen.findByText(/任务完成 .*task.completed/, { selector: '.ant-select-item-option-content' }));
  fireEvent.click(screen.getByRole('tab', { name: '收件人策略' }));
  expect(await screen.findByText('任务负责人 (TASK_OWNER)')).toBeVisible();
  expect(screen.getByRole('combobox', { name: /策略类型/ })).not.toHaveAttribute('aria-invalid', 'true');
  await waitFor(() => expect(screen.queryByText('请选择策略')).not.toBeInTheDocument());
});

it('keeps keyboard focus in an optional context enrichment list after adding and removing rows', async () => {
  const trigger = {
    kind: 'EVENT' as const, code: 'task.completed', displayName: '任务完成', sourceModule: 'task', schemaVersion: 1,
    fields: [], templateVariables: [], eventPayloadVariables: [], conditionFields: [],
    recommendedStrategyTypes: [], sampleVariables: {}, resolvedTemplateVariables: [],
    availableContextEnrichers: [{
      enricherType: 'TASK_INFO', displayName: '任务信息', sourceModule: 'task',
      applicableTriggerCodes: ['task.completed'], requiredFields: [], variables: []
    }]
  };
  render(<MessageEventRuleModal ownerScope="TENANT" open saving={false} editingRule={null}
    triggerDefinitions={[trigger]} recipientStrategies={[]} publishedTemplateOptions={[]}
    onCancel={vi.fn()} onSubmit={vi.fn()} />);
  fireEvent.click(await screen.findByRole('tab', { name: '触发与上下文' }));
  fireEvent.mouseDown(await screen.findByRole('combobox', { name: /触发定义/ }));
  fireEvent.click(await screen.findByText(/任务完成 .*task.completed/, { selector: '.ant-select-item-option-content' }));
  const add = () => screen.getByRole('button', { name: /新增上下文增强/ });
  await screen.findByRole('button', { name: /新增上下文增强/ });
  fireEvent.click(add());
  expect(screen.getByRole('combobox', { name: /增强器/ })).toHaveFocus();
  fireEvent.click(screen.getByRole('button', { name: /删除/ }));
  expect(add()).toHaveFocus();
});

it('routes a hidden required trigger error to its section and retains added template bindings', async () => {
  render(modal([]));
  fireEvent.change(await screen.findByLabelText('规则编码'), { target: { value: 'new_rule' } });
  fireEvent.change(screen.getByLabelText('规则名称'), { target: { value: 'New rule' } });
  fireEvent.click(screen.getByRole('tab', { name: '模板绑定' }));
  fireEvent.click(await screen.findByRole('button', { name: /新增模板绑定/ }));
  await waitFor(() => expect(screen.getByText('绑定 #2')).toBeVisible());
  fireEvent.click(screen.getByRole('tab', { name: '基础规则' }));
  fireEvent.click(screen.getByRole('tab', { name: '模板绑定' }));
  await waitFor(() => expect(screen.getByText('绑定 #2')).toBeVisible());
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  await waitFor(() => expect(screen.getByRole('tab', { name: '触发与上下文' })).toHaveAttribute('aria-selected', 'true'));
  expect(await screen.findByText('请从触发目录选择')).toBeVisible();
});

it.each([false, true])('preserves an HTTP callback recipient with explicit MQ or cleared AUTO routing: %s', async clear => {
  const submit = vi.fn();
  const fixed: RecipientStrategyDefinition = { ...audience, strategyType:'FIXED_RECIPIENTS', displayName:'Fixed recipients',
    supportedChannels:['HTTP_CALLBACK'], defaultChannels:['HTTP_CALLBACK'], configUiSchema:{editor:'FIXED_RECIPIENTS'} };
  render(<MessageEventRuleModal ownerScope="TENANT" open saving={false} editingRule={{
    mqBindingCode:'rocket-jobs',id:'101',appId:'2',tenantId:'9',ruleCode:'callback',ruleName:'Callback',triggerKind:'EVENT',triggerCode:'test',triggerSchemaVersion:1,
    status:'ENABLED',priority:0,conditionPayload:'{}',recipientStrategy:JSON.stringify([{strategyType:'FIXED_RECIPIENTS',channels:['HTTP_CALLBACK'],required:true,
      configPayload:{recipients:[{recipientType:'HTTP_CALLBACK_TARGET',recipientId:'9007199254740993',channels:['HTTP_CALLBACK']}]}}]),
    templateBindings:JSON.stringify([{channel:'HTTP_CALLBACK',templateCode:'callback',required:true}]),throttlePolicy:'{}',idempotencyPolicy:'{}',
    createdBy:'1',updatedBy:'1',createdAt:'',updatedAt:'',versionNo:'1',publicationVersion:'2',draftRevisionId:null,publishedRevisionId:'102'
  }} triggerDefinitions={[{kind:'EVENT',code:'test',displayName:'Test',sourceModule:'test',schemaVersion:1,fields:[],templateVariables:[],eventPayloadVariables:[],conditionFields:[],recommendedStrategyTypes:[],sampleVariables:{},availableContextEnrichers:[],resolvedTemplateVariables:[]}]}
    recipientStrategies={[fixed]} publishedTemplateOptions={[{label:'Callback template',value:'callback',channels:['HTTP_CALLBACK']}]}
    onCancel={vi.fn()} onSubmit={submit} />);
  expect(await screen.findByText(/Rocket jobs/)).toBeInTheDocument();
  if (clear) fireEvent.click(screen.getByRole('button',{name:'自动选择（应用默认 MQ / 后台线程）'}));
  fireEvent.click(screen.getByRole('tab',{name:'收件人策略'}));
  expect(await screen.findByText('Callback receiver')).toBeInTheDocument();
  expect(screen.getByRole('combobox',{name:'收件人'})).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button',{name:'保存草稿'}));
  await waitFor(() => expect(submit).toHaveBeenCalledOnce());
  expect(submit.mock.calls[0][0]).toMatchObject({mqBindingCode:clear ? null : 'rocket-jobs',templateBindings:[{channel:'HTTP_CALLBACK',templateCode:'callback'}],
    recipientStrategies:[{strategyType:'FIXED_RECIPIENTS',channels:['HTTP_CALLBACK'],configPayload:{recipients:[{recipientType:'HTTP_CALLBACK_TARGET',recipientId:'9007199254740993',channels:['HTTP_CALLBACK']}]}}]});
});

it('keeps an HTTP rule test locked during confirmation and sends the selected registered target', async () => {
  const submit = vi.fn();
  render(<MessageEventRuleDebugModal open saving={false} result={null} onClearResult={vi.fn()} triggerDefinitions={[]}
    rule={{
      mqBindingCode: null, id: '101', appId: '2', tenantId: '9', ruleCode: 'callback', ruleName: 'Callback',
      triggerKind: 'EVENT', triggerCode: 'test', triggerSchemaVersion: 1, status: 'ENABLED', priority: 0,
      conditionPayload: '{}', recipientStrategy: '[]', throttlePolicy: '{}', idempotencyPolicy: '{}',
      templateBindings: JSON.stringify([{ channel: 'HTTP_CALLBACK', templateCode: 'callback', required: true }]),
      createdBy: '1', updatedBy: '1', createdAt: '', updatedAt: '', versionNo: '1',
      publicationVersion: '2', draftRevisionId: null, publishedRevisionId: '102'
    }} onSubmit={submit} onCancel={vi.fn()} />);
  const live = await screen.findByRole('checkbox', { name: '真实发送到测试通道' });
  expect(live).toBeEnabled();
  fireEvent.click(live);
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '测试通道' }));
  fireEvent.click(await screen.findByText('HTTP 回调', { selector: '.ant-select-item-option-content' }));
  fireEvent.mouseDown(screen.getByRole('combobox', { name: 'HTTP 回调目标' }));
  fireEvent.click(await screen.findByText('Callback receiver', { selector: '.ant-select-item-option-content' }));
  fireEvent.click(screen.getByRole('button', { name: '真实发送' }));
  const confirm = await screen.findByRole('button', { name: '确认发送' });
  expect(screen.getAllByRole('button', { name: /关\s*闭/ }).at(-1)).toBeDisabled();
  expect(submit).not.toHaveBeenCalled();
  fireEvent.click(confirm);
  await waitFor(() => expect(submit).toHaveBeenCalledTimes(1));
  expect(submit).toHaveBeenCalledWith(expect.objectContaining({
    liveSend: true, testChannel: 'HTTP_CALLBACK', testRecipient: { channelAccountId: '9007199254740993' }
  }));
  await waitFor(() => expect(confirm).not.toBeInTheDocument());
});
