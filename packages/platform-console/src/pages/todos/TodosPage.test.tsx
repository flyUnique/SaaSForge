import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App } from 'antd';
import type { ReactNode } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { TodosPage } from './TodosPage';

const api = vi.hoisted(() => ({ listTodos: vi.fn(), getTodo: vi.fn(), markTodoRead: vi.fn(), completeTodo: vi.fn(), cancelTodo: vi.fn() }));
const denied = vi.hoisted(() => new Set<string>());
vi.mock('../../shared/api/todoApi', () => api);
vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ permissions, children }: { permissions: string[]; children: ReactNode }) => permissions.some(p => !denied.has(p)) ? children : null
}));

const item = {
  id: '9223372036854775801', title: '审批跟进', summary: '请确认资料', status: 'OPEN', priority: 'HIGH',
  assigneeType: 'USER', assigneeId: '1001', bizType: 'WORKFLOW_APPROVAL', bizId: '9001',
  openedAt: '2026-10-02T08:00:00Z', actionPayload: '{"url":"https://untrusted.example"}'
};
const page = { items: [item], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false };
function renderPage() { return render(<MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }}><App><TodosPage /></App></MemoryRouter>); }

beforeEach(() => {
  denied.clear();
  api.listTodos.mockResolvedValue(page);
  api.getTodo.mockResolvedValue(item);
  api.markTodoRead.mockResolvedValue({ ...item, readAt: '2026-10-02T09:00:00Z' });
  api.completeTodo.mockResolvedValue({ ...item, status: 'DONE' });
  api.cancelTodo.mockResolvedValue({ ...item, status: 'CANCELLED' });
});
afterEach(() => { cleanup(); vi.resetAllMocks(); });

describe('TodosPage', () => {
  it('keeps a single page heading and an accessible table region', async () => {
    renderPage();
    expect(screen.getByRole('heading', { level: 1, name: '我的待办' })).toBeInTheDocument();
    const tableRegion = screen.getByRole('region', { name: '待办列表' });
    expect(await within(tableRegion).findByRole('table')).toBeInTheDocument();
    expect(within(tableRegion).queryByText('待办列表')).not.toBeInTheDocument();
  });

  it('loads a bounded current-context page and explicitly reads details', async () => {
    const user = userEvent.setup(); renderPage();
    const row = await screen.findByRole('row', { name: /审批跟进/ });
    expect(api.listTodos).toHaveBeenCalledWith({ status: 'OPEN', pageNo: 1, pageSize: 20 });
    await user.click(within(row).getByRole('button', { name: '查看待办' }));
    const drawer = await screen.findByRole('dialog', { name: '待办详情' });
    expect(within(drawer).getByText('请确认资料')).toBeInTheDocument();
    expect(api.getTodo).toHaveBeenCalledWith(item.id);
    expect(api.markTodoRead).not.toHaveBeenCalled();
    expect(within(drawer).queryByRole('link')).not.toBeInTheDocument();
    await user.click(within(drawer).getByRole('button', { name: '标为已读' }));
    await waitFor(() => expect(api.markTodoRead).toHaveBeenCalledWith(item.id));
    await waitFor(() => expect(within(drawer).queryByRole('button', { name: '标为已读' })).not.toBeInTheDocument());
  });

  it('requires explicit confirmation and updates the list after completing', async () => {
    const user = userEvent.setup(); renderPage();
    const row = await screen.findByRole('row', { name: /审批跟进/ });
    await user.click(within(row).getByRole('button', { name: '完成待办' }));
    expect(api.completeTodo).not.toHaveBeenCalled();
    api.listTodos.mockResolvedValue({ ...page, items: [], total: 0, totalPages: 0 });
    await user.click(screen.getByRole('button', { name: '确认完成' }));
    await waitFor(() => expect(api.completeTodo).toHaveBeenCalledWith(item.id));
    await waitFor(() => expect(api.listTodos).toHaveBeenCalledTimes(2));
    expect(api.markTodoRead).not.toHaveBeenCalled();
    await waitFor(() => expect(screen.getByRole('region', { name: '待办列表' })).toHaveFocus());
  });

  it('retains the todo and presents a persistent error when completion fails', async () => {
    api.completeTodo.mockRejectedValue(new Error('待办已被更新'));
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /审批跟进/ })).getByRole('button', { name: '完成待办' }));
    await user.click(screen.getByRole('button', { name: '确认完成' }));
    expect(await screen.findByText('待办已被更新')).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /审批跟进/ })).toBeInTheDocument();
    expect(api.listTodos).toHaveBeenCalledTimes(1);
  });

  it('hides actions without permission and closed todo actions', async () => {
    denied.add('todo:item:done'); denied.add('todo:item:cancel');
    renderPage();
    const row = await screen.findByRole('row', { name: /审批跟进/ });
    expect(within(row).queryByRole('button', { name: '完成待办' })).not.toBeInTheDocument();
    expect(within(row).queryByRole('button', { name: '取消待办' })).not.toBeInTheDocument();
  });

  it('ignores details arriving after the drawer was closed', async () => {
    let resolve!: (value: typeof item) => void;
    api.getTodo.mockReturnValue(new Promise(r => { resolve = r; }));
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /审批跟进/ })).getByRole('button', { name: '查看待办' }));
    await user.click(within(screen.getByRole('dialog', { name: '待办详情' })).getByRole('button', { name: '关闭详情' }));
    await act(async () => resolve(item));
    expect(screen.queryByRole('dialog', { name: '待办详情' })).not.toBeInTheDocument();
  });

  it('provides a retry after list loading fails', async () => {
    api.listTodos.mockRejectedValueOnce(new Error('待办加载失败'));
    const user = userEvent.setup(); renderPage();
    expect(await screen.findByText('待办加载失败')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /重\s*试/ }));
    expect(await screen.findByRole('row', { name: /审批跟进/ })).toBeInTheDocument();
  });
});
