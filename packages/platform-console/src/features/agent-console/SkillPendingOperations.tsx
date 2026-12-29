import { Alert, Button } from 'antd';
import { useReducer, useState, type RefObject } from 'react';
import type { ConsoleRefresh } from './useAgentConsoleData';
import type { SkillOperationIntent } from '../../entities/agent/types';
import { useFeedback } from '../../shared/design/useFeedback';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import { canWriteSkillScope } from './skillAccess';
import { missingSkillOperation, pendingSkillOperations, reconcileSkillOperation, skillActionNames } from './skillOperations';

export function SkillPendingOperations({ refresh, result }: {
  refresh: (change?: ConsoleRefresh) => Promise<void>;
  result: RefObject<HTMLElement>;
}) {
  const auth = useAuth();
  const canRead = usePermission(['agent:skill:read']);
  const manage = usePermission(['agent:skill:manage']);
  const publish = usePermission(['agent:skill:publish']);
  const security = usePermission(['agent:skill:security-retire']);
  const remove = usePermission(['agent:skill:delete']);
  const rights = { ABANDON: manage, RETIRE: publish, SECURITY_RETIRE: security, DELETE_EMPTY: remove };
  const { message } = useFeedback();
  const requests = useRequestEpoch();
  const [checking, setChecking] = useState<string>();
  const { group, remember, focusResult } = useActionGroupFocus(Boolean(checking));
  const [, readPending] = useReducer(n => n + 1, 0);
  if (!canRead) return null;
  let pending;
  try {
    pending = pendingSkillOperations();
  } catch (cause) {
    return <SessionRecoveryWarning cause={cause} onRetry={readPending} disabled={!!checking} />;
  }
  async function check(intent: SkillOperationIntent) {
    const current = requests.begin('lookup');
    setChecking(intent.idempotencyKey);
    try {
      const receipt = await reconcileSkillOperation(intent);
      if (!current()) return;
      focusResult(() => result.current);
      void message.success(`已确认${skillActionNames[receipt.action]}，操作 ID ${receipt.operationId}`);
      const change = receipt.status === 'DELETED' ? { deletedKey: intent.definitionId } : undefined;
      await refresh(change).catch(() => { if (current()) void message.warning('请刷新列表查看最新状态。'); });
    } catch (error) {
      if (current()) void message.warning(missingSkillOperation(error)
        ? '暂未查到回执，请稍后再查，或打开原目录重新检查。' : '暂时无法核对操作，请稍后重试。');
    } finally {
      if (current()) setChecking(undefined);
    }
  }
  return <div {...group}>{pending.filter(item => rights[item.action] && canWriteSkillScope(auth, item.metadataScope))
    .map(item => <Alert key={item.idempotencyKey} type="warning" showIcon
      message={`Skill 目录 ${item.definitionId}${item.releaseId ? ' · 版本 ID ' + item.releaseId : ''} 的${skillActionNames[item.action]}结果待核对`}
      action={<Button loading={checking === item.idempotencyKey} disabled={Boolean(checking)}
        onClick={event => { remember(event.currentTarget); void check(item); }}>查询操作结果</Button>} />)}</div>;
}
