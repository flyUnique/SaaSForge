import { ApiError, StaleAuthSessionError } from '../../shared/api/httpClient';
import type { ImDelivery, ImMember } from '../../entities/im/messages';

export function imError(error: unknown): string {
  if (error instanceof ApiError) return `${error.message}${error.code ? ` (${error.code})` : ''}`;
  return error instanceof Error ? error.message : '请求失败，请重试';
}
export function imDenied(error: unknown) {
  return error instanceof ApiError && ([401, 403, 404].includes(error.status ?? 0)
    || ['IM_MEMBERSHIP_REQUIRED', 'IM_PERMISSION_DENIED', 'IM_TENANT_NOT_ENABLED', 'IM_IDENTITY_UNAVAILABLE'].includes(error.code ?? ''));
}
export function imAborted(error: unknown) {
  return error instanceof StaleAuthSessionError || (error instanceof DOMException && error.name === 'AbortError');
}
export function memberLabel(member: ImMember): string {
  return member.displayName ?? '成员姓名暂不可用';
}
export function senderLabel(id: string | null, members: ReadonlyMap<string, ImMember>, role: string): string {
  if (role === 'BOT') return 'Agent';
  if (role === 'SYSTEM') return '系统';
  const member = id ? members.get(id) : undefined;
  return member ? memberLabel(member) : '成员信息尚未加载';
}

export const imDispatchLabels: Record<string, string> = { QUEUED: '排队中', ACTIVE: '执行中', CLAIMED: '处理中', COMPLETE: '处理完成', FAILED: '处理失败', CANCELLED: '已取消', WAITING_APPROVAL: '等待审批', CANCEL_REQUESTED: '已请求取消', SUCCEEDED: '运行成功，投递另行确认', RUNNING: '运行中' };
export const imDeliveryLabels: Record<ImDelivery['state'], string> = { PENDING: '待投递', CLAIMED: '投递中', ACCEPTED: '接收方已接受', RETRYABLE: '投递失败，可重试', REJECTED: '接收方拒绝', UNKNOWN: '接受结果未知', HELD: '暂存未投递' };
