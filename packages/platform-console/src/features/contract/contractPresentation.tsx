import { Tag } from 'antd';
import type {
  ContractInstance, ContractInstanceStatus, ContractTemplateStatus, ContractTemplateVersionStatus, EsignFlow, EsignFlowStatus
} from '../../entities/contract/types';

export const templateLabels: Record<ContractTemplateStatus | ContractTemplateVersionStatus, string> = {
  ACTIVE: '已启用', DISABLED: '已停用', DRAFT: '草稿', VALIDATED: '校验通过',
  PUBLISHED: '已发布', RETIRED: '已退役', REJECTED: '已驳回'
};

export function templateStatusTag(value: keyof typeof templateLabels) {
  const color = value === 'ACTIVE' || value === 'PUBLISHED' ? 'success'
    : value === 'VALIDATED' ? 'processing' : value === 'REJECTED' ? 'error' : 'default';
  return <Tag title={value} color={color}>{templateLabels[value]}</Tag>;
}

export const statusLabels: Record<ContractInstanceStatus | EsignFlow['status'] | EsignFlow['signers'][number]['status'], string> = {
  PREPARING: '准备中', GENERATED: '已生成', SIGNING: '签署中', SIGNED: '已签署', SIGN_REJECTED: '已拒签',
  SIGN_EXPIRED: '签署已过期', CANCELLED: '已取消', FAILED: '失败', SIGN_URL_READY: '签署链接已就绪',
  COMPLETED_PENDING_ARCHIVE: '已签署，待归档', COMPLETED: '已完成', REJECTED: '已拒签', EXPIRED: '已过期',
  PENDING: '待签署', SKIPPED: '已跳过'
};

export function statusTag(value: keyof typeof statusLabels) {
  const color = value === 'SIGNED' || value === 'COMPLETED'
    ? 'success'
    : ['FAILED', 'SIGN_REJECTED', 'SIGN_EXPIRED', 'CANCELLED', 'REJECTED', 'EXPIRED'].includes(value)
      ? 'error'
      : 'processing';
  return <Tag color={color} title={value}>{statusLabels[value]}</Tag>;
}

export function isSignedButArchivePending(instance?: ContractInstance) {
  return instance?.status === 'SIGNED'
    && instance.latestSigningAttempt?.status === 'COMPLETED_PENDING_ARCHIVE'
    && !instance.signedFileCode;
}

export function isFailedSigningAttempt(status?: EsignFlowStatus) {
  return status ? ['FAILED', 'REJECTED', 'EXPIRED', 'CANCELLED'].includes(status) : false;
}

export function esignSignerName(signer: EsignFlow['signers'][number]) {
  return signer.organizationName || signer.name || signer.operatorName || '-';
}

export function providerSmsNoticeText(status?: EsignFlow['signers'][number]['providerSmsNoticeStatus']) {
  switch (status) {
    case 'ACCEPTED':
      return '供应商已接受短信通知';
    case 'FAILED':
      return '供应商短信通知失败';
    case 'UNKNOWN':
      return '供应商短信通知状态未知';
    case 'NOT_REQUESTED':
      return '未请求供应商短信通知';
    default:
      return '未请求供应商短信通知';
  }
}
