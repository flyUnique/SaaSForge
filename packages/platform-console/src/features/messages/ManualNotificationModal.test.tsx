import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { ApiError } from '../../shared/api/httpClient';
import { ManualNotificationModal } from './ManualNotificationModal';
import type { RecipientStrategyDefinition } from '../../shared/api/notificationApi';
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: 'manual-session', isAuthenticated: true, rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set() }) }));
vi.mock('../../shared/api/iamApi', () => ({ listEmployeeOrganizations: vi.fn().mockResolvedValue({items:[]}), listRoles: vi.fn().mockResolvedValue([]), listOrgUnits: vi.fn().mockResolvedValue([]) }));
vi.mock('../../shared/api/notificationApi', async () => ({ ...await vi.importActual<typeof import('../../shared/api/notificationApi')>('../../shared/api/notificationApi'), sendManualNotification: vi.fn(), listMessageChannelAccounts: vi.fn().mockResolvedValue({items:[{id:'40',accountName:'Callback receiver'}],total:1,pageNo:1,pageSize:50}) }));
vi.mock('./NotificationMqTargetSelect', async () => {
  const React = await import('react');
  return { NotificationMqTargetSelect: React.forwardRef(function Target(props: {value?:string|null;onChange?:(value:string|null)=>void}, ref) {
    React.useImperativeHandle(ref,() => ({ validate() {} }));
    return <select aria-label="MQ 发送目标" value={props.value ?? ''} onChange={event => props.onChange?.(event.target.value || null)}><option value="">默认</option><option value="rocket-jobs">Rocket jobs</option></select>;
  }) };
});
import { sendManualNotification } from '../../shared/api/notificationApi';
const strategy: RecipientStrategyDefinition = { strategyType:'FIXTURE_RECIPIENTS', displayName:'Fixture recipients', sourceModule:'fixture', supportedChannels:['INBOX','EMAIL'],defaultChannels:['INBOX','EMAIL'],
  configSchema:{},requiresBizReference:false,defaultConfigPayload:{},configUiSchema:{},applicableTriggers:[],examples:[],warnings:[] };
const props = { open:true, onCancel:vi.fn(),onAccepted:vi.fn(),recipientStrategies:[strategy],publishedTemplateOptions:[{label:'Notice',value:'notice',channels:['INBOX' as const,'EMAIL' as const]}] };
beforeEach(() => { vi.clearAllMocks(); vi.stubGlobal('crypto',{randomUUID:() => 'stable-draft-key'}); });
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
async function fillDraft() {
  expect(await screen.findByRole('dialog',{name:'手动发送'})).toBeInTheDocument();
  fireEvent.change(screen.getByRole('textbox',{name:'业务类型 bizType'}),{target:{value:'test'}});
  fireEvent.change(screen.getByRole('textbox',{name:'业务 ID bizId'}),{target:{value:'test-1'}});
  fireEvent.change(screen.getByRole('combobox',{name:'MQ 发送目标'}),{target:{value:'rocket-jobs'}});
  fireEvent.click(screen.getByRole('tab',{name:'模板绑定'}));
  fireEvent.change(screen.getByRole('combobox',{name:'模板编码'}),{target:{value:'notice'}});
  fireEvent.click(screen.getByRole('tab',{name:'收件人策略'}));
  fireEvent.mouseDown(screen.getByRole('combobox',{name:'策略类型'}));
  fireEvent.click(await screen.findByText('Fixture recipients (FIXTURE_RECIPIENTS)'));
}
it('uses formal admission once and preserves the exact draft/key through a rejected attempt', async () => {
  vi.mocked(sendManualNotification).mockRejectedValueOnce(new Error('409')).mockResolvedValue({requestId:'9007199254740993',requestStatus:'DISPATCHING',deliveries:[]});
  render(<ManualNotificationModal {...props} />);
  await fillDraft();
  const submit = screen.getByRole('button',{name:'发送通知'});
  fireEvent.click(submit); fireEvent.click(submit);
  await waitFor(() => expect(sendManualNotification).toHaveBeenCalledTimes(1));
  expect(await screen.findByText(/输入.*已保留|草稿.*保留/)).toBeInTheDocument();
  const first = vi.mocked(sendManualNotification).mock.calls[0][0];
  expect(first).toMatchObject({mqBindingCode:'rocket-jobs',idempotencyKey:expect.stringContaining('stable-draft-key'),messageType:'TRANSACTIONAL',templateBindings:[{channel:'INBOX',templateCode:'notice'}],recipientStrategies:[{strategyType:'FIXTURE_RECIPIENTS'}]});
  // A later automatic/default selection must not change the frozen admission or its key.
  fireEvent.click(screen.getByRole('tab', { name: '发送内容' }));
  fireEvent.change(screen.getByRole('combobox',{name:'MQ 发送目标'}),{target:{value:''}});
  fireEvent.click(screen.getByRole('button',{name:'发送通知'}));
  await waitFor(() => expect(props.onAccepted).toHaveBeenCalledWith('9007199254740993'));
  expect(vi.mocked(sendManualNotification).mock.calls[1][0]).toEqual(first);
  expect(props.onCancel).toHaveBeenCalledOnce();
  expect(await screen.findByText(/已受理，后台发送中/)).toBeInTheDocument();
});
it('preserves multi-channel template composition, recipient channels and string variables', async () => {
  vi.mocked(sendManualNotification).mockResolvedValue({requestId:'100',requestStatus:'DISPATCHING',deliveries:[]});
  render(<ManualNotificationModal {...props} />); await fillDraft();
  fireEvent.click(screen.getByRole('tab',{name:'发送内容'}));
  fireEvent.click(screen.getByRole('button',{name:'新增变量'}));
  fireEvent.change(screen.getByLabelText('通知变量键 1'),{target:{value:'name'}});
  fireEvent.change(screen.getByLabelText('通知变量值 1'),{target:{value:'Notice'}});
  fireEvent.click(screen.getByRole('tab',{name:'模板绑定'}));
  fireEvent.click(screen.getByRole('button',{name:/新增模板绑定/}));
  fireEvent.mouseDown(screen.getAllByRole('combobox',{name:'渠道'})[1]);
  fireEvent.click(await screen.findByText('邮件',{selector:'.ant-select-item-option-content'}));
  fireEvent.change(screen.getAllByRole('combobox',{name:'模板编码'})[1],{target:{value:'notice'}});
  fireEvent.click(screen.getByRole('button',{name:'发送通知'}));
  await waitFor(() => expect(sendManualNotification).toHaveBeenCalledOnce());
  expect(vi.mocked(sendManualNotification).mock.calls[0][0]).toMatchObject({variables:{name:'Notice'},templateBindings:[{channel:'INBOX',templateCode:'notice'},{channel:'EMAIL',templateCode:'notice'}],
    recipientStrategies:[{channels:['INBOX','EMAIL']}]});
});

it('blocks duplicate submission and closing while formal admission is pending', async () => {
  let finish!: (value:{requestId:string;requestStatus:'DISPATCHING';deliveries:[]}) => void;
  vi.mocked(sendManualNotification).mockImplementation(() => new Promise<{requestId:string;requestStatus:'DISPATCHING';deliveries:[]}>(resolve => { finish=resolve; }));
  render(<ManualNotificationModal {...props} />); await fillDraft();
  const submit = screen.getByRole('button',{name:'发送通知'}); fireEvent.click(submit); fireEvent.click(submit);
  await waitFor(() => expect(sendManualNotification).toHaveBeenCalledOnce());
  expect(screen.getByRole('button', { name: /^取\s*消$/ })).toBeDisabled();
  await act(async () => finish({requestId:'99',requestStatus:'DISPATCHING',deliveries:[]}));
});

it('does not offer trigger-field or event-specific recipient strategies for a manual request', async () => {
  render(<ManualNotificationModal {...props} recipientStrategies={[strategy,{...strategy,strategyType:'TRIGGER_FIELD_RECIPIENT',displayName:'Trigger only'},
    {...strategy,strategyType:'EVENT_SPECIFIC',displayName:'Event specific',applicableTriggers:[{kind:'EVENT',code:'fixture.ready',schemaVersion:1}]}]} />);
  expect(await screen.findByRole('dialog',{name:'手动发送'})).toBeInTheDocument();
  fireEvent.click(screen.getByRole('tab',{name:'收件人策略'}));
  fireEvent.mouseDown(screen.getByRole('combobox',{name:'策略类型'}));
  expect(await screen.findByText('Fixture recipients (FIXTURE_RECIPIENTS)')).toBeInTheDocument();
  expect(screen.queryByText(/Trigger only|Event specific/)).not.toBeInTheDocument();
});

it('shows a known failed request with its ID and keeps the frozen draft without resend', async () => {
  vi.mocked(sendManualNotification).mockResolvedValue({requestId:'failed-request-99',requestStatus:'FAILED',deliveries:[]});
  render(<ManualNotificationModal {...props} />); await fillDraft();
  fireEvent.click(screen.getByRole('button',{name:'发送通知'}));
  expect(await screen.findByText(/请求已失败.*failed-request-99/)).toBeInTheDocument();
  expect(screen.queryByText(/后台发送中/)).not.toBeInTheDocument();
  expect(props.onCancel).not.toHaveBeenCalled();
  expect(screen.getByRole('button',{name:'发送通知'})).toBeDisabled();
  fireEvent.click(screen.getByRole('button',{name:'发送通知'}));
  expect(sendManualNotification).toHaveBeenCalledOnce();
});

it.each(['rocket-jobs', null])('composes a registered HTTP callback target while preserving manual routing %j', async mqBindingCode => {
  const fixed: RecipientStrategyDefinition = { ...strategy, strategyType:'FIXED_RECIPIENTS', displayName:'Fixed callback recipients',
    supportedChannels:['HTTP_CALLBACK'],defaultChannels:['HTTP_CALLBACK'],configUiSchema:{editor:'FIXED_RECIPIENTS'},
    defaultConfigPayload:{}};
  vi.mocked(sendManualNotification).mockResolvedValue({requestId:'9007199254740993',requestStatus:'DISPATCHING',deliveries:[{id:'30',requestId:'9007199254740993',channel:'HTTP_CALLBACK',status:'PENDING'}]});
  render(<ManualNotificationModal {...props} recipientStrategies={[fixed]} publishedTemplateOptions={[{label:'Callback template',value:'callback',channels:['HTTP_CALLBACK']}]} />);
  expect(await screen.findByRole('dialog',{name:'手动发送'})).toBeInTheDocument();
  fireEvent.change(screen.getByRole('textbox',{name:'业务类型 bizType'}),{target:{value:'callback-test'}});
  fireEvent.change(screen.getByRole('textbox',{name:'业务 ID bizId'}),{target:{value:'callback-1'}});
  fireEvent.change(screen.getByRole('combobox',{name:'MQ 发送目标'}),{target:{value:mqBindingCode ?? ''}});
  fireEvent.click(screen.getByRole('tab',{name:'模板绑定'}));
  fireEvent.mouseDown(screen.getByRole('combobox',{name:'渠道'}));
  fireEvent.click(await screen.findByText('HTTP 回调',{selector:'.ant-select-item-option-content'}));
  fireEvent.change(screen.getByRole('combobox',{name:'模板编码'}),{target:{value:'callback'}});
  fireEvent.click(screen.getByRole('tab',{name:'收件人策略'}));
  fireEvent.mouseDown(screen.getByRole('combobox',{name:'策略类型'}));
  fireEvent.click(await screen.findByText('Fixed callback recipients (FIXED_RECIPIENTS)'));
  fireEvent.click(await screen.findByRole('button',{name:/新增固定收件人/}));
  fireEvent.mouseDown(screen.getByRole('combobox',{name:'收件人类型'}));
  fireEvent.click(await screen.findByText('HTTP 回调目标',{selector:'.ant-select-item-option-content'}));
  fireEvent.mouseDown(screen.getByRole('combobox',{name:'收件人'}));
  fireEvent.click(await screen.findByText('Callback receiver',{selector:'.ant-select-item-option-content'}));
  fireEvent.click(screen.getByRole('button',{name:'发送通知'}));
  await waitFor(() => expect(sendManualNotification).toHaveBeenCalledOnce());
  expect(vi.mocked(sendManualNotification).mock.calls[0][0]).toMatchObject({mqBindingCode,bizType:'callback-test',bizId:'callback-1',templateBindings:[{channel:'HTTP_CALLBACK',templateCode:'callback'}],
    recipientStrategies:[{strategyType:'FIXED_RECIPIENTS',channels:['HTTP_CALLBACK'],configPayload:{recipients:[{recipientType:'HTTP_CALLBACK_TARGET',recipientId:'40',channels:['HTTP_CALLBACK']}]}}]});
  expect(props.onAccepted).toHaveBeenCalledWith('9007199254740993');
});

it('validates required business references before freezing the draft or contacting admission', async () => {
  const user = userEvent.setup();
  vi.mocked(sendManualNotification).mockResolvedValue({requestId:'corrected-request',requestStatus:'DISPATCHING',deliveries:[]});
  render(<ManualNotificationModal {...props} />); await fillDraft();
  const contentTab = screen.getByRole('tab', { name: '发送内容' });
  await user.click(contentTab);
  await waitFor(() => expect(contentTab).toHaveAttribute('aria-selected', 'true'));
  const bizType = screen.getByRole('textbox', { name: '业务类型 bizType' });
  const bizId = screen.getByRole('textbox', { name: '业务 ID bizId' });
  await user.clear(bizType);
  await user.clear(bizId);
  await user.type(bizId, '   ');
  expect(bizType).toHaveValue('');
  expect(bizId).toHaveValue('   ');
  await user.click(screen.getByRole('button', { name: '发送通知' }));
  // Await the native form validation result and release of the submit lock, not a timer delay.
  await waitFor(() => {
    expect(bizType).toHaveAttribute('aria-invalid', 'true');
    expect(bizId).toHaveAttribute('aria-invalid', 'true');
    expect(bizType).toBeEnabled();
  });
  expect(await screen.findByText('请输入业务类型')).toBeInTheDocument();
  expect(await screen.findByText('请输入业务 ID')).toBeInTheDocument();
  expect(sendManualNotification).not.toHaveBeenCalled();
  expect(bizType).toBeEnabled();
  await user.type(bizType, 'corrected-business');
  await user.clear(bizId);
  await user.type(bizId, 'corrected-1');
  await user.click(screen.getByRole('button', { name: '发送通知' }));
  await waitFor(() => expect(sendManualNotification).toHaveBeenCalledOnce());
  expect(vi.mocked(sendManualNotification).mock.calls[0][0]).toMatchObject({bizType:'corrected-business',bizId:'corrected-1'});
});

it('keeps a definitively rejected first request editable and uses a new key after correction', async () => {
  const uuid = vi.fn().mockReturnValueOnce('draft-key').mockReturnValue('corrected-key');
  vi.stubGlobal('crypto', { randomUUID: uuid });
  vi.mocked(sendManualNotification).mockRejectedValueOnce(new ApiError('validation', '业务引用无效', 400))
    .mockResolvedValue({ requestId: '100', requestStatus: 'DISPATCHING', deliveries: [] });
  render(<ManualNotificationModal {...props} />);
  await fillDraft();
  fireEvent.click(screen.getByRole('button', { name: '发送通知' }));
  expect(await screen.findByText(/业务引用无效.*修改/)).toBeInTheDocument();
  fireEvent.click(screen.getByRole('tab', { name: '发送内容' }));
  const id = screen.getByRole('textbox', { name: '业务 ID bizId' });
  expect(id).toBeEnabled();
  fireEvent.change(id, { target: { value: 'corrected' } });
  fireEvent.click(screen.getByRole('button', { name: '发送通知' }));
  await waitFor(() => expect(sendManualNotification).toHaveBeenCalledTimes(2));
  const calls = vi.mocked(sendManualNotification).mock.calls;
  expect(calls[1][0].bizId).toBe('corrected');
  expect(calls[1][0].idempotencyKey).not.toEqual(calls[0][0].idempotencyKey);
});
