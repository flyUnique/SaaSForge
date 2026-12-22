import { cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { organizationUser } from '../../features/auth/authTestFixtures';
import type { AuthMeResponse } from '../../shared/api/authTypes';
import { ForbiddenPage } from './ForbiddenPage';

const { logout, auth } = vi.hoisted(() => ({ logout: vi.fn(), auth: { me: null as AuthMeResponse | null } }));
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ logout, me: auth.me, isAuthenticated: true }) }));

describe('ForbiddenPage', () => {
  afterEach(() => { cleanup(); vi.clearAllMocks(); auth.me = null; });

  it('renders the forbidden state and its own document title', () => {
    document.title = '上一个报表';
    render(<MemoryRouter><ForbiddenPage /></MemoryRouter>);
    expect(screen.getByText('无权访问')).toBeInTheDocument();
    expect(document.title).toContain('无权访问');
  });

  it('lets an account with no accessible menu sign out directly', async () => {
    const user = userEvent.setup();
    render(
      <MemoryRouter initialEntries={['/forbidden']}>
        <Routes>
          <Route path="/forbidden" element={<ForbiddenPage />} />
          <Route path="/login" element={<h1>登录入口</h1>} />
        </Routes>
      </MemoryRouter>
    );
    await user.click(screen.getByRole('button', { name: '退出登录' }));
    expect(logout).toHaveBeenCalledOnce();
    expect(await screen.findByRole('heading', { name: '登录入口' })).toBeInTheDocument();
  });

  it('returns to a permitted runtime page when the dashboard is inaccessible', async () => {
    auth.me = organizationUser(['async-task:job:read']);
    const user = userEvent.setup();
    render(
      <MemoryRouter initialEntries={['/forbidden']}>
        <Routes>
          <Route path="/forbidden" element={<ForbiddenPage />} />
          <Route path="/platform/async-jobs" element={<h1>任务中心</h1>} />
        </Routes>
      </MemoryRouter>
    );
    await user.click(screen.getByRole('button', { name: '返回可访问页面' }));
    expect(await screen.findByRole('heading', { name: '任务中心' })).toBeInTheDocument();
    expect(logout).not.toHaveBeenCalled();
  });
});

it('offers account security when the authenticated user has no allowed menu', async () => {
  auth.me = organizationUser();
  render(
    <MemoryRouter initialEntries={['/forbidden']}>
      <Routes>
        <Route path="/forbidden" element={<ForbiddenPage />} />
        <Route path="/account/security" element={<h1>账号安全页</h1>} />
      </Routes>
    </MemoryRouter>
  );
  await userEvent.click(screen.getByRole('button', { name: '前往账号安全' }));
  expect(await screen.findByRole('heading', { name: '账号安全页' })).toBeInTheDocument();
  cleanup();
  auth.me = null;
});
