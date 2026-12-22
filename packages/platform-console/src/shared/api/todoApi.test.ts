import { beforeEach, describe, expect, it, vi } from 'vitest';
import { cancelTodo, completeTodo, getTodo, listTodos, markTodoRead } from './todoApi';
const request = vi.hoisted(() => vi.fn());
vi.mock('./httpClient', () => ({ requestJson: request }));
const todo = {
  id: '9223372036854775801', title: '跟进', summary: null, status: 'OPEN', priority: 'NORMAL',
  assigneeType: 'USER', assigneeId: '9223372036854775701', assigneeCode: null,
  bizType: 'TEST', bizId: 'external-ref', openedAt: '2026-10-02T00:00:00Z', readAt: null,
  closedAt: null, closeReason: null, closedByType: null, closedById: null,
  closedExecutionReference: null, actionPayload: '{"secret":"not projected"}'
};
beforeEach(() => request.mockReset());

describe('todo API', () => {
  it('loads a bounded page and keeps IDs lossless without exposing arbitrary action payload', async () => {
    request.mockResolvedValue({ items: [todo], total: '101', pageNo: 2, pageSize: 20, totalPages: '6', hasNext: true });
    const page = await listTodos({ pageNo: 2, pageSize: 20, status: 'OPEN' });
    expect(request).toHaveBeenCalledWith('/todos?pageNo=2&pageSize=20&status=OPEN');
    expect(page.items[0].id).toBe(todo.id);
    expect(page.items[0].assigneeId).toBe(todo.assigneeId);
    expect(page.total).toBe(101);
    expect(page.items[0]).not.toHaveProperty('actionPayload');
  });
  it('rejects numeric IDs instead of rounding them', async () => {
    request.mockResolvedValue({ ...todo, id: Number(todo.id) });
    await expect(getTodo(todo.id)).rejects.toThrow('Invalid string ID');
  });
  it.each([
    [getTodo, undefined], [markTodoRead, 'read'], [completeTodo, 'done'], [cancelTodo, 'cancel']
  ] as const)('uses the exact item ID for an action', async (action, suffix) => {
    request.mockResolvedValue(todo);
    const result = await action(todo.id);
    expect(result.id).toBe(todo.id);
    if (suffix) expect(request).toHaveBeenCalledWith(`/todos/${todo.id}/${suffix}`, { method: 'POST' });
    else expect(request).toHaveBeenCalledWith(`/todos/${todo.id}`);
  });
  it('rejects invalid page bounds before issuing a request', async () => {
    await expect(listTodos({ pageNo: 1, pageSize: 101, status: 'OPEN' })).rejects.toThrow();
    expect(request).not.toHaveBeenCalled();
  });
});
