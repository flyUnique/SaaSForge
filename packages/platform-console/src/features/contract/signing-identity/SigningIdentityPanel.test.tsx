import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import dayjs from 'dayjs';
import type { ReactNode } from 'react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { EsignProviderReadiness, EsignProviderSubjectBinding } from '../../../entities/contract/types';
import { usePermission } from '../../permissions/usePermission';
import * as api from '../../../shared/api/contractApi';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { selectableSigningIdentities } from './selectableSigningIdentities';
import { SigningIdentityPanel } from './SigningIdentityPanel';

vi.mock('../../permissions/usePermission', () => ({ usePermission: vi.fn(() => false) }));
vi.mock('../../permissions/PermissionGate', () => ({ PermissionGate: ({ children }: { children: ReactNode }) => children }));

describe('signing identity selection', () => {
  afterEach(() => { cleanup(); vi.useRealTimers(); vi.restoreAllMocks(); vi.mocked(usePermission).mockReturnValue(false); });

  it('retains server paging while checking a binding outside the visible page, and can retry a failed lookup', async () => {
    vi.mocked(usePermission).mockReturnValue(true);
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue(readinessCatalog());
    const history = Array.from({ length: 101 }, (_, index) => ({
      id: String(1000 + index), provider: 'ESIGNBAO' as const, sealProfileId: '41',
      providerSealIdMasked: index === 100 ? 'AB****78' : 'XX****00',
      status: index === 100 ? 'ACTIVE' as const : 'DISABLED' as const, versionNo: '1'
    }));
    const list = vi.spyOn(api, 'listProviderSealBindings').mockImplementation(async ({ pageNo, pageSize }) => ({
      items: history.slice((pageNo - 1) * pageSize, pageNo * pageSize),
      total: history.length, pageNo, pageSize, totalPages: Math.ceil(history.length / pageSize), hasNext: pageNo * pageSize < history.length
    }));
    vi.spyOn(api, 'listProviderSubjectBindings').mockImplementation(async ({ pageNo, pageSize }) => ({
      items: [], total: 0, totalPages: 0, hasNext: false, pageNo, pageSize
    }));
    const check = vi.spyOn(api, 'checkProviderReadiness')
      .mockRejectedValueOnce(new Error('失去连接'))
      .mockResolvedValue({ ready: true, errors: [] });
    const upsert = vi.spyOn(api, 'upsertProviderSealBinding');
    const user = userEvent.setup();
    render(<SigningIdentityPanel />);
    await screen.findByText('甲印章', { selector: 'td' });
    await user.click(screen.getByRole('button', { name: /配置 eSign 绑定/ }));
    const dialog = within(await screen.findByRole('dialog'));
    const retry = await dialog.findByRole('button', { name: '重新检查绑定' });
    expect(dialog.getByRole('button', { name: 'OK' })).toBeDisabled();
    expect(dialog.queryByLabelText('e签宝印章 ID')).not.toBeInTheDocument();
    await user.click(retry);
    expect(await dialog.findByText('当前组合已完成 eSign 绑定')).toBeInTheDocument();
    expect(dialog.getByText('印章已绑定')).toBeInTheDocument();
    expect(dialog.getByRole('button', { name: 'OK' })).toBeDisabled();
    expect(list.mock.calls).toEqual([[{ pageNo: 1, pageSize: 10, provider: 'ESIGNBAO' }]]);
    expect(check).toHaveBeenCalledTimes(2);
    expect(check).toHaveBeenLastCalledWith({
      provider: 'ESIGNBAO', accountSubjectRef: { type: 'CONTRACT_SIGNER_PROFILE', id: '21' },
      organizationSubjectRef: { type: 'CONTRACT_SIGNING_ENTITY', id: '11' },
      sealSubjectRef: { type: 'CONTRACT_SEAL_PROFILE', id: '41' }
    });
    expect(upsert).not.toHaveBeenCalled();
  });

  it('skips already bound subjects when the second write failed, retaining the unfinished fields', async () => {
    const user = userEvent.setup();
    mockBindingLists();
    const errors: EsignProviderReadiness['errors'] = [
      { slot: 'organization', subjectRef: { type: 'CONTRACT_SIGNING_ENTITY', id: '11' }, message: 'missing' },
      { slot: 'account', subjectRef: { type: 'CONTRACT_SIGNER_PROFILE', id: '21' }, message: 'missing' },
      { slot: 'seal', subjectRef: { type: 'CONTRACT_SEAL_PROFILE', id: '41' }, message: 'missing' }
    ];
    const check = vi.spyOn(api, 'checkProviderReadiness')
      .mockResolvedValueOnce({ ready: false, errors })
      .mockResolvedValueOnce({ ready: false, errors: errors.slice(1) });
    const active = { provider: 'ESIGNBAO' as const, status: 'ACTIVE' as const, versionNo: '0' };
    const bind = vi.spyOn(api, 'upsertProviderSubjectBinding')
      .mockResolvedValueOnce({ ...active, id: '51', subjectId: '11', subjectType: 'SIGNING_ENTITY' })
      .mockRejectedValueOnce(new Error('账号保存失败'))
      .mockResolvedValueOnce({ ...active, id: '52', subjectId: '21', subjectType: 'SIGNER_PROFILE' });
    const stamp = vi.spyOn(api, 'upsertProviderSealBinding')
      .mockResolvedValue({ ...active, id: '53', sealProfileId: '41' });
    const { dialog } = await fillBindings(user);
    const ok = dialog.getByRole('button', { name: 'OK' });
    await user.click(ok);
    expect(await dialog.findByText('签署主体已绑定')).toBeVisible();
    expect(dialog.getByText(/账号保存失败/)).toBeVisible();
    expect(dialog.queryByLabelText('e签宝机构 ID')).not.toBeInTheDocument();
    expect(dialog.getByLabelText('e签宝账号 ID')).toHaveValue('account-demo');
    expect(dialog.getByLabelText('e签宝印章 ID')).toHaveValue('seal-demo');
    expect(stamp).not.toHaveBeenCalled();
    await user.click(ok);
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(check).toHaveBeenCalledTimes(2);
    expect(bind.mock.calls.map(([command]) => command.subjectId)).toEqual(['11', '21', '21']);
    expect(stamp).toHaveBeenCalledTimes(1);
    expect(stamp).toHaveBeenCalledWith(expect.objectContaining({ sealProfileId: '41', providerSealId: 'seal-demo' }));
  });

  it('warns about uncertain writes without requesting a binding check when read permission is absent', async () => {
    const user = userEvent.setup();
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue(readinessCatalog());
    const check = vi.spyOn(api, 'checkProviderReadiness');
    const subjects = vi.spyOn(api, 'listProviderSubjectBindings');
    const stamps = vi.spyOn(api, 'listProviderSealBindings');
    const bind = vi.spyOn(api, 'upsertProviderSubjectBinding')
      .mockResolvedValueOnce({ id: '51', provider: 'ESIGNBAO', status: 'ACTIVE', versionNo: '0', subjectId: '11', subjectType: 'SIGNING_ENTITY' })
      .mockRejectedValueOnce(new Error('网络异常'))
      .mockRejectedValueOnce(new Error('未确认'));
    const stamp = vi.spyOn(api, 'upsertProviderSealBinding');
    const { dialog } = await fillBindings(user);
    await user.click(dialog.getByRole('button', { name: 'OK' }));
    expect(await dialog.findByText(/当前账号无法核对绑定/)).toBeVisible();
    expect(dialog.getByText('网络异常')).toBeVisible();
    expect(dialog.getByText('签署主体已绑定')).toBeVisible();
    expect(dialog.getByLabelText('e签宝账号 ID')).toHaveValue('account-demo');
    await user.click(dialog.getByRole('button', { name: 'OK' }));
    expect(await dialog.findByText('未确认')).toBeVisible();
    expect(bind.mock.calls.map(([command]) => command.subjectId)).toEqual(['11', '21', '21']);
    for (const call of [check, subjects, stamps, stamp]) expect(call).not.toHaveBeenCalled();
  });

  it('stops the remaining binding writes when leaving the current view before a receipt arrives', async () => {
    const user = userEvent.setup();
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue(readinessCatalog());
    let finish!: (value: EsignProviderSubjectBinding) => void;
    const bind = vi.spyOn(api, 'upsertProviderSubjectBinding')
      .mockImplementationOnce(() => new Promise<EsignProviderSubjectBinding>(resolve => { finish = resolve; }));
    const stamp = vi.spyOn(api, 'upsertProviderSealBinding');
    const { dialog, unmount } = await fillBindings(user);
    await user.click(dialog.getByRole('button', { name: 'OK' }));
    await waitFor(() => expect(bind).toHaveBeenCalledOnce());
    unmount();
    await act(async () => finish({
      id: '51', provider: 'ESIGNBAO', status: 'ACTIVE', versionNo: '0', subjectId: '11', subjectType: 'SIGNING_ENTITY'
    }));
    expect(bind).toHaveBeenCalledOnce();
    expect(stamp).not.toHaveBeenCalled();
  });

  it('ignores the prior binding check when another seal has already been selected', async () => {
    const user = userEvent.setup();
    mockBindingLists();
    let finish!: (value: EsignProviderReadiness) => void;
    const check = vi.spyOn(api, 'checkProviderReadiness')
      .mockImplementationOnce(() => new Promise<EsignProviderReadiness>(resolve => { finish = resolve; }))
      .mockResolvedValueOnce({ ready: false, errors: [
        { slot: 'seal', subjectRef: { type: 'CONTRACT_SEAL_PROFILE', id: '42' }, message: 'missing' }
      ] });
    render(<SigningIdentityPanel />);
    await user.click(await screen.findByRole('button', { name: /配置 eSign 绑定/ }));
    const dialog = within(await screen.findByRole('dialog'));
    await waitFor(() => expect(check).toHaveBeenCalledTimes(1));
    expect(dialog.getByRole('button', { name: 'OK' })).toBeDisabled();
    await user.click(dialog.getByRole('combobox', { name: '印章' }));
    await user.click(await screen.findByText(/乙印章/, { selector: '.ant-select-item-option-content' }));
    const input = await dialog.findByLabelText('e签宝印章 ID');
    await user.type(input, 'second-seal');
    await act(async () => finish({ ready: true, errors: [] }));
    expect(dialog.getByLabelText('e签宝印章 ID')).toHaveValue('second-seal');
    expect(dialog.getByRole('button', { name: 'OK' })).toBeEnabled();
    expect(check).toHaveBeenCalledTimes(2);
  });

  it('switches to the next signer at the exact expiry and drops the first signer’s pending readiness', async () => {
    const start = Date.parse('2027-01-01T00:00:00Z');
    vi.useFakeTimers({ now: start });
    const catalog = readinessCatalog();
    const boundary = '2027-01-01T00:00:30Z';
    const list = vi.spyOn(api, 'listSigningIdentities').mockResolvedValue({
      ...catalog,
      authorizations: [
        { ...catalog.authorizations[0], effectiveTo: boundary },
        { ...catalog.authorizations[1], effectiveFrom: boundary, effectiveTo: '2027-03-01T00:00:00Z' }
      ]
    });
    let complete!: (result: EsignProviderReadiness) => void;
    const check = vi.spyOn(api, 'checkProviderReadiness').mockImplementation(() =>
      new Promise<EsignProviderReadiness>(resolve => { complete = resolve; })
    );
    await act(async () => { render(<SigningIdentityPanel />); });
    const selected = screen.getByRole('combobox', { name: '签署人授权' }).closest('.ant-select');
    const button = screen.getByRole('button', { name: /检查就绪状态/ });
    await act(async () => { vi.advanceTimersByTime(29999); });
    expect(selected).toHaveTextContent('甲签署人');
    fireEvent.click(button);
    expect(check).toHaveBeenCalledTimes(1);
    await act(async () => { vi.advanceTimersByTime(1); });
    expect(selected).toHaveTextContent('乙签署人');
    await act(async () => { complete({ ready: true, errors: [] }); });
    expect(screen.queryByText('eSign 配置已就绪')).not.toBeInTheDocument();
    expect(button).toBeEnabled();
    await act(async () => { vi.advanceTimersByTime(Date.parse('2027-03-01T00:00:00Z') - Date.now()); });
    expect(button).toBeDisabled();
    expect(list).toHaveBeenCalledTimes(1);
  });

  it.each(['success', 'failure'])('ignores an old readiness %s after the signing authorization changes', async outcome => {
    const user = userEvent.setup();
    let loadCatalog!: (value: Awaited<ReturnType<typeof api.listSigningIdentities>>) => void;
    vi.spyOn(api, 'listSigningIdentities').mockReturnValue(new Promise(complete => { loadCatalog = complete; }));
    let resolve!: (value: EsignProviderReadiness) => void;
    let reject!: (reason: Error) => void;
    const check = vi.spyOn(api, 'checkProviderReadiness').mockImplementationOnce(() => new Promise<EsignProviderReadiness>((yes, no) => { resolve = yes; reject = no; }));
    render(<SigningIdentityPanel />);
    await act(async () => { loadCatalog(readinessCatalog()); });
    const authorization = screen.getByRole('combobox', { name: '签署人授权' });
    expect(authorization.closest('.ant-select')).toHaveTextContent('甲签署人');
    await user.click(screen.getByRole('button', { name: /检查就绪状态/ }));
    await waitFor(() => expect(check).toHaveBeenCalledTimes(1));
    await user.click(authorization);
    await user.click(await screen.findByText(/乙签署人/, { selector: '.ant-select-item-option-content' }));
    expect(authorization.closest('.ant-select')).toHaveTextContent('乙签署人');
    await act(async () => {
      if (outcome === 'success') resolve({ ready: true, errors: [] });
      else reject(new Error('旧授权检查失败'));
    });
    expect(screen.queryByText('eSign 配置已就绪')).not.toBeInTheDocument();
    expect(screen.queryByText('旧授权检查失败')).not.toBeInTheDocument();
  });

  it('offers authorizations only from their start through the instant before their expiry', () => {
    const catalog = readinessCatalog();
    const at = Date.parse('2026-01-10T00:00:00Z');
    const list = selectableSigningIdentities({
      ...catalog,
      authorizations: [
        { ...catalog.authorizations[0], effectiveFrom: '2026-01-10T08:00:00+08:00' },
        { ...catalog.authorizations[1], effectiveTo: '2026-01-10T00:00:00Z' }
      ]
    }, at);
    expect(list.authorizations.map((item) => item.id)).toEqual([catalog.authorizations[0].id]);
    const disabled = selectableSigningIdentities({ ...catalog, entities: [] }, at);
    expect(disabled.authorizations).toEqual([]);
    expect(disabled.seals).toEqual([]);
  });

  it('retains the submitted values and the specific authorization error in the dialog', async () => {
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue(readinessCatalog());
    vi.spyOn(api, 'createSigningAuthorization').mockRejectedValue(new Error('该授权有效期重叠'));
    const user = userEvent.setup();
    render(<SigningIdentityPanel />);
    await screen.findByText('甲印章', { selector: 'td' });
    await user.click(screen.getByRole('button', { name: /新增授权/ }));
    const dialog = within(await screen.findByRole('dialog'));
    await user.click(dialog.getByRole('button', { name: 'OK' }));
    expect(await dialog.findByText('该授权有效期重叠')).toBeInTheDocument();
    expect(dialog.getByRole('combobox', { name: /签署人档案/ }).closest('.ant-select')).toHaveTextContent('甲签署人');
  });

  it('keeps orphan grants manageable without using them for readiness or bindings', async () => {
    const catalog = readinessCatalog();
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue({ ...catalog, signers: [] });
    const user = userEvent.setup();
    render(<SigningIdentityPanel />);
    await screen.findByText('甲印章', { selector: 'td' });
    expect(screen.getByRole('combobox', { name: '签署人授权' })).toBeDisabled();
    expect(screen.getByRole('button', { name: /检查就绪状态/ })).toBeDisabled();
    expect(screen.getAllByRole('button', { name: /停用签署授权/ })).toHaveLength(2);
    await user.click(screen.getByRole('button', { name: /配置 eSign 绑定/ }));
    const setup = within(await screen.findByRole('dialog'));
    expect(setup.getByRole('combobox', { name: '签署人' })).toBeDisabled();
    expect(setup.getByRole('button', { name: 'OK' })).toBeDisabled();
    await waitFor(() => expect(setup.getByText(/请先新增签署人/)).toBeVisible());
    expect(screen.getByRole('dialog')).not.toHaveTextContent('21');
  });

  it('clears a completed readiness result when a different seal is selected', async () => {
    const user = userEvent.setup();
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue(readinessCatalog());
    vi.spyOn(api, 'checkProviderReadiness').mockResolvedValue({ ready: true, errors: [] });
    render(<SigningIdentityPanel />);
    await waitFor(() => expect(screen.getByRole('combobox', { name: '印章' }).closest('.ant-select')).toHaveTextContent('甲印章'));
    await user.click(screen.getByRole('button', { name: /检查就绪状态/ }));
    await screen.findByText('eSign 配置已就绪');
    await user.click(screen.getByRole('combobox', { name: '印章' }));
    await user.click(await screen.findByText('乙印章', { selector: '.ant-select-item-option-content' }));
    expect(screen.queryByText('eSign 配置已就绪')).not.toBeInTheDocument();
  });

  it('backfills existing ISO dates in browser time and selects and clears the authorization period', async () => {
    const user = userEvent.setup();
    const authorization = authorizationFixture();
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue({ entities: [], signers: [], authorizations: [authorization], seals: [] });
    const update = vi.spyOn(api, 'updateSigningAuthorization').mockResolvedValue(authorization);
    render(<SigningIdentityPanel />);
    await user.click(await screen.findByRole('button', { name: /编\s*辑/ }));
    const dialog = within(screen.getByRole('dialog'));
    const from = dialog.getByRole('textbox', { name: '生效时间' });
    const to = dialog.getByRole('textbox', { name: '失效时间' });
    expect(from).toHaveValue(dayjs(authorization.effectiveFrom).format('YYYY-MM-DD HH:mm:ss'));
    expect(to).toHaveValue(dayjs(authorization.effectiveTo).format('YYYY-MM-DD HH:mm:ss'));
    await user.click(from);
    await user.click(await screen.findByTitle('2026-10-03'));
    await user.click(document.querySelector('.ant-picker-dropdown:not(.ant-picker-dropdown-hidden) .ant-picker-ok button')!);
    const displayed = (from as HTMLInputElement).value;
    await user.click(to.closest('.ant-picker')!.querySelector('.ant-picker-clear')!);
    await user.click(dialog.getByRole('button', { name: 'OK' }));
    await waitFor(() => expect(update).toHaveBeenCalledWith(expect.objectContaining({ id: '9007199254740993', versionNo: '7', effectiveFrom: dayjs(displayed).toISOString(), effectiveTo: undefined })));
  });

  it('preserves distinct instants within a millisecond across offsets after focus and blur', async () => {
    const user = userEvent.setup();
    const authorization = {
      ...authorizationFixture(),
      effectiveFrom: '2026-10-02T01:02:03.123999992Z',
      effectiveTo: '2026-10-02T09:02:03.123999993+08:00'
    };
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue({ entities: [], signers: [], authorizations: [authorization], seals: [] });
    const update = vi.spyOn(api, 'updateSigningAuthorization').mockResolvedValue(authorization);
    render(<SigningIdentityPanel />);
    await user.click(await screen.findByRole('button', { name: /编\s*辑/ }));
    const dialog = within(screen.getByRole('dialog'));
    await user.click(dialog.getByRole('textbox', { name: '生效时间' }));
    await user.tab();
    await user.click(dialog.getByRole('button', { name: 'OK' }));
    await waitFor(() => expect(update).toHaveBeenCalledWith(expect.objectContaining({ effectiveFrom: authorization.effectiveFrom, effectiveTo: authorization.effectiveTo })));
  });

  it.each(['invalid-draft', '2026-02-31 09:00:00', '2026-10-02 25:61:61'])('retains invalid date text without normalizing it: %s', async raw => {
    const user = userEvent.setup();
    const authorization = authorizationFixture();
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue({ entities: [], signers: [], authorizations: [authorization], seals: [] });
    const update = vi.spyOn(api, 'updateSigningAuthorization').mockResolvedValue(authorization);
    render(<SigningIdentityPanel />);
    await user.click(await screen.findByRole('button', { name: /编\s*辑/ }));
    const dialog = within(screen.getByRole('dialog'));
    await user.clear(dialog.getByRole('textbox', { name: '生效时间' }));
    await user.type(dialog.getByRole('textbox', { name: '生效时间' }), raw);
    await user.tab();
    expect(dialog.getByText(`未完成输入：${raw}`)).toBeInTheDocument();
    await user.click(dialog.getByRole('button', { name: 'OK' }));
    expect(await dialog.findByText('请输入有效日期时间')).toBeInTheDocument();
    expect(update).not.toHaveBeenCalled();
    await user.click(dialog.getByRole('button', { name: '清除生效时间' }));
    await user.click(dialog.getByRole('button', { name: 'OK' }));
    await waitFor(() => expect(update).toHaveBeenCalledWith(expect.objectContaining({ effectiveFrom: undefined, effectiveTo: authorization.effectiveTo })));
  });

  it('searches a reference label and selects a large string ID from the keyboard', async () => {
    const user = userEvent.setup();
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue({
      entities: [
        { id: '9007199254740992', entityCode: 'first', entityName: '甲方主体', status: 'ACTIVE', versionNo: '1' },
        { id: '9007199254740993', entityCode: 'second', entityName: '乙方主体', status: 'ACTIVE', versionNo: '1' }
      ], signers: [], authorizations: [], seals: [
        { id: '9007199254741001', signingEntityId: '9007199254740992', sealCode: 'a', sealName: '甲方印章', status: 'ACTIVE', versionNo: '1' },
        { id: '9007199254741002', signingEntityId: '9007199254740993', sealCode: 'b', sealName: '乙方印章', status: 'ACTIVE', versionNo: '1' }
      ]
    });
    render(<SigningIdentityPanel />);
    const selector = screen.getByRole('combobox', { name: '签署主体' });
    await waitFor(() => expect(selector).toBeEnabled());
    await user.click(selector);
    await user.type(selector, '乙方');
    expect(await screen.findByText('乙方主体', { selector: '.ant-select-item-option-content' })).toBeInTheDocument();
    expect(screen.queryByText('甲方主体', { selector: '.ant-select-item-option-content' })).not.toBeInTheDocument();
    fireEvent.keyDown(selector, { key: 'ArrowDown', keyCode: 40, which: 40 });
    fireEvent.keyDown(selector, { key: 'Enter', keyCode: 13, which: 13 });
    expect(selector.closest('.ant-select')).toHaveTextContent('乙方主体');
    await waitFor(() => expect(screen.getByRole('combobox', { name: '印章' }).closest('.ant-select')).toHaveTextContent('乙方印章'));
  });

  it('shows a placeholder when the catalog only contains disabled entities', async () => {
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue({
      entities: [{ id: '9007199254740993', entityCode: 'closed', entityName: '已停用主体', status: 'DISABLED', versionNo: '1' }], signers: [], authorizations: [], seals: []
    });
    render(<SigningIdentityPanel />);
    await screen.findByText('已停用主体');
    await waitFor(() => expect(screen.getByRole('combobox', { name: '签署主体' }).closest('.ant-select')).toHaveTextContent('暂无启用的签署主体'));
    expect(screen.getByRole('combobox', { name: '签署主体' })).toBeDisabled();
  });

  it('gives empty signing references visible placeholders, stable width and disabled comboboxes', async () => {
    vi.spyOn(api, 'listSigningIdentities').mockResolvedValue({ entities: [], signers: [], authorizations: [], seals: [] });
    render(<SigningIdentityPanel />);
    await waitFor(() => expect(screen.getByRole('combobox', { name: '签署主体' })).toBeDisabled());
    for (const label of ['签署主体', '签署人授权', '印章']) {
      const input = screen.getByRole('combobox', { name: label });
      expect(input).toBeDisabled();
      expect(input.closest('.ant-select')).toHaveStyle({ width: '220px', maxWidth: '100%' });
    }
    expect(await screen.findByText('暂无启用的签署主体')).toBeInTheDocument();
    expect(screen.getAllByText('请先选择签署主体')).toHaveLength(2);
  });
});

function authorizationFixture() {
  return { id: '9007199254740993', signingEntityId: '9007199254740994', signerProfileId: '9007199254740995', capacity: 'OPERATOR' as const, authorizationStatus: 'ACTIVE' as const, effectiveFrom: '2026-10-02T01:02:03Z', effectiveTo: '2026-10-12T04:05:06Z', versionNo: '7' };
}

async function fillBindings(user: ReturnType<typeof userEvent.setup>) {
  const { unmount } = render(<SigningIdentityPanel />);
  await user.click(await screen.findByRole('button', { name: /配置 eSign 绑定/ }));
  const dialog = within(await screen.findByRole('dialog'));
  await user.type(await dialog.findByLabelText('e签宝机构 ID'), 'org-demo');
  await user.type(dialog.getByLabelText('e签宝账号 ID'), 'account-demo');
  await user.type(dialog.getByLabelText('e签宝印章 ID'), 'seal-demo');
  return { dialog, unmount };
}

function mockBindingLists() {
  vi.mocked(usePermission).mockReturnValue(true);
  vi.spyOn(api, 'listSigningIdentities').mockResolvedValue(readinessCatalog());
  const empty = { items: [], pageNo: 1, pageSize: 10, total: 0, totalPages: 0, hasNext: false };
  vi.spyOn(api, 'listProviderSubjectBindings').mockResolvedValue(empty);
  vi.spyOn(api, 'listProviderSealBindings').mockResolvedValue(empty);
}

function readinessCatalog() {
  return {
    entities: [{ id: '11', entityCode: 'org', entityName: '签署主体', status: 'ACTIVE' as const, versionNo: '1' }],
    signers: [
      { id: '21', signerCode: 'a', signerName: '甲签署人', status: 'ACTIVE' as const, versionNo: '1' },
      { id: '22', signerCode: 'b', signerName: '乙签署人', status: 'ACTIVE' as const, versionNo: '1' }
    ],
    authorizations: ['21', '22'].map((signerProfileId, index) => ({ id: String(31 + index), signingEntityId: '11', signerProfileId, capacity: 'OPERATOR' as const, authorizationStatus: 'ACTIVE' as const, versionNo: '1' })),
    seals: [
      { id: '41', signingEntityId: '11', sealCode: 'a', sealName: '甲印章', status: 'ACTIVE' as const, versionNo: '1' },
      { id: '42', signingEntityId: '11', sealCode: 'b', sealName: '乙印章', status: 'ACTIVE' as const, versionNo: '1' }
    ]
  };
}
