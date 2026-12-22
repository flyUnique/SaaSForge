import { startFieldPathError, validStartCode, validStartVersion } from '../utils/workflowStartValidation';
import { requestJson } from './httpClient';
import * as wire from './wire';

const root = '/workflows/runs/manual';
const scalar = ['BOOLEAN', 'NUMBER', 'STRING'] as const;
const parseField = wire.record({
  path: wire.text, type: wire.oneOf([...scalar, 'LIST'] as const),
  elementType: wire.nullable(wire.oneOf(scalar)), required: wire.boolean, nullable: wire.boolean
});
const parsePreview = wire.record({
  appId: wire.id, appName: wire.text, tenantId: wire.id, tenantName: wire.nullable(wire.string), tenantCode: wire.text,
  flowCode: wire.text, flowName: wire.text, metadataScope: wire.oneOf(['APP', 'TENANT'] as const),
  version: wire.positiveInteger, confirmationDigest: wire.text, inputMode: wire.oneOf(['EMPTY', 'DECLARED'] as const),
  fields: wire.list(parseField),
  effects: wire.list(wire.oneOf(['AGENT', 'TOOL', 'SANDBOX', 'HTTP', 'SUB_WORKFLOW', 'APPROVAL', 'FORM'] as const))
});
const parseReceipt = wire.record({
  requestId: wire.text, runId: wire.id, flowCode: wire.text, version: wire.positiveInteger, startedAt: wire.webTime
});

export type WorkflowStartField = ReturnType<typeof parseField>;
export type WorkflowStartPreview = ReturnType<typeof parsePreview>;
export type WorkflowStartReceipt = ReturnType<typeof parseReceipt>;
export type WorkflowStartRequest = Pick<WorkflowStartPreview, 'flowCode' | 'version' | 'confirmationDigest'> & {
  requestId: string;
  input: Record<string, unknown>;
};

export async function previewWorkflowStart(flowCode: string) {
  if (!validStartCode(flowCode)) throw new wire.WireContractError('workflow start code');
  const result = parsePreview(await requestJson<unknown>(root + '/preview?' + new URLSearchParams({ flowCode })));
  if (result.flowCode !== flowCode || !validStartVersion(result.version) || !/^sha256:[a-f0-9]{64}$/.test(result.confirmationDigest)
      || (result.inputMode === 'EMPTY') !== (result.fields.length === 0) || startFieldPathError(result.fields)
      || result.fields.some(field => (field.type === 'LIST') !== (field.elementType !== null))) {
    throw new wire.WireContractError('workflow start preview');
  }
  return result;
}

export async function submitWorkflowStart(command: WorkflowStartRequest) {
  return checkedReceipt(await requestJson<unknown>(root, { method: 'POST', body: JSON.stringify(command) }), command);
}

export async function findWorkflowStart(command: Pick<WorkflowStartRequest, 'requestId' | 'flowCode' | 'version'>) {
  return checkedReceipt(await requestJson<unknown>(root + '/receipts/' + encodeURIComponent(command.requestId)), command);
}

function checkedReceipt(value: unknown, command: Pick<WorkflowStartRequest, 'requestId' | 'flowCode' | 'version'>) {
  const receipt = parseReceipt(value);
  if (receipt.requestId !== command.requestId || receipt.flowCode !== command.flowCode || receipt.version !== command.version) {
    throw new wire.WireContractError('workflow start receipt');
  }
  return receipt;
}
