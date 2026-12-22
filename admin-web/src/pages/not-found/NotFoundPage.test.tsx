import { cleanup, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import userEvent from '@testing-library/user-event';
import { organizationUser } from '../../features/auth/authTestFixtures';
import type { AuthMeResponse } from '../../shared/api/authTypes';
import { NotFoundPage } from './NotFoundPage';

const auth = vi.hoisted(() => ({ me: null as AuthMeResponse | null }));
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: auth.me, isAuthenticated: Boolean(auth.me) }) }));

describe('NotFoundPage route', () => {
  afterEach(() => { auth.me = null; cleanup(); });
  it('renders 404 for an unmatched route', () => {
    document.title = '上一个报表';
    render(<MemoryRouter initialEntries={['/unknown']}><NotFoundPage /></MemoryRouter>);

    expect(screen.getByText('页面不存在')).toBeInTheDocument();
    expect(document.title).toContain('页面不存在');
  });

  it('returns to a page available to a user without dashboard permissions', async () => {
    auth.me = organizationUser(['async-task:job:read']);
    render(
      <MemoryRouter initialEntries={['/platform/missing']}>
        <Routes>
          <Route path="/platform/async-jobs" element={<h1>任务中心</h1>} />
          <Route path="*" element={<NotFoundPage />} />
        </Routes>
      </MemoryRouter>
    );

    await userEvent.click(screen.getByRole('button', { name: '返回可访问页面' }));
    expect(await screen.findByRole('heading', { name: '任务中心' })).toBeInTheDocument();
  });

  it('offers login directly to an anonymous user', async () => {
    render(
      <MemoryRouter initialEntries={['/missing']}>
        <Routes>
          <Route path="/login" element={<h1>登录页</h1>} />
          <Route path="*" element={<NotFoundPage />} />
        </Routes>
      </MemoryRouter>
    );

    await userEvent.click(screen.getByRole('button', { name: '前往登录' }));
    expect(await screen.findByRole('heading', { name: '登录页' })).toBeInTheDocument();
  });
});
