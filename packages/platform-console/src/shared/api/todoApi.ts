import type { TodoItem, TodoStatus } from '../../entities/todo/types';
import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';
import { enumValue, longString, objectValue, optionalId, optionalText, textValue } from './strictValues';

export async function listTodos(query: PageQuery & { status: TodoStatus }): Promise<PageResult<TodoItem>> {
  const params = toPageQuerySearchParams(query);
  params.set('status', query.status);
  return parsePageResult(await requestJson<unknown>(`/todos?${params}`), parseTodo);
}
export async function getTodo(id: string): Promise<TodoItem> {
  return parseTodo(await requestJson<unknown>(`/todos/${longString(id)}`));
}
export async function markTodoRead(id: string): Promise<TodoItem> { return action(id, 'read'); }
export async function completeTodo(id: string): Promise<TodoItem> { return action(id, 'done'); }
export async function cancelTodo(id: string): Promise<TodoItem> { return action(id, 'cancel'); }
async function action(id: string, name: string) {
  return parseTodo(await requestJson<unknown>(`/todos/${longString(id)}/${name}`, { method: 'POST' }));
}
function parseTodo(value: unknown): TodoItem {
  const r = objectValue(value);
  return {
    id: longString(r.id), title: textValue(r.title), summary: optionalText(r.summary),
    status: enumValue(r.status, ['OPEN', 'DONE', 'CANCELLED'] as const), priority: enumValue(r.priority, ['LOW', 'NORMAL', 'HIGH'] as const),
    assigneeType: enumValue(r.assigneeType, ['USER', 'ROLE', 'ORG', 'CUSTOMER'] as const),
    assigneeId: optionalId(r.assigneeId), assigneeCode: optionalText(r.assigneeCode),
    bizType: textValue(r.bizType), bizId: textValue(r.bizId), readAt: optionalText(r.readAt), openedAt: textValue(r.openedAt),
    closedAt: optionalText(r.closedAt), closeReason: r.closeReason == null ? undefined : enumValue(r.closeReason, ['MANUAL', 'AUTO_BIZ'] as const),
    closedByType: r.closedByType == null ? undefined : enumValue(r.closedByType, ['SYS_USER', 'CUSTOMER', 'SYSTEM'] as const),
    closedById: optionalId(r.closedById), closedExecutionReference: optionalText(r.closedExecutionReference)
  };
}
