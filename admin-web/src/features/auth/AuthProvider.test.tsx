import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, getAuthSession, refreshAuthSessionToken, setAuthSession } from '../../shared/api/authSessionStorage';
import { requestJson as requestPlatformJson, requestMultipart, requestEventStream } from '../../../../packages/platform-console/src/shared/api/httpClient';
import { AuthProvider, useAuth } from './AuthProvider';
import { reloadAuthenticatedApp } from './reloadAuthenticatedApp';

vi.mock('./reloadAuthenticatedApp', () => ({
  reloadAuthenticatedApp: vi.fn()
}));

function Probe() {
  const auth = useAuth();
  const [error, setError] = useState('');
  return (
    <div>
      <span data-testid="operation-error">{error}</span>
      <span data-testid="selection-count">{auth.tenantSelection?.tenants.length ?? 0}</span>
      <span data-testid="current-tenant">{auth.me?.tenant.tenantId ?? 'none'}</span>
      <span data-testid="available-count">{auth.availableTenants.length}</span>
      <span data-testid="initializing">{String(auth.isInitializing)}</span>
      <button onClick={() => auth.login({ account: 'admin', password: 'secret' }).catch(() => setError('login failed'))}>login</button>
      <button onClick={() => auth.selectTenant('2')}>select</button>
      <button onClick={() => auth.loadAvailableTenants()}>load-tenants</button>
      <button onClick={() => auth.switchTenant('2').catch(() => setError('switch failed'))}>switch</button>
      <button onClick={() => auth.logout()}>logout</button>
    </div>
  );
}

function authMe(tenantId: string) {
  return { tenant: { tenantId, tenantCode: `tenant-${tenantId}`, tenantType: tenantId === '1' ? 'PLATFORM' : 'ORGANIZATION', tenantName: `租户${tenantId}`, tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1001', displayName: 'Admin', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], dataScopes: [], orgIds: [], positionIds: [], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, primaryOrgId: null, traceId: null, authMethod: 'BEARER' as const };
}

function SessionOwnedDraft() {
  const auth = useAuth();
  const owner = JSON.stringify([auth.sessionVersion, auth.isInitializing, auth.me?.tenant, auth.me?.app, [...auth.permissionsSet].sort()]);
  return <><span data-testid="draft-initializing">{String(auth.isInitializing)}</span><span data-testid="draft-permissions">{[...auth.permissionsSet].sort().join(',')}</span><input key={owner} aria-label="解析草稿" defaultValue="" /></>;
}

describe('AuthProvider', () => {
  afterEach(() => {
    cleanup();
    clearAuthSession();
    window.localStorage.clear();
    window.sessionStorage.clear();
    vi.unstubAllGlobals();
    vi.mocked(reloadAuthenticatedApp).mockClear();
  });

  it.each(['another tab', 'logout', 'new login'] as const)('ignores a delayed password response after %s', async change => {
    clearAuthSession();
    const token = (sessionId: string) => ({ sessionId, accessToken: 'token-' + sessionId, refreshToken: 'refresh-' + sessionId,
      accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-02-01T00:00:00Z' });
    const ok = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
    const issued = (id: string) => ok({ status: 'AUTHENTICATED', tokenType: 'Bearer', ...token(id) });
    let finish!: (response: Response) => void;
    const fetcher = vi.fn().mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    if (change === 'new login') fetcher.mockResolvedValueOnce(issued('9002'));
    fetcher.mockImplementation(() => Promise.resolve(ok(authMe('2'))));
    vi.stubGlobal('fetch', fetcher);
    render(<AuthProvider><Probe /></AuthProvider>);
    const user = userEvent.setup();
    await user.click(screen.getByText('login'));
    if (change === 'another tab') {
      await act(async () => { setAuthSession(token('9002')); });
    } else {
      await user.click(screen.getByText(change === 'logout' ? 'logout' : 'login'));
    }
    const tenant = change === 'logout' ? 'none' : '2';
    await waitFor(() => expect(screen.getByTestId('current-tenant')).toHaveTextContent(tenant));
    const calls = fetcher.mock.calls.length;
    await act(async () => { finish(issued('9001')); });
    expect(getAuthSession()?.sessionId).toBe(change === 'logout' ? undefined : '9002');
    expect(screen.getByTestId('current-tenant')).toHaveTextContent(tenant);
    expect(fetcher).toHaveBeenCalledTimes(calls);
  });

  it('ignores an obsolete tenant choice while a newer sign-in is still pending', async () => {
    clearAuthSession();
    let earlier!: (response: Response) => void;
    let later!: (response: Response) => void;
    const response = (id: string) => new Response(JSON.stringify({ success: true, data: {
      status: 'TENANT_SELECTION_REQUIRED', selectionToken: 'choice-' + id,
      selectionTokenExpiresAt: '2099-01-01T00:00:00Z', tenants: [authMe(id).tenant]
    } }));
    vi.stubGlobal('fetch', vi.fn().mockImplementationOnce(() => new Promise(resolve => { earlier = resolve; }))
      .mockImplementationOnce(() => new Promise(resolve => { later = resolve; })));
    render(<AuthProvider><Probe /></AuthProvider>);
    const user = userEvent.setup();
    await user.click(screen.getByText('login'));
    await user.click(screen.getByText('login'));
    await act(async () => { earlier(response('1')); });
    expect(screen.getByTestId('selection-count')).toHaveTextContent('0');
    await act(async () => { later(response('2')); });
    expect(screen.getByTestId('selection-count')).toHaveTextContent('1');
  });

  it('keeps an initialized session-owned draft during token refresh while rechecking current permissions', async () => {
    const token = { accessToken: 'token-1', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' };
    setAuthSession(token);
    let resolveMe!: (response: Response) => void;
    const fetcher = vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ success: true, data: authMe('1') })))
      .mockImplementationOnce(() => new Promise<Response>(resolve => { resolveMe = resolve; }));
    vi.stubGlobal('fetch', fetcher);
    render(<AuthProvider><SessionOwnedDraft /></AuthProvider>);
    await waitFor(() => expect(screen.getByTestId('draft-initializing')).toHaveTextContent('false'));
    await userEvent.setup().type(screen.getByRole('textbox', { name: '解析草稿' }), 'keep review edits');
    await act(async () => { refreshAuthSessionToken({ ...token, accessToken: 'rotated-token' }); });
    await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(2));
    try {
      expect(screen.getByRole('textbox', { name: '解析草稿' })).toHaveValue('keep review edits');
      expect(screen.getByTestId('draft-initializing')).toHaveTextContent('false');
    } finally {
      await act(async () => { resolveMe(new Response(JSON.stringify({ success: true, data: authMe('1') }))); });
    }
    expect(screen.getByRole('textbox', { name: '解析草稿' })).toHaveValue('keep review edits');

    let resolveChangedPermissions!: (response: Response) => void;
    fetcher.mockImplementationOnce(() => new Promise<Response>(resolve => { resolveChangedPermissions = resolve; }));
    await act(async () => { refreshAuthSessionToken({ ...token, accessToken: 'rotated-again' }); });
    await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(3));
    expect(screen.getByRole('textbox', { name: '解析草稿' })).toHaveValue('keep review edits');
    await act(async () => { resolveChangedPermissions(new Response(JSON.stringify({ success: true, data: { ...authMe('1'), permissionCodes: ['file-parsing:profile:read'] } }))); });
    expect(screen.getByRole('textbox', { name: '解析草稿' })).toHaveValue('');

    await userEvent.setup().type(screen.getByRole('textbox', { name: '解析草稿' }), 'owned by original session');
    let resolveNewSession!: (response: Response) => void;
    fetcher.mockImplementationOnce(() => new Promise<Response>(resolve => { resolveNewSession = resolve; }));
    await act(async () => { setAuthSession({ ...token, accessToken: 'new-session-token', sessionId: '9002' }); });
    await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(4));
    expect(screen.getByTestId('draft-initializing')).toHaveTextContent('true');
    expect(screen.getByRole('textbox', { name: '解析草稿' })).toHaveValue('');
    await act(async () => { resolveNewSession(new Response(JSON.stringify({ success: true, data: authMe('2') }))); });
    await waitFor(() => expect(screen.getByTestId('draft-initializing')).toHaveTextContent('false'));
    expect(screen.getByRole('textbox', { name: '解析草稿' })).toHaveValue('');
  });

  it('ignores an older permission response from a superseded refresh in the same session', async () => {
    const token = { accessToken: 'token-1', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' };
    setAuthSession(token);
    let resolveOlder!: (response: Response) => void;
    let resolveNewer!: (response: Response) => void;
    const privileged = { ...authMe('1'), permissionCodes: ['file-parsing:profile:write'] };
    const fetcher = vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ success: true, data: privileged })))
      .mockImplementationOnce(() => new Promise<Response>(resolve => { resolveOlder = resolve; }))
      .mockImplementationOnce(() => new Promise<Response>(resolve => { resolveNewer = resolve; }));
    vi.stubGlobal('fetch', fetcher);
    render(<AuthProvider><SessionOwnedDraft /></AuthProvider>);
    await waitFor(() => expect(screen.getByTestId('draft-initializing')).toHaveTextContent('false'));
    await act(async () => { refreshAuthSessionToken({ ...token, accessToken: 'rotated-first' }); });
    await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(2));
    await act(async () => { refreshAuthSessionToken({ ...token, accessToken: 'rotated-second' }); });
    await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(3));
    await act(async () => { resolveNewer(new Response(JSON.stringify({ success: true, data: authMe('1') }))); });
    expect(screen.getByTestId('draft-permissions')).toBeEmptyDOMElement();
    await userEvent.setup().type(screen.getByRole('textbox', { name: '解析草稿' }), 'current permission owner');
    await act(async () => { resolveOlder(new Response(JSON.stringify({ success: true, data: privileged }))); });
    expect(screen.getByTestId('draft-permissions')).toBeEmptyDOMElement();
    expect(screen.getByRole('textbox', { name: '解析草稿' })).toHaveValue('current permission owner');
    expect(window.localStorage.getItem('saasforge.admin.authSession')).toContain('rotated-second');
  });

  it('keeps the newer tenant list when a previous read finishes after a membership change', async () => {
    setAuthSession({ sessionId: '1', accessToken: 'access', refreshToken: 'refresh',
      accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-02-01T00:00:00Z' });
    const ok = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
    const pending: ((value: Response) => void)[] = [];
    vi.stubGlobal('fetch', vi.fn((url: string) => url.endsWith('/auth/tenants')
      ? new Promise<Response>(resolve => pending.push(resolve))
      : Promise.resolve(ok(authMe('1')))));
    render(<AuthProvider><Probe /></AuthProvider>);
    const user = userEvent.setup();
    await waitFor(() => expect(screen.getByTestId('current-tenant')).toHaveTextContent('1'));
    await user.click(screen.getByText('load-tenants'));
    await user.click(screen.getByText('load-tenants'));
    await waitFor(() => expect(pending).toHaveLength(2));
    await act(async () => pending[1](ok([authMe('1').tenant])));
    expect(screen.getByTestId('available-count')).toHaveTextContent('1');
    await act(async () => pending[0](ok([authMe('1').tenant, authMe('2').tenant])));
    expect(screen.getByTestId('available-count')).toHaveTextContent('1');
  });

  it('keeps selection temporary and creates a session only after tenant choice', async () => {
    const tenant2 = { tenantId: '2', tenantCode: 'two', tenantType: 'ORGANIZATION', tenantName: '租户二', tenantVersion: '0' };
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({ success: true, data: { status: 'TENANT_SELECTION_REQUIRED', selectionToken: 'selection-token', tenants: [
            { tenantId: '1', tenantCode: 'one', tenantType: 'PLATFORM', tenantName: '租户一', tenantVersion: '0' },
            tenant2
          ], selectionTokenExpiresAt: '2099-07-09T10:00:00Z' } })
      })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({ success: true, data: { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'token-2', accessTokenExpiresAt: '2099-07-09T10:00:00Z', refreshToken: 'refresh-token-2', refreshTokenExpiresAt: '2099-08-09T10:00:00Z', sessionId: '9002' } })
      })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({ success: true, data: authMe('2') })
      });
    vi.stubGlobal('fetch', fetchMock);
    const user = userEvent.setup();

    render(<AuthProvider><Probe /></AuthProvider>);
    await user.click(screen.getByRole('button', { name: 'login' }));
    await waitFor(() => expect(screen.getByTestId('selection-count')).toHaveTextContent('2'));
    expect(window.localStorage.getItem('saasforge.admin.authSession')).toBeNull();

    await user.click(screen.getByRole('button', { name: 'select' }));
    await waitFor(() => expect(screen.getByTestId('current-tenant')).toHaveTextContent('2'));
    expect(window.localStorage.getItem('saasforge.admin.authSession')).toContain('token-2');
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/auth/login',
      '/api/v1/auth/tenant-selection',
      '/api/v1/auth/me'
    ]);
  });

  it('stores authenticated login tokens and loads me from auth endpoint', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({ success: true, data: { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'token-1', accessTokenExpiresAt: '2099-07-09T10:00:00Z', refreshToken: 'refresh-token-1', refreshTokenExpiresAt: '2099-08-09T10:00:00Z', sessionId: '9001' } })
      })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({ success: true, data: authMe('1') })
      });
    vi.stubGlobal('fetch', fetchMock);
    const user = userEvent.setup();

    render(<AuthProvider><Probe /></AuthProvider>);
    await user.click(screen.getByRole('button', { name: 'login' }));

    await waitFor(() => expect(screen.getByTestId('current-tenant')).toHaveTextContent('1'));
    expect(window.localStorage.getItem('saasforge.admin.authSession')).toContain('token-1');
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/auth/login',
      '/api/v1/auth/me'
    ]);
    expect(fetchMock.mock.calls[1][1].headers).toEqual(expect.objectContaining({
      Authorization: 'Bearer token-1'
    }));
  });

  it.each([
    { offline: false, landing: '/forbidden' },
    { offline: true, landing: '/' }
  ])('reloads the replacement tenant at $landing when the profile request is offline=$offline', async ({ offline, landing }) => {
    const tenant = (id: string) => ({ tenantId: id, tenantCode: `tenant-${id}`, tenantType: id === '1' ? 'PLATFORM' : 'ORGANIZATION', tenantName: `租户${id}`, tenantVersion: '0' });
    setAuthSession({ accessToken: 'token-1', refreshToken: 'refresh-token-1', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const fetchMock = vi.fn().mockImplementation((url: string, init: RequestInit) => {
      if (url.endsWith('/auth/tenants')) {
        return Promise.resolve({ ok: true, json: async () => ({ success: true, data: [tenant('1'), tenant('2')] }) });
      }
      if (url.endsWith('/auth/tenant')) {
        return Promise.resolve({ ok: true, json: async () => ({ success: true, data: { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'token-2', accessTokenExpiresAt: '2099-07-09T10:00:00Z', refreshToken: 'refresh-token-2', refreshTokenExpiresAt: '2099-08-09T10:00:00Z', sessionId: '9002' } }) });
      }
      const auth = (init.headers as Record<string, string>).Authorization;
      const id = auth === 'Bearer token-2' ? '2' : '1';
      if (id === '2' && offline) return Promise.reject(new Error('offline'));
      return Promise.resolve({ ok: true, json: async () => ({ success: true, data: authMe(id) }) });
    });
    vi.stubGlobal('fetch', fetchMock);
    const user = userEvent.setup();

    render(<AuthProvider><Probe /></AuthProvider>);
    await waitFor(() => expect(screen.getByTestId('current-tenant')).toHaveTextContent('1'));
    await user.click(screen.getByRole('button', { name: 'load-tenants' }));
    await waitFor(() => expect(screen.getByTestId('available-count')).toHaveTextContent('2'));
    await user.click(screen.getByRole('button', { name: 'switch' }));

    await waitFor(() => {
      expect(fetchMock.mock.calls.map(([url]) => url)).toContain('/api/v1/auth/tenant');
      expect(window.localStorage.getItem('saasforge.admin.authSession')).toContain('token-2');
      expect(reloadAuthenticatedApp).toHaveBeenCalled();
    });
    expect(window.localStorage.getItem('saasforge.admin.authSession')).toContain('token-2');
    expect(fetchMock.mock.calls.filter(([url]) => url === '/api/v1/auth/me')).toHaveLength(2);
    expect(reloadAuthenticatedApp).toHaveBeenCalledWith(landing);
    const before = fetchMock.mock.calls.length;
    const controller = new AbortController();
    const paused = requestPlatformJson('/im/availability', { signal: controller.signal });
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(fetchMock).toHaveBeenCalledTimes(before);
    controller.abort();
    await expect(paused).rejects.toMatchObject({ name: 'AbortError' });
  });

  it('settles initialization without clearing the session on a temporary network failure', async () => {
    setAuthSession({ accessToken: 'token-1', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')));

    render(<AuthProvider><Probe /></AuthProvider>);

    await waitFor(() => expect(screen.getByTestId('initializing')).toHaveTextContent('false'));
    expect(window.localStorage.getItem('saasforge.admin.authSession')).toContain('token-1');
  });

  it('revokes the refresh token and clears local state on logout', async () => {
    setAuthSession({ accessToken: 'token-1', refreshToken: 'refresh-token-1', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const fetchMock = vi.fn().mockImplementation((url: string) => {
      if (url.endsWith('/auth/logout')) {
        return Promise.resolve({ ok: true, json: async () => ({ success: true, data: null }) });
      }
      return Promise.resolve({ ok: true, json: async () => ({ success: true, data: authMe('1') }) });
    });
    vi.stubGlobal('fetch', fetchMock);
    const user = userEvent.setup();

    render(<AuthProvider><Probe /></AuthProvider>);
    await waitFor(() => expect(screen.getByTestId('current-tenant')).toHaveTextContent('1'));
    await user.click(screen.getByRole('button', { name: 'logout' }));

    await waitFor(() => expect(window.localStorage.getItem('saasforge.admin.authSession')).toBeNull());
    const logoutCall = fetchMock.mock.calls.find(([url]) => url === '/api/v1/auth/logout');
    expect(logoutCall?.[1].body).toBe(JSON.stringify({
      refreshToken: 'refresh-token-1',
      clientCode: 'platform-admin-web'
    }));
    expect(logoutCall?.[1].headers).not.toHaveProperty('Authorization');
  });
  it('holds platform JSON, upload and stream during issued-session bootstrap while auth/me bypasses the pause', async () => {
    let resolveMe!: (value: Response) => void;
    const pendingMe = new Promise<Response>((resolve) => { resolveMe = resolve; });
    const fetcher = vi.fn(async (url: string) => {
      if (url.endsWith('/auth/login')) return new Response(JSON.stringify({ success: true, data: { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'token-new', sessionId: '9002', accessTokenExpiresAt: '2099-07-09T10:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z' } }));
      if (url.endsWith('/auth/me')) return pendingMe;
      if (url.endsWith('/stream')) return new Response('', { headers: { 'Content-Type': 'text/event-stream' } });
      return new Response(JSON.stringify({ success: true, data: {} }));
    });
    vi.stubGlobal('fetch', fetcher);
    render(<AuthProvider><Probe /></AuthProvider>);
    await userEvent.setup().click(screen.getByRole('button', { name: 'login' }));
    await waitFor(() => expect(fetcher.mock.calls.map(([url]) => url)).toContain('/api/v1/auth/me'));
    const json = requestPlatformJson('/im/availability');
    const upload = requestMultipart('/files/direct-upload', new FormData());
    const stream = requestEventStream('/im/conversations/1/stream', () => undefined);
    await new Promise((resolve) => setTimeout(resolve, 0));
    const pausedCalls = fetcher.mock.calls.map(([url]) => url);
    resolveMe(new Response(JSON.stringify({ success: true, data: authMe('2') })));
    await Promise.all([json, upload, stream]);
    await waitFor(() => expect(screen.getByTestId('current-tenant')).toHaveTextContent('2'));
    expect(pausedCalls).toEqual(['/api/v1/auth/login', '/api/v1/auth/me']);
    expect(fetcher).toHaveBeenCalledTimes(5);
  });

  it('releases the platform gate after bootstrap failure and discards the failed-session operation', async () => {
    let resolveMe!: (value: Response) => void;
    const pendingMe = new Promise<Response>((resolve) => { resolveMe = resolve; });
    const fetcher = vi.fn(async (url: string) => {
      if (url.endsWith('/auth/login')) return new Response(JSON.stringify({ success: true, data: { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'token-new', sessionId: '9002', accessTokenExpiresAt: '2099-07-09T10:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z' } }));
      if (url.endsWith('/auth/me')) return pendingMe;
      return new Response(JSON.stringify({ success: true, data: {} }));
    });
    vi.stubGlobal('fetch', fetcher);
    render(<AuthProvider><Probe /></AuthProvider>);
    await userEvent.setup().click(screen.getByRole('button', { name: 'login' }));
    await waitFor(() => expect(fetcher.mock.calls.map(([url]) => url)).toContain('/api/v1/auth/me'));
    const oldOperation = requestPlatformJson('/im/availability').catch((error: unknown) => error);
    resolveMe(new Response(JSON.stringify({ success: false, code: 'FIXTURE_ERROR' }), { status: 500 }));
    await waitFor(() => expect(screen.getByTestId('operation-error')).toHaveTextContent('login failed'));
    expect(await oldOperation).toMatchObject({ name: 'StaleAuthSessionError' });
    await expect(requestPlatformJson('/im/availability')).resolves.toEqual({});
    expect(fetcher.mock.calls.filter(([url]) => url.endsWith('/im/availability'))).toHaveLength(1);
  });

  it('releases both gates if navigation throws after tenant replacement', async () => {
    setAuthSession({ accessToken: 'token-1', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    vi.mocked(reloadAuthenticatedApp).mockImplementationOnce(() => { throw new Error('navigation failed'); });
    const fetcher = vi.fn(async (url: string, init: RequestInit) => {
      if (url.endsWith('/auth/tenant')) return new Response(JSON.stringify({ success: true, data: { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'token-2', sessionId: '9002', accessTokenExpiresAt: '2099-07-09T10:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z' } }));
      const tenantId = new Headers(init.headers).get('Authorization') === 'Bearer token-2' ? '2' : '1';
      return new Response(JSON.stringify({ success: true, data: url.endsWith('/auth/me') ? authMe(tenantId) : {} }));
    });
    vi.stubGlobal('fetch', fetcher);
    render(<AuthProvider><Probe /></AuthProvider>);
    await waitFor(() => expect(screen.getByTestId('current-tenant')).toHaveTextContent('1'));
    await userEvent.setup().click(screen.getByRole('button', { name: 'switch' }));
    await waitFor(() => expect(screen.getByTestId('operation-error')).toHaveTextContent('switch failed'));
    await expect(requestPlatformJson('/im/availability')).resolves.toEqual({});
    // A normal host request also proceeds after releasing its side of the bridge.
    const { requestJson } = await import('../../shared/api/httpClient');
    await expect(requestJson('/iam/roles')).resolves.toEqual({});
  });

});

describe('pending external browser authority', () => {
  afterEach(() => { cleanup(); clearAuthSession(); vi.unstubAllGlobals(); window.sessionStorage.clear(); });
  it('cancels a pending scan when another tab changes authentication and then returns to signed out', async () => {
    const { saveExternalLoginAttempt, currentExternalLoginAttempt } = await import('./externalLoginAttempt');
    clearAuthSession();
    saveExternalLoginAttempt({ providerCode: 'dingtalk', id: 'before-aba', verifier: 'V'.repeat(43), clientCode: 'platform-admin-web', sessionRevision: (await import('../../shared/api/authSessionStorage')).getAuthSessionRevision(), expiresAt: Date.now() + 60000 });
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data: authMe('1') }) }));
    render(<AuthProvider><div>owner</div></AuthProvider>);
    setAuthSession({ accessToken: 'other-tab-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'other-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    window.dispatchEvent(new StorageEvent('storage', { key: 'saasforge.admin.authSession', newValue: window.localStorage.getItem('saasforge.admin.authSession') }));
    clearAuthSession();
    window.dispatchEvent(new StorageEvent('storage', { key: 'saasforge.admin.authSession' }));
    expect(currentExternalLoginAttempt()).toBeNull();
  });
});

function ExternalSelectionProbe() {
  const auth = useAuth(); const [error, setError] = useState('');
  return <><button onClick={() => void auth.acceptExternalLogin({ status: 'TENANT_SELECTION_REQUIRED', selectionToken: 'external-selection', selectionTokenExpiresAt: '2099-01-01', tenants: [{ tenantId: '2', tenantCode: 'two', tenantType: 'ORGANIZATION', tenantName: 'Two', tenantVersion: '0' }] })}>external select intent</button>
    <button onClick={() => void auth.selectTenant('2').catch(() => setError('stale selection'))}>choose external tenant</button>
    <button onClick={auth.cancelTenantSelection}>cancel external tenant</button><span>{error}</span></>;
}
describe('external tenant choice response ownership', () => {
  afterEach(() => { cleanup(); clearAuthSession(); vi.unstubAllGlobals(); });
  it.each(['cancel', 'other-tab'] as const)('discards a selection response after %s invalidates its intent', async (change) => {
    clearAuthSession(); let resolve!: (response: unknown) => void;
    vi.stubGlobal('fetch', vi.fn((url: string) => url.endsWith('/auth/tenant-selection') ? new Promise(r => { resolve = r; }) : Promise.resolve({ ok: true, json: async () => ({ success: true, data: authMe('2') }) })));
    render(<AuthProvider><ExternalSelectionProbe /></AuthProvider>);
    const user = userEvent.setup(); await user.click(screen.getByRole('button', { name: 'external select intent' }));
    await user.click(screen.getByRole('button', { name: 'choose external tenant' }));
    let newer: string | null = null;
    if (change === 'cancel') await user.click(screen.getByRole('button', { name: 'cancel external tenant' }));
    else {
      const session = setAuthSession({ accessToken: 'newer-tab', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'newer-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9010' });
      newer = session.version;
      window.dispatchEvent(new StorageEvent('storage', { key: 'saasforge.admin.authSession', newValue: JSON.stringify(session) }));
    }
    resolve({ ok: true, json: async () => ({ success: true, data: { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'late-external', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'late-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9020' } }) });
    expect(await screen.findByText('stale selection')).toBeInTheDocument();
    const { getAuthSession } = await import('../../shared/api/authSessionStorage');
    expect(getAuthSession()?.version ?? null).toBe(newer);
  });
});
