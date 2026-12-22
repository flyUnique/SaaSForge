import { useEffect, useState } from 'react';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { useDraftNavigationGuard } from '@saasforge/platform-console';
import { AppProviders } from '../../app/providers/AppProviders';
import { clearAuthSession, setAuthSession } from '../../shared/api/authSessionStorage';
import { RequireAuthRoute } from '../permissions/RequireAuthRoute';
import { useAuth } from './AuthProvider';
import { clearAuthMeSession } from './authMeSessionStorage';
import { reloadAuthenticatedApp } from './reloadAuthenticatedApp';

vi.mock('./reloadAuthenticatedApp', () => ({ reloadAuthenticatedApp: vi.fn() }));

const token = {
  accessToken: 'session-fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
  refreshToken: 'refresh-fixture', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '8001'
};
function profile(tenantId = '1') {
  return {
    tenant: { tenantId, tenantCode: 't' + tenantId, tenantType: 'ORGANIZATION', tenantName: '工作区' + tenantId, tenantVersion: '0' },
    principal: { principalType: 'SYS_USER', principalId: '1001', displayName: 'Operator', userType: 'INTERNAL' },
    roleCodes: [], permissionCodes: [], dataScopes: [], orgIds: [], positionIds: [],
    app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' },
    primaryOrgId: null, traceId: null, authMethod: 'BEARER'
  };
}
const ok = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
const failure = (status: number) => new Response(JSON.stringify({ success: false, code: 'FAIL' }), { status });
let startSave: (saving: boolean) => void;
function Editor() {
  const { me, switchTenant } = useAuth();
  const [draft, setDraft] = useState('');
  const [error, setError] = useState('');
  const [saving, setSaving] = useState(false);
  startSave = setSaving;
  useDraftNavigationGuard(Boolean(draft), undefined, { pending: saving });
  const location = useLocation();
  return <>
    <div>{me?.tenant.tenantName}</div>
    <div>{location.pathname}{location.search}{location.hash}</div>
    <input aria-label="草稿" value={draft} onChange={event => setDraft(event.target.value)} />
    <button onClick={() => void switchTenant('2').catch(() => setError('切换失败'))}>切换租户</button>
    {error}
  </>;
}

function openPage() {
  render(<AppProviders><MemoryRouter initialEntries={['/rbac?view=role#detail']}>
    <Routes>
      <Route path="/rbac" element={<RequireAuthRoute><Editor /></RequireAuthRoute>} />
      <Route path="/login" element={<p>登录页面</p>} />
    </Routes>
  </MemoryRouter></AppProviders>);
}

beforeEach(() => { setAuthSession(token); });
afterEach(() => {
  cleanup();
  clearAuthSession();
  clearAuthMeSession();
  vi.unstubAllGlobals();
  vi.clearAllMocks();
});

it.each([503, 403, 0])('rechecks the original URL after a failed profile read (%s)', async status => {
  const fetcher = vi.fn().mockImplementationOnce(async () => {
    if (status === 0) throw new Error('offline');
    return failure(status);
  }).mockResolvedValueOnce(ok(profile()));
  vi.stubGlobal('fetch', fetcher);
  openPage();
  expect(await screen.findByRole('alert')).toHaveTextContent(status === 403 ? '无权' : '无法验证');
  expect(screen.queryByText('登录页面')).not.toBeInTheDocument();
  expect(screen.queryByLabelText('草稿')).not.toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: '重试验证' }));
  expect(await screen.findByText('/rbac?view=role#detail')).toBeVisible();
  expect(fetcher).toHaveBeenCalledTimes(2);
});

it('refuses an unconfirmed tenant change, rechecks pending saves and preserves the editor after failure', async () => {
  let finish!: (response: Response) => void;
  const fetcher = vi.fn().mockResolvedValueOnce(ok(profile())).mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  vi.stubGlobal('fetch', fetcher);
  openPage();
  const field = await screen.findByLabelText('草稿');
  fireEvent.change(field, { target: { value: '待核对' } });
  const change = screen.getByRole('button', { name: '切换租户' });
  await userEvent.click(change);
  await userEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
  expect(fetcher).toHaveBeenCalledTimes(1);
  await userEvent.click(change);
  const discard = await screen.findByRole('button', { name: '放弃并切换' });
  act(() => startSave(true));
  await userEvent.click(discard);
  expect(fetcher).toHaveBeenCalledTimes(1);
  await userEvent.click(change);
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(fetcher).toHaveBeenCalledTimes(1);
  act(() => startSave(false));
  await userEvent.click(change);
  await userEvent.click(await screen.findByRole('button', { name: '放弃并切换' }));
  await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(2));
  expect(field).toBeInTheDocument();
  expect(field.closest('[inert]')).toBeTruthy();
  await act(async () => finish(failure(503)));
  expect(await screen.findByText('切换失败')).toBeVisible();
  expect(screen.getByLabelText('草稿')).toHaveValue('待核对');
  expect(field.closest('[inert]')).toBeNull();
});

it('removes the old editor as soon as a new session is issued', async () => {
  const unload = new Event('beforeunload', { cancelable: true });
  vi.mocked(reloadAuthenticatedApp).mockImplementationOnce(() => { window.dispatchEvent(unload); });
  const fetcher = vi.fn().mockResolvedValueOnce(ok(profile()))
    .mockResolvedValueOnce(ok({ ...token, sessionId: '8002', status: 'AUTHENTICATED', tokenType: 'Bearer' }))
    .mockResolvedValueOnce(ok(profile('2')));
  vi.stubGlobal('fetch', fetcher);
  openPage();
  const field = await screen.findByLabelText('草稿');
  fireEvent.change(field, { target: { value: '原租户' } });
  await userEvent.click(screen.getByRole('button', { name: '切换租户' }));
  await userEvent.click(await screen.findByRole('button', { name: '放弃并切换' }));
  await waitFor(() => expect(reloadAuthenticatedApp).toHaveBeenCalledOnce());
  expect(unload.defaultPrevented).toBe(false);
  expect(field).not.toBeInTheDocument();
  expect(screen.queryByText('工作区1')).not.toBeInTheDocument();
});

it.each([
  { tenantId: '2', expected: '?status=FAILED#job-list', retry: false },
  { tenantId: '2', expected: '?status=FAILED#job-list', retry: true },
  { tenantId: '1', expected: '?jobId=991&status=FAILED#job-list', retry: false }
])('checks the target before mounting a replacement session from another tab ($tenantId, retry=$retry)', async ({ tenantId, expected, retry }) => {
  const original = '/platform/async-jobs?jobId=991&status=FAILED#job-list';
  const next = { ...profile(tenantId), permissionCodes: ['async-task:job:read'] };
  const fetcher = vi.fn().mockResolvedValueOnce(ok(profile()));
  if (retry) fetcher.mockResolvedValueOnce(failure(503));
  fetcher.mockImplementation(async () => ok(next));
  vi.stubGlobal('fetch', fetcher);
  const visited: string[] = [];
  function Jobs() {
    const { me } = useAuth();
    const location = useLocation();
    const entry = me?.tenant.tenantId + location.search + location.hash;
    useEffect(() => { visited.push(entry); }, [entry]);
    return <div>{entry}</div>;
  }
  render(<AppProviders><MemoryRouter initialEntries={[original]}>
    <Routes>
      <Route path="/platform/async-jobs" element={<RequireAuthRoute><Jobs /></RequireAuthRoute>} />
    </Routes>
  </MemoryRouter></AppProviders>);

  const first = '1?jobId=991&status=FAILED#job-list';
  expect(await screen.findByText(first)).toBeVisible();
  await act(async () => {
    setAuthSession({ ...token, sessionId: '222' });
    window.dispatchEvent(new StorageEvent('storage', { key: 'saasforge.admin.authSession' }));
  });
  if (retry) await userEvent.click(await screen.findByRole('button', { name: '重试验证' }));
  await waitFor(() => expect(visited).toEqual([first, tenantId + expected]));
  expect(screen.getByText(tenantId + expected)).toBeVisible();
});
