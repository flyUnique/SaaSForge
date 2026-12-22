import { StrictMode } from 'react';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import type { LoadedDingtalkLogin } from '../../features/auth/dingtalk/dingtalkCallbackLoader';
import { organizationUser } from '../../features/auth/authTestFixtures';
import { DingtalkCallbackPage } from './DingtalkCallbackPage';
const fixtures = vi.hoisted(() => ({ adopt: vi.fn(), navigate: vi.fn(), data: { login: null as LoadedDingtalkLogin | null, error: null as string | null } }));
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ acceptExternalLogin: fixtures.adopt }) }));
vi.mock('react-router-dom', async () => ({ ...await vi.importActual<object>('react-router-dom'), useLoaderData: () => fixtures.data, useNavigate: () => fixtures.navigate }));
afterEach(() => { cleanup(); vi.clearAllMocks(); });
it('keeps a missing tenant grant visible and offers restart without adopting a session', () => {
  fixtures.data = { login: null, error: '用户尚未获得租户授权，请联系管理员配置后重新登录' };
  render(<StrictMode><DingtalkCallbackPage /></StrictMode>);
  expect(screen.getByRole('alert')).toHaveTextContent('请联系管理员');
  expect(fixtures.adopt).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: '返回登录' }));
  expect(fixtures.navigate).toHaveBeenCalledWith('/login', { replace: true });
});

it('restores the attempt destination after adopting the authenticated session', async () => {
  const me = organizationUser(['async-task:job:read']);
  const accept = vi.fn().mockResolvedValue({ status: 'AUTHENTICATED', me });
  const returnPath = '/platform/async-jobs?status=FAILED#jobs';
  fixtures.data = { login: { accept, returnPath }, error: null };
  render(<StrictMode><DingtalkCallbackPage /></StrictMode>);

  await waitFor(() => expect(fixtures.navigate).toHaveBeenCalledWith(returnPath, { replace: true }));
});

it('passes the attempt destination to the tenant picker', async () => {
  const accept = vi.fn().mockResolvedValue({ status: 'TENANT_SELECTION_REQUIRED' });
  const returnPath = '/platform/async-jobs?status=FAILED#jobs';
  fixtures.data = { login: { accept, returnPath }, error: null };
  render(<StrictMode><DingtalkCallbackPage /></StrictMode>);

  await waitFor(() => expect(fixtures.navigate).toHaveBeenCalledWith('/login', { replace: true, state: { from: returnPath } }));
});
