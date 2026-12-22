import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';

import { listAuditLogs } from '../../shared/api/auditApi';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { AuditLogsPage } from './AuditLogsPage';

vi.mock('../../shared/api/auditApi', () => ({ listAuditLogs: vi.fn() }));

afterEach(() => { cleanup(); vi.resetAllMocks(); });

it('keeps audit list errors distinct from successful no matches and clears applied filters', async () => {
  const list = vi.mocked(listAuditLogs);
  const page = { items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false };
  list.mockResolvedValue(page).mockResolvedValueOnce(page).mockRejectedValueOnce(new Error('unavailable'));
  const user = userEvent.setup();
  renderWithDesign(<AuditLogsPage />);

  await screen.findByText('暂无审计日志');
  await user.type(screen.getByRole('textbox', { name: '资源类型' }), 'customer');
  await user.click(screen.getByRole('button', { name: /查\s*询/ }));

  const error = await screen.findByRole('alert');
  expect(error).toHaveTextContent('审计日志加载失败');
  await user.click(within(error).getByRole('button', { name: /重\s*试/ }));
  expect(await screen.findByText('没有符合筛选条件的记录')).toBeInTheDocument();
  expect(list).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20, resourceType: 'customer' });

  await user.click(screen.getByRole('button', { name: '清除筛选' }));
  await waitFor(() => expect(list).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 }));
  expect(screen.getByRole('textbox', { name: '资源类型' })).toHaveValue('');
  expect(await screen.findByText('暂无审计日志')).toBeInTheDocument();
});
