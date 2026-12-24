import { MockFailure, type Fields } from './runtime';

export function pendingApproval(approvalId: string, runId: string, capabilityCode: string, args: Fields) {
  const approval = {
    approvalId,
    runId,
    stepId: runId + '1',
    toolCallId: runId + '2',
    asyncJobId: runId + '3',
    mode: 'SINGLE',
    riskLevel: 'BUSINESS_MUTATION',
    frozenArgumentDigest: 'demo-' + approvalId,
    status: 'PENDING',
    requiredDecisionCount: 1,
    acceptedDecisionCount: 0,
    expiresAt: new Date(Date.now() + 3600000).toISOString(),
    createdAt: new Date().toISOString(),
    consumedAt: null,
    terminalAt: null as string | null,
    versionNo: '0'
  };
  const decisions: Fields[] = [];
  const detail = { approval, decisions };
  function preview() {
    const canDecide = approval.status === 'PENDING' && Date.parse(approval.expiresAt) > Date.now();
    return {
      detail,
      capabilityCode,
      capabilityVersion: 1,
      requesterType: 'SYS_USER',
      requesterId: '1002',
      arguments: args,
      argumentsAvailable: true,
      previewTruncated: false,
      canDecide,
      decisionUnavailableReason: canDecide ? null : 'APPROVAL_NOT_PENDING'
    };
  }
  function decide(decision: unknown, reason: unknown) {
    if (!['APPROVE', 'REJECT'].includes(String(decision)) || !String(reason ?? '').trim())
      throw new MockFailure('请填写审批意见');
    if (decisions.some((d) => d.decision === decision && d.safeReason === reason))
      return { detail, changed: false, idempotentReplay: true };
    if (!preview().canDecide) throw new MockFailure('审批已结束', 409);
    const time = new Date().toISOString();
    decisions.push({
      decisionId: approvalId + '1',
      approvalId,
      decisionEventId: crypto.randomUUID(),
      decisionSlot: 1,
      decision,
      actorType: 'SYS_USER',
      actorId: '1001',
      safeReason: reason,
      decidedAt: time
    });
    Object.assign(approval, {
      status: decision === 'APPROVE' ? 'APPROVED' : 'REJECTED',
      acceptedDecisionCount: decision === 'APPROVE' ? 1 : 0,
      terminalAt: time,
      versionNo: '1'
    });
    return { detail, changed: true, idempotentReplay: false };
  }
  return { preview, detail, decide };
}
