import type {
  ContractBusinessSignerPayload,
  ContractInstanceStatus,
  ContractSignerDefinition,
  ContractSignFieldDefinition,
  ContractTemplateSigningPolicy,
  EsignFlow,
  EsignFlowSigner
} from '../../../packages/platform-console/src/entities/contract/types';
import type { createFilesDemo } from './files';
import { renderContract } from './contractPreview';
import { createShareSession } from './sharing';
import { MockFailure, record, type Fields } from './runtime';

export type SigningPreview = {
  contractNo: string;
  title: string;
  role: string;
  organization?: string;
  operator: string;
  variables: Fields;
  expiresAt: string;
};

export function freezeSigners(
  schema: ContractSignerDefinition[],
  parties: ContractBusinessSignerPayload[],
  organization: Fields,
  operator: Fields
) {
  return schema
    .map(({ source, signerKey, signerRole, signOrder, required, allowedSignerTypes }) => {
      const role = { source, signerKey, signerRole, signOrder, required };
      if (source === 'OUR_SIDE')
        return {
          ...role,
          signerType: allowedSignerTypes.includes('ORGANIZATION') ? ('ORGANIZATION' as const) : allowedSignerTypes[0],
          signerName: String(operator.signerName),
          organizationName: String(organization.entityName)
        };
      const { name, signerType, organizationName } = record(parties, (party) => party.signerKey === signerKey);
      if (!name?.trim() || !allowedSignerTypes.includes(signerType))
        throw new MockFailure('请核对签署人 ' + signerRole);
      // Only capture what the console displays, never copy the debug contact fields.
      return { ...role, signerType, signerName: name, organizationName };
    })
    .sort((a, b) => a.signOrder - b.signOrder);
}

export function signingFlow(contract: Fields, next: () => string): EsignFlow {
  const snapshot = contract.signerSnapshot as ReturnType<typeof freezeSigners>;
  const signers = snapshot.map<EsignFlowSigner>(({ signerName, source, ...party }) => ({
    ...party,
    signerId: next(),
    status: 'PENDING',
    name: party.signerType === 'PERSON' ? signerName : undefined,
    operatorName: signerName,
    refType: source === 'OUR_SIDE' ? 'CONTRACT_SIGNER_PROFILE' : undefined,
    refId: source === 'OUR_SIDE' ? String(contract.signerProfileId) : undefined
  }));
  return {
    flowId: next(),
    flowNo: 'ES-' + contract.id,
    provider: 'ESIGNBAO',
    bizType: 'CONTRACT_INSTANCE',
    bizId: String(contract.id),
    sourceFileCode: String(contract.generatedFileCode),
    status: 'SIGNING',
    signMode: (contract.signingPolicySnapshot as ContractTemplateSigningPolicy).signMode,
    signers,
    signFields: (contract.signFieldSnapshot as ContractSignFieldDefinition[]).map((field) => {
      const signer = record(signers, (item) => item.signerKey === field.signerKey);
      const action = field.actionsBySignerType[signer.signerType];
      if (!action) throw new MockFailure('签署区域不支持当前签署人类型');
      return { ...field, fieldId: next(), signerId: signer.signerId, action };
    })
  };
}

export function closeSigningLinks(flow: EsignFlow, status: 'SKIPPED' | 'CANCELLED' | 'EXPIRED') {
  for (const signer of flow.signers) {
    if (signer.status === 'SIGN_URL_READY' || signer.status === 'PENDING') signer.status = status;
    delete signer.signUrl;
    delete signer.signUrlExpiresAt;
  }
}

// Invitation tokens only address the originating tab. No provider or browser storage.
export function createSigningInvitations(files: ReturnType<typeof createFilesDemo>) {
  const invitations = createShareSession('signing-');
  const pending = new Map<string, () => void>();

  function invite(contract: Fields, flow: EsignFlow) {
    const id = flow.bizId;
    const policy = contract.signingPolicySnapshot as ContractTemplateSigningPolicy;
    const expiresAt = new Date(Date.now() + (policy.signDeadlineDays ?? 7) * 86400000).toISOString();
    const document = {
      contractNo: String(contract.contractNo),
      title: String(contract.templateName),
      variables: contract.variableSnapshot as Fields,
      expiresAt
    };
    const required = flow.signers.filter((signer) => signer.required);
    flow.expiresAt = expiresAt;
    function transition(status: ContractInstanceStatus, flowStatus: EsignFlow['status'], at: string) {
      flow.status = flowStatus;
      Object.assign(contract, {
        status,
        versionNo: String(Number(contract.versionNo) + 1),
        updatedAt: at,
        latestSigningAttempt: { status: flowStatus }
      });
    }
    function refresh() {
      if (flow.status === 'COMPLETED_PENDING_ARCHIVE' && flow.completedAt) {
        if (Date.now() < Date.parse(flow.completedAt) + 2500) return;
        const archivedAt = new Date().toISOString();
        const signedFileCode = 'signed-' + id;
        files.add(signedFileCode, document.contractNo + '-signed.pdf', () =>
          renderContract(document.title, document.variables, {
            fields: contract.signFieldSnapshot as ContractSignFieldDefinition[],
            signers: flow.signers
          })
        );
        Object.assign(flow, { signedFileCode, archivedAt });
        contract.signedFileCode = signedFileCode;
        transition('SIGNED', 'COMPLETED', archivedAt);
        pending.delete(id);
      } else if (contract.status !== 'SIGNING') {
        pending.delete(id);
      } else if (Date.now() >= Date.parse(expiresAt)) {
        closeSigningLinks(flow, 'EXPIRED');
        transition('SIGN_EXPIRED', 'EXPIRED', expiresAt);
        pending.delete(id);
      }
    }
    function activate() {
      const waiting = flow.signers.filter((signer) => signer.status === 'PENDING');
      if (flow.signMode === 'PARALLEL') return waiting.forEach(issue);
      const nextOrder = waiting[0]?.signOrder;
      if (!nextOrder || required.some((signer) => (signer.signOrder ?? 0) < nextOrder && signer.status !== 'SIGNED'))
        return;
      waiting.filter((signer) => signer.signOrder === nextOrder).forEach(issue);
    }
    function issue(signer: EsignFlowSigner) {
      const preview: SigningPreview = {
        ...document,
        role: signer.signerRole,
        organization: signer.organizationName,
        operator: signer.operatorName ?? signer.name ?? signer.signerRole
      };
      function check() {
        refresh();
        if (contract.status !== 'SIGNING' || flow.status !== 'SIGNING' || signer.status !== 'SIGN_URL_READY')
          throw new MockFailure('签署链接已失效', 410);
        return preview;
      }
      const token = invitations.publish(signer.signerId, check, ({ action, reason }) => {
        check();
        const at = new Date().toISOString();
        if (action === 'sign') {
          signer.signedAt = at;
          signer.status = 'SIGNED';
        } else if (action === 'reject' && typeof reason === 'string' && reason.trim() && reason.length <= 200) {
          Object.assign(signer, { status: 'REJECTED', rejectedAt: at, rejectReason: reason.trim() });
        } else throw new MockFailure('请确认签署或填写拒签原因');
        delete signer.signUrl;
        delete signer.signUrlExpiresAt;
        if (signer.required && signer.status === 'REJECTED') {
          flow.rejectedAt = at;
          closeSigningLinks(flow, 'SKIPPED');
          transition('SIGN_REJECTED', 'REJECTED', at);
          pending.delete(id);
        } else if (required.length && required.every((person) => person.status === 'SIGNED')) {
          flow.completedAt = at;
          closeSigningLinks(flow, 'SKIPPED');
          transition('SIGNED', 'COMPLETED_PENDING_ARCHIVE', at);
        } else {
          activate();
        }
        return signer.status;
      });
      signer.status = 'SIGN_URL_READY';
      signer.signUrl = new URL('./signing.html#' + token, location.href).href;
      signer.signUrlExpiresAt = expiresAt;
    }
    activate();
    pending.set(id, refresh);
  }
  return {
    invite,
    refresh: () => pending.forEach((check) => check()),
    close() {
      pending.clear();
      invitations.close();
    }
  };
}
