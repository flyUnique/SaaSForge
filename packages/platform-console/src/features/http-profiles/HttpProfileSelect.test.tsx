import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { HttpProfileSelect } from './HttpProfileSelect';
const state = vi.hoisted(() => ({ allowed: true, all: true, switching: false, session: 'a', list: vi.fn(), get: vi.fn() }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({
  sessionVersion: state.session, isSwitchingTenant: state.switching, rolesSet: new Set(),
  me: { app: { appId: '1' }, tenant: { tenantId: '2' }, principal: { principalId: '3' },
    dataScopes: [{ resourceCode: 'http-client:profile', scopeType: state.all ? 'ALL' : 'SELF' }] }
}) }));
vi.mock('../permissions/usePermission', () => ({ usePermission: () => state.allowed }));
vi.mock('../../shared/api/httpProfileApi', () => ({ listHttpEndpointProfiles: state.list, getHttpEndpointProfile: state.get }));
afterEach(() => {
  cleanup(); vi.resetAllMocks();
  Object.assign(state, { allowed: true, all: true, switching: false, session: 'a' });
});

it.each(['scope', 'switch'])('does not read or disclose a selection when access is limited by %s', reason => {
  state.all = reason !== 'scope';
  state.switching = reason === 'switch';
  state.list.mockResolvedValue({ items: [], hasNext: false });
  state.get.mockResolvedValue({ id: '399', profileName: 'Selected endpoint', profileCode: 'restricted' });
  render(<HttpProfileSelect value="399" />);
  expect(screen.getByRole('combobox', { name: 'HTTP Profile' })).toBeDisabled();
  expect(screen.queryByText('399')).not.toBeInTheDocument();
  expect(state.list).not.toHaveBeenCalled();
  expect(state.get).not.toHaveBeenCalled();
});

it('distinguishes same-name endpoints by code and selects the precise string ID', async () => {
  const user = userEvent.setup();
  const onChange = vi.fn();
  state.list.mockResolvedValue({ items: [
    { id: '9007199254740992', profileName: 'Endpoint', profileCode: 'test-A', enabled: true },
    { id: '9007199254740993', profileName: 'Endpoint', profileCode: 'test-B', enabled: true }
  ], hasNext: false });
  render(<HttpProfileSelect onChange={onChange} />);
  await user.click(screen.getByRole('combobox', { name: 'HTTP Profile' }));
  await waitFor(() => expect(screen.getByRole('option', { name: /Endpoint.*test-A/ })).toBeVisible());
  await user.click(screen.getByRole('option', { name: /Endpoint.*test-B/ }));
  expect(onChange.mock.calls[0][0]).toBe('9007199254740993');
});

it('keeps the current label separate from replacement results and selects the only matching code on Enter', async () => {
  const user = userEvent.setup();
  const onChange = vi.fn();
  const existing = { id: '301', profileName: 'Gateway', profileCode: 'original', enabled: true };
  const replacement = { ...existing, id: '9007199254740993', profileCode: 'new-gateway' };
  state.get.mockResolvedValue(existing);
  state.list.mockImplementation(async ({ keyword }) => ({
    items: keyword === 'new-gateway' ? [replacement] : keyword ? [] : [existing, replacement], hasNext: false
  }));
  render(<HttpProfileSelect value="301" onChange={onChange} />);
  await screen.findByText(/original/);
  const input = screen.getByRole('combobox', { name: 'HTTP Profile' });
  await user.type(input, 'missing');
  await screen.findByText('没有匹配的端点');
  expect(screen.getByRole('option', { name: '没有匹配的端点' })).toHaveAttribute('aria-disabled', 'true');
  expect(screen.queryByRole('option', { name: /original/ })).not.toBeInTheDocument();
  expect(input).not.toHaveAttribute('aria-activedescendant');
  expect(onChange).not.toHaveBeenCalled();
  await user.clear(input);
  await user.type(input, 'new-gateway');
  await waitFor(() => expect(state.list.mock.lastCall?.[0].keyword).toBe('new-gateway'));
  const matched = await screen.findByRole('option', { name: /new-gateway/ });
  expect(matched).toHaveTextContent('new-gateway');
  fireEvent.keyDown(input, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13 });
  expect(onChange).toHaveBeenCalledWith(replacement.id, expect.objectContaining({ value: replacement.id }));
});

it('discards a closed search when reopening the picker and keeps focus on the combobox', async () => {
  const user = userEvent.setup();
  state.list.mockImplementation(async ({ keyword }) => ({
    items: keyword ? [] : [{ id: '301', profileName: 'Gateway', profileCode: 'first', enabled: true }],
    hasNext: false
  }));
  render(<HttpProfileSelect />);
  const input = screen.getByRole('combobox', { name: 'HTTP Profile' });
  await user.type(input, 'unknown');
  await screen.findByText('没有匹配的端点');
  expect(fireEvent.keyDown(input, { key: 'Escape', code: 'Escape', keyCode: 27, which: 27 })).toBe(false);
  await waitFor(() => expect(input).toHaveAttribute('aria-expanded', 'false'));
  expect(input).toHaveFocus();
  expect(state.list).toHaveBeenCalledTimes(2);
  fireEvent.keyDown(input, { key: 'ArrowDown', code: 'ArrowDown', keyCode: 40, which: 40 });
  await waitFor(() => expect(screen.getByRole('option', { name: /first/ })).toBeVisible());
  expect(input).toHaveValue('');
  expect(state.list).toHaveBeenCalledTimes(3);
});

it('coalesces typing and cancels replaced reads and selected details on a session change', async () => {
  const user = userEvent.setup();
  state.list.mockImplementation(() => new Promise(() => {}));
  state.get.mockImplementation(() => new Promise(() => {}));
  const view = render(<HttpProfileSelect value="333" />);
  await user.type(screen.getByRole('combobox', { name: 'HTTP Profile' }), 'search-by-code');
  await waitFor(() => expect(state.list.mock.lastCall?.[0].keyword).toBe('search-by-code'));
  expect(state.list).toHaveBeenCalledTimes(2);
  expect(state.list.mock.calls[0][1].aborted).toBe(true);
  state.session = 'b';
  view.rerender(<HttpProfileSelect value="334" />);
  expect(state.get.mock.calls[0][1].aborted).toBe(true);
  expect(state.list.mock.calls[1][1].aborted).toBe(true);
  expect(state.list.mock.lastCall?.[0].keyword).toBeUndefined();
  state.allowed = false;
  view.rerender(<HttpProfileSelect value="334" />);
  expect(state.get.mock.calls[1][1].aborted).toBe(true);
  expect(state.list.mock.calls[2][1].aborted).toBe(true);
  expect(screen.queryByText('334')).not.toBeInTheDocument();
});
it.each(['keyboard', 'mouse'])('recovers a failed first page by %s even when the menu has no rows', async action => {
  const user = userEvent.setup();
  state.list.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce({
    items: [{ id: '301', profileName: 'Restored', profileCode: 'restored', enabled: true }], hasNext: false
  });
  render(<HttpProfileSelect />);
  const input = screen.getByRole('combobox', { name: 'HTTP Profile' });
  await user.click(input);
  const retry = await screen.findByRole('button', { name: /重\s*试/ });
  expect(retry.closest('[role=listbox]')).toBeNull();
  expect(input).not.toHaveAttribute('aria-activedescendant');
  fireEvent.keyDown(input, { key: 'PageDown', keyCode: 229, isComposing: true });
  expect(state.list).toHaveBeenCalledOnce();
  if (action === 'keyboard') fireEvent.keyDown(input, { key: 'PageDown', keyCode: 34, which: 34 });
  else await user.click(retry);
  const restored = await screen.findByRole('option', { name: /Restored/ });
  await waitFor(() => expect(input).toHaveAttribute('aria-activedescendant', restored.id));
  expect(input).toHaveFocus();
  expect(state.list).toHaveBeenCalledTimes(2);
  expect(state.list.mock.calls[1][0].pageNo).toBe(1);
});

it('loads another authorized page on request', async () => {
  const user = userEvent.setup();
  const profile = { id: '301', profileName: 'Endpoint A', profileCode: 'a', enabled: true };
  state.list.mockResolvedValueOnce({ items: [profile], hasNext: true }).mockResolvedValueOnce({ items: [{ ...profile, id: '302', profileName: 'Endpoint B' }], hasNext: false });
  render(<HttpProfileSelect />);
  await waitFor(() => expect(state.list).toHaveBeenCalledOnce());
  await user.click(screen.getByRole('combobox', { name: 'HTTP Profile' }));
  await user.click(await screen.findByRole('button', { name: /加载更多/ }));
  await waitFor(() => expect(state.list).toHaveBeenLastCalledWith(expect.objectContaining({ pageNo: 2, status: 'ACTIVE' }), expect.any(AbortSignal)));
  expect(await screen.findByText('Endpoint B')).toBeInTheDocument();
});
it('does not request options or detail without read permission', () => {
  state.allowed = false;
  render(<HttpProfileSelect value="301" />);
  expect(screen.getByRole('combobox', { name: 'HTTP Profile' })).toBeDisabled();
  expect(state.list).not.toHaveBeenCalled(); expect(state.get).not.toHaveBeenCalled();
});

it('retries the failed next page and retains the selected detail during search', async () => {
  const user = userEvent.setup();
  state.get.mockResolvedValue({id:'399',profileName:'Selected endpoint',profileCode:'selected',enabled:true});
  state.list.mockResolvedValueOnce({items:[],hasNext:true}).mockResolvedValueOnce({items:[],hasNext:true}).mockRejectedValueOnce(new Error('unavailable')).mockResolvedValue({items:[],hasNext:false});
  render(<HttpProfileSelect value="399" />);
  await user.click(screen.getByRole('combobox',{name:'HTTP Profile'}));
  await user.click(await screen.findByRole('button',{name:/加载更多/}));
  await waitFor(()=>expect(state.list).toHaveBeenLastCalledWith(expect.objectContaining({pageNo:2}),expect.any(AbortSignal)));
  await waitFor(()=>expect(screen.getByRole('button',{name:/加载更多/})).not.toBeDisabled());
  await user.click(screen.getByRole('button',{name:/加载更多/}));
  await user.click(await screen.findByRole('button',{name:/重\s*试/}));
  await waitFor(()=>expect(state.list).toHaveBeenLastCalledWith(expect.objectContaining({pageNo:3}),expect.any(AbortSignal)));
  await user.type(screen.getByRole('combobox',{name:'HTTP Profile'}),'query');
  await waitFor(()=>expect(state.list).toHaveBeenLastCalledWith(expect.objectContaining({pageNo:1,keyword:'query'}),expect.any(AbortSignal)));
  expect(screen.getByText('Selected endpoint · selected')).toBeInTheDocument();
  expect(screen.queryByRole('option', { name: /Selected endpoint/ })).not.toBeInTheDocument();
});
