import { openSelectOptions, selectOption } from './testSelect';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import { ImChannelWorkbench } from './ImChannelWorkbench';
import { ImBindingWorkbench } from './ImBindingWorkbench';
vi.mock('../credentials/CredentialSelect', () => ({
  CredentialSelect: ({ label, value, onChange, disabled }: {
    label: string; value?: string; onChange?: (value?: string) => void; disabled?: boolean;
  }) => <select aria-label={label} value={value ?? ''} disabled={disabled} onChange={event => onChange?.(event.target.value)}>
    <option value="">未选择</option><option value="51">入站凭据</option><option value="52">出站凭据</option>
  </select>
}));
const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { headers: { 'Content-Type': 'application/json' } });
afterEach(() => { vi.unstubAllGlobals(); });
it('uses actual alias cursor to select a later route and creates its immutable route', async () => {
  replaceAuthSession({ accessToken: 'channels', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const paths: string[] = []; const bodies: unknown[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    paths.push(input);
    if (input.includes('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (input.includes('/routes?after=0')) return json([{ ...fixtures.route, aliasId: '9007199254740993', definitionName: 'First' }]);
    if (input.includes('/routes?after=9007199254740993')) return json([{ ...fixtures.route, aliasId: '9007199254740994', definitionId: '9007199254740995', definitionName: 'Later', alias: 'review' }]);
    if (init?.method === 'POST') { bodies.push(JSON.parse(String(init.body))); return json(fixtures.channel); }
    return json([]);
  }));
  render(<ImChannelWorkbench userId="31" />);
  fireEvent.click(await screen.findByRole('button', { name: '新增渠道' }));
  await openSelectOptions('Agent 路由', /First/); fireEvent.click(screen.getByRole('button', { name: '加载更多路由' }));
  await openSelectOptions('Agent 路由', /Later/); await selectOption('Agent 路由', /Later/);
  fireEvent.click(screen.getByRole('button', { name: '创建渠道' }));
  await waitFor(() => expect(bodies).toHaveLength(1)); expect(bodies[0]).toMatchObject({ definitionId: '9007199254740995', alias: 'review', type: 'NATIVE', destination: null, ingressCredentialId: null, outboundCredentialId: null });
});
it('binding-only user can select safe signed channels and activate only own pending binding', async () => {
  replaceAuthSession({ accessToken: 'bindings', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const paths: string[] = []; const writes: unknown[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    paths.push(input);
    if (input.includes('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: false, canManageBindings: true, canRead: false, canSend: false });
    if (input.includes('/binding-channels')) return json([{ id: '9007199254740993', name: 'External help' }]);
    if (input.endsWith('/activate')) return json({ ...fixtures.binding, principalId: '31', status: 'ACTIVE' });
    if (input.endsWith('/self')) { writes.push(JSON.parse(String(init?.body))); return json({ ...fixtures.binding, principalId: '31', status: 'ACTIVE' }); }
    return json([{ ...fixtures.binding, principalId: '31', status: 'PENDING' }]);
  }));
  render(<ImBindingWorkbench userId="31" />);
  fireEvent.click(await screen.findByRole('button', { name: '激活我的绑定' }));
  fireEvent.click(screen.getByRole('button', { name: '自助绑定外部身份' }));
  await openSelectOptions('签名渠道', /External help/);
  await selectOption('签名渠道', /External help/);
  fireEvent.change(screen.getByRole('textbox', { name: '外部身份' }), { target: { value: 'external-account' } });
  fireEvent.change(screen.getByLabelText('绑定证明'), { target: { value: 'issuer-proof' } });
  fireEvent.click(screen.getByRole('button', { name: '验证并绑定' }));
  await waitFor(() => expect(writes).toHaveLength(1)); expect(writes[0]).toEqual({ externalSubject: 'external-account', proof: 'issuer-proof' });
  expect(paths.some((p) => /\/users|\/routes|\/channels\?|\/conversations/.test(p))).toBe(false);
});
it('member candidate selector reaches a later real principal without borrowing the channel directory', async () => {
  const { ImMemberControls } = await import('./ImMemberControls'); replaceAuthSession({ accessToken: 'members', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  const bodies: unknown[] = []; const paths: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    paths.push(input);
    if (init?.method === 'POST') { bodies.push(JSON.parse(String(init.body))); return json(null); }
    if (input.includes('after=0')) return json(Array.from({ length: 20 }, (_, i) => ({ id: (9007199254740993n + BigInt(i)).toString(), displayName: `Candidate ${i}` })));
    return json([{ id: '9007199254741013', displayName: 'Candidate 21' }]);
  }));
  render(<ImMemberControls id="21" members={[]} onChanged={() => {}} />); expect(paths).toEqual([]);
  fireEvent.click(screen.getByRole('button', { name: '管理会话成员' })); await openSelectOptions('候选成员', /Candidate 19/);
  fireEvent.click(screen.getByRole('button', { name: '加载更多候选成员' })); await openSelectOptions('候选成员', /Candidate 21/);
  await selectOption('候选成员', /Candidate 21/);
  fireEvent.click(screen.getByRole('button', { name: '绑定成员' })); await waitFor(() => expect(bodies).toHaveLength(1));
  expect(bodies[0]).toEqual({ principalId: '9007199254741013', active: true, handler: false });
  expect(paths.some((path) => path.includes('member-candidates?after=9007199254741012'))).toBe(true);
  expect(paths.some((path) => path.includes('/im/users'))).toBe(false);
});
it('channel manager proposes to a later target but never activates another user binding', async () => {
  const { ImChannelBindings } = await import('./ImChannelBindings'); replaceAuthSession({ accessToken: 'proposal', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const paths: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    paths.push(input);
    if (input.includes('/users?after=0')) return json(Array.from({ length: 20 }, (_, i) => ({ id: (9007199254740993n + BigInt(i)).toString(), displayName: `User ${i}` })));
    if (input.includes('/users?')) return json([{ id: '9007199254741013', displayName: 'Target 21' }]);
    if (init?.method === 'POST') { expect(JSON.parse(String(init.body))).toEqual({ targetId: '9007199254741013', externalSubject: 'proposal-subject' }); return json({ ...fixtures.binding, principalId: '9007199254741013', status: 'PENDING' }); }
    return json([]);
  }));
  render(<ImChannelBindings channelId="21" canReadBindings />); fireEvent.click(screen.getByRole('button', { name: '管理渠道身份' }));
  await openSelectOptions('目标用户', /User 19/); fireEvent.click(screen.getByRole('button', { name: '加载更多目标用户' }));
  await openSelectOptions('目标用户', /Target 21/); await selectOption('目标用户', /Target 21/);
  fireEvent.change(screen.getByRole('textbox', { name: '提议的外部身份' }), { target: { value: 'proposal-subject' } });
  fireEvent.click(screen.getByRole('button', { name: '提议绑定' })); await screen.findByText(/等待目标本人激活/);
  expect(paths.some((path) => path.endsWith('/activate'))).toBe(false); expect(screen.queryByRole('button', { name: /激活我的绑定/ })).toBeNull();
});
it('rechecks a later signed channel on reopen and does not substitute its next neighbour', async () => {
  let available = true;
  replaceAuthSession({ accessToken: 'binding-pages', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const paths: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string) => {
    paths.push(input);
    if (input.includes('/availability')) return json({ ...fixtures.availability, enabled: true, canManageBindings: true, canManageChannels: false, canRead: false, canSend: false });
    if (input.includes('/binding-channels?after=0')) return json(Array.from({ length: 20 }, (_, i) => ({ id: (9007199254740993n + BigInt(i)).toString(), name: `Signed ${i}` })));
    if (input.includes('/binding-channels?')) return json(available
      ? [{ id: '9007199254741013', name: 'Later signed channel' }]
      : [{ id: '9007199254741014', name: 'Next channel' }]);
    return json([]);
  }));
  render(<ImBindingWorkbench userId="31" />); fireEvent.click(await screen.findByRole('button', { name: '自助绑定外部身份' }));
  await openSelectOptions('签名渠道', /Signed 19/); fireEvent.click(screen.getByRole('button', { name: '加载更多签名渠道' }));
  await selectOption('签名渠道', /Later signed channel/);
  expect(paths.some((p) => p.includes('/binding-channels?after=9007199254741012&limit=20'))).toBe(true);
  const reopen = () => {
    fireEvent.click(screen.getByRole('button', { name: '关闭自助绑定' }));
    fireEvent.click(screen.getByRole('button', { name: '自助绑定外部身份' }));
  };
  const lookup = '/binding-channels?after=9007199254741012&limit=1';
  fireEvent.change(screen.getByLabelText('外部身份'), { target: { value: 'draft' } });
  reopen();
  await screen.findByTitle('Later signed channel · 741013');
  expect(paths.some(path => path.endsWith(lookup))).toBe(true);
  fireEvent.change(screen.getByLabelText('绑定证明'), { target: { value: 'local-only' } });
  expect(screen.getByRole('button', { name: '验证并绑定' })).toBeEnabled();
  available = false;
  reopen();
  await waitFor(() => expect(paths.filter(path => path.endsWith(lookup))).toHaveLength(2));
  await waitFor(() => expect(screen.getByRole('combobox', { name: '签名渠道' })).toBeEnabled());
  expect(screen.getByLabelText('外部身份')).toHaveValue('draft');
  expect(screen.getByLabelText('绑定证明')).toHaveValue('');
  expect(screen.queryByTitle('Later signed channel · 741013')).toBeNull();
  fireEvent.change(screen.getByLabelText('绑定证明'), { target: { value: 'new-local-only' } });
  expect(screen.getByRole('button', { name: '验证并绑定' })).toBeDisabled();
});
it('retains a channel creation of unknown outcome through reload and a forbidden reconciliation read', async () => {
  replaceAuthSession({ accessToken: 'unknown-channel', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); let denied = false; let writes = 0;
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    if (input.includes('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (input.includes('/routes')) return json([fixtures.route]);
    if (init?.method === 'POST') { writes++; throw new TypeError('lost'); }
    if (denied) return new Response(JSON.stringify({ success: false, code: 'IM_PERMISSION_DENIED', message: 'access withdrawn' }), { status: 403 });
    return json([]);
  }));
  const first = render(<ImChannelWorkbench userId="31" />); fireEvent.click(await screen.findByRole('button', { name: '新增渠道' }));
  await openSelectOptions('Agent 路由', /发布/); await selectOption('Agent 路由', /发布/);
  fireEvent.click(screen.getByRole('button', { name: '创建渠道' })); await screen.findByText(/创建结果未确认/); first.unmount(); denied = true;
  render(<ImChannelWorkbench userId="31" />); await screen.findByText(/创建结果未确认/); await screen.findByText(/access withdrawn/);
  expect(screen.getByRole('button', { name: '新增渠道' }).hasAttribute('disabled')).toBe(true); expect(writes).toBe(1);
});
it('retains unknown self-binding correlation across reload without storing the signature proof', async () => {
  replaceAuthSession({ accessToken: 'unknown-self', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); let writes = 0; let denied = false;
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    if (input.includes('/availability')) return json({ ...fixtures.availability, enabled: true, canManageBindings: true, canManageChannels: false });
    if (input.includes('/binding-channels')) return json([{ id: '21', name: 'Signed choice' }]);
    if (init?.method === 'POST') { writes++; throw new TypeError('lost'); }
    if (denied) return new Response(JSON.stringify({ success: false, code: 'IM_PERMISSION_DENIED', message: 'binding read denied' }), { status: 403 }); return json([]);
  }));
  const first = render(<ImBindingWorkbench userId="31" />); fireEvent.click(await screen.findByRole('button', { name: '自助绑定外部身份' }));
  await openSelectOptions('签名渠道', /Signed choice/); await selectOption('签名渠道', /Signed choice/);
  fireEvent.change(screen.getByRole('textbox', { name: '外部身份' }), { target: { value: 'kept-subject' } }); fireEvent.change(screen.getByLabelText('绑定证明'), { target: { value: 'do-not-store-proof' } });
  fireEvent.click(screen.getByRole('button', { name: '验证并绑定' })); await screen.findByText(/绑定请求结果未确认/);
  const stored = Array.from({ length: sessionStorage.length }, (_, index) => sessionStorage.getItem(sessionStorage.key(index)!)).join('');
  expect(stored).toContain('kept-subject'); expect(stored).not.toContain('do-not-store-proof'); first.unmount(); denied = true;
  render(<ImBindingWorkbench userId="31" />); await screen.findByText(/binding read denied/); fireEvent.click(screen.getByRole('button', { name: '自助绑定外部身份' }));
  await screen.findByText(/绑定请求结果未确认/); expect(screen.getByRole('button', { name: '验证并绑定' }).hasAttribute('disabled')).toBe(true); expect(writes).toBe(1);
});
it('preserves unknown channel-only proposal despite having no binding-list authority', async () => {
  const { ImChannelBindings } = await import('./ImChannelBindings'); replaceAuthSession({ accessToken: 'unknown-proposal', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); let writes = 0;
  vi.stubGlobal('fetch', vi.fn(async (_input: string, init?: RequestInit) => { if (init?.method === 'POST') { writes++; throw new TypeError('lost'); } return json([{ id: '31', displayName: 'Target' }]); }));
  const first = render(<ImChannelBindings channelId="21" canReadBindings={false} />); fireEvent.click(screen.getByRole('button', { name: '管理渠道身份' }));
  await openSelectOptions('目标用户', /Target/); await selectOption('目标用户', /Target/);
  fireEvent.change(screen.getByRole('textbox', { name: '提议的外部身份' }), { target: { value: 'kept-proposal' } }); fireEvent.click(screen.getByRole('button', { name: '提议绑定' }));
  await screen.findByText(/当前权限不能读取绑定列表/); first.unmount();
  render(<ImChannelBindings channelId="21" canReadBindings={false} />); fireEvent.click(screen.getByRole('button', { name: '管理渠道身份' }));
  await screen.findByText(/当前权限不能读取绑定列表/); expect(screen.getByRole('button', { name: '提议绑定' }).hasAttribute('disabled')).toBe(true); expect(writes).toBe(1);
});

it('reloads routes from the beginning after an administrator publishes the missing alias', async () => {
  replaceAuthSession({ accessToken: 'route-refresh', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); let published = false; const paths: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string) => {
    paths.push(input);
    if (input.includes('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (input.includes('/routes?')) return json(published ? [fixtures.route] : []);
    return json([]);
  }));
  render(<ImChannelWorkbench userId="31" canManageAgents />);
  fireEvent.click(await screen.findByRole('button', { name: '新增渠道' }));
  expect(await screen.findByRole('link', { name: '配置并发布 Agent' })).toHaveAttribute('href', '/platform/agents');
  published = true;
  fireEvent.click(screen.getByRole('button', { name: '刷新发布路由' }));
  expect(await openSelectOptions('Agent 路由', /发布/)).toBeTruthy();
  expect(paths.filter(path => path.includes('/routes?after=0&limit=20'))).toHaveLength(2);
});

it('removes signing selections and masks saved references when access narrows mid-edit', async () => {
  replaceAuthSession({ accessToken: 'channel-test', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh',
    refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9111' });
  const signed = { ...fixtures.channel, type: 'SIGNED_HTTP', definitionId: fixtures.route.definitionId,
    alias: fixtures.route.alias, destination: 'https://hook.example.test/v1', receiverDedupe: false,
    ingressConfigured: true, outboundConfigured: true, ingressCredentialId: '901', outboundCredentialId: '902' };
  const writes: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    if (input.includes('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (input.includes('/routes')) return json([fixtures.route]);
    if (init?.method === 'POST') writes.push(input);
    return json(input.includes('/im/channels?') ? [signed] : []);
  }));
  const view = render(<ImChannelWorkbench userId="31" canBindCredentials />);
  await screen.findByText('901');
  fireEvent.click(await screen.findByRole('button', { name: '新增渠道' }));
  await selectOption('渠道类型', /签名 HTTP/);
  await selectOption('Agent 路由', /发布/);
  fireEvent.change(screen.getByRole('textbox', { name: '投递地址' }), { target: { value: signed.destination } });
  const select = (name: string) => screen.getByRole('combobox', { name });
  fireEvent.change(select('入站验签凭据'), { target: { value: '51' } });
  fireEvent.change(select('出站签名凭据'), { target: { value: '52' } });
  expect(screen.getByRole('button', { name: '创建渠道' })).toBeEnabled();
  view.rerender(<ImChannelWorkbench userId="31" canReadCredentials />);
  expect(screen.getByText('901')).toBeInTheDocument();
  expect(select('入站验签凭据')).toHaveValue('');
  expect(select('出站签名凭据')).toHaveValue('');
  view.rerender(<ImChannelWorkbench userId="31" />);
  expect(screen.queryByText(/^901$|^902$/)).not.toBeInTheDocument();
  expect(screen.getAllByText('已配置')).toHaveLength(2);
  view.rerender(<ImChannelWorkbench userId="31" canBindCredentials />);
  expect(screen.getByRole('textbox', { name: '投递地址' })).toHaveValue(signed.destination);
  expect(screen.getByRole('button', { name: '创建渠道' })).toBeDisabled();
  expect(writes).toHaveLength(0);
});

it('reconciles an unknown signed channel creation only when both visible credential identities match', async () => {
  replaceAuthSession({ accessToken: 'unknown-signed-channel', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9015' });
  const signed = { ...fixtures.channel, type: 'SIGNED_HTTP', definitionId: fixtures.route.definitionId,
    alias: fixtures.route.alias, destination: 'https://receiver.test/im', receiverDedupe: false,
    ingressConfigured: true, outboundConfigured: true, ingressCredentialId: '51', outboundCredentialId: '52' };
  let rows: unknown[] = [];
  const writes: unknown[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    if (input.includes('/availability')) return json({ ...fixtures.availability, enabled: true, canManageChannels: true });
    if (input.includes('/routes')) return json([fixtures.route]);
    if (init?.method === 'POST') { writes.push(JSON.parse(String(init.body))); throw new TypeError('lost'); }
    return json(rows);
  }));
  const first = render(<ImChannelWorkbench userId="31" canBindCredentials />);
  fireEvent.click(await screen.findByRole('button', { name: '新增渠道' }));
  await selectOption('渠道类型', /签名 HTTP/);
  await selectOption('Agent 路由', /发布/);
  fireEvent.change(screen.getByRole('textbox', { name: '投递地址' }), { target: { value: signed.destination } });
  fireEvent.change(screen.getByRole('combobox', { name: '入站验签凭据' }), { target: { value: '51' } });
  fireEvent.change(screen.getByRole('combobox', { name: '出站签名凭据' }), { target: { value: '52' } });
  fireEvent.click(screen.getByRole('button', { name: '创建渠道' }));
  await screen.findByText(/创建结果未确认/);
  expect(writes).toEqual([{ type: 'SIGNED_HTTP', definitionId: signed.definitionId, alias: signed.alias,
    destination: signed.destination, receiverDedupe: false, ingressCredentialId: '51', outboundCredentialId: '52' }]);
  first.unmount();
  rows = [{ ...signed, outboundCredentialId: null }, { ...signed, id: '23', outboundCredentialId: '53' }];
  render(<ImChannelWorkbench userId="31" canBindCredentials />);
  await screen.findAllByText(signed.destination);
  expect(screen.queryByRole('button', { name: '使用匹配的已有渠道' })).toBeNull();
  rows = [signed];
  fireEvent.click(screen.getByRole('button', { name: '刷新渠道' }));
  fireEvent.click(await screen.findByRole('button', { name: '使用匹配的已有渠道' }));
  expect(screen.queryByText(/创建结果未确认/)).toBeNull();
  expect(writes).toHaveLength(1);
});

it.each([
  [ImChannelWorkbench, '暂无渠道', '加载更多管理渠道'],
  [ImBindingWorkbench, '暂无我的绑定', '加载更多我的绑定']
] as const)('retries the permission check before requesting the first page in %s', async (Workbench, empty, more) => {
  replaceAuthSession({ accessToken: 'channels', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  const paths: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (path: string) => {
    paths.push(path);
    if (paths.length === 1) throw new Error('权限暂不可用');
    if (path.includes('/availability')) {
      return json({ ...fixtures.availability, enabled: true, canManageChannels: true, canManageBindings: true });
    }
    return json([]);
  }));
  render(<Workbench userId="31" />);
  const retry = await screen.findByRole('button', { name: '重新读取权限' });
  expect(paths).toHaveLength(1);
  expect(screen.queryByText(empty)).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: more })).not.toBeInTheDocument();
  fireEvent.click(retry);
  await screen.findByText(empty);
  expect(paths.filter(path => path.includes('/availability'))).toHaveLength(2);
  expect(screen.queryByRole('button', { name: '重新读取权限' })).not.toBeInTheDocument();
});
