import { internalId as validateInternalId } from './strictValues';
import { internalId } from './strictValues';
import type {
  WorkflowDesignerAnalysis,
  WorkflowDesignerAnalysisRequest,
  WorkflowDesignerEdgeContract,
  WorkflowDesignerField,
  WorkflowDesignerInputCandidate,
  WorkflowDesignerNodeContract,
  WorkflowDesignerNodeTestRequest,
  WorkflowDesignerNodeTestResult,
  WorkflowDesignerTestMode
} from '../../entities/workflow/designerAnalysisTypes';
import { requestJson } from './httpClient';
import {
  workflowTemplateArray as array,
  workflowTemplateBoolean as boolean,
  workflowTemplateEnum as enumValue,
  workflowTemplateObject as object,
  workflowTemplateOptionalText as optionalText,
  workflowTemplatePositiveInteger as positiveInteger,
  workflowTemplateText as text
} from './workflowApiParsing';
import { parseWorkflowTemplateValidationError } from './workflowTemplateApi';

const testModes: WorkflowDesignerTestMode[] = ['CONDITION', 'ARGUMENTS', 'MAPPING', 'SAMPLE_OUTPUT', 'TOOL'];
const fieldTypes: WorkflowDesignerField['type'][] = [
  'BOOLEAN',
  'NUMBER',
  'STRING',
  'OBJECT',
  'LIST'
];

export async function analyzeWorkflowDesigner(
  request: WorkflowDesignerAnalysisRequest
): Promise<WorkflowDesignerAnalysis> {
  return parseWorkflowDesignerAnalysis(
    await requestJson<unknown>('/workflows/designer/analysis', {
      method: 'POST',
      body: JSON.stringify(request)
    })
  );
}
export async function testWorkflowDesignerNode(
  request: WorkflowDesignerNodeTestRequest
): Promise<WorkflowDesignerNodeTestResult> {
  return parseWorkflowDesignerNodeTest(
    await requestJson<unknown>('/workflows/designer/node-tests', {
      method: 'POST',
      body: JSON.stringify(request)
    })
  );
}
export async function getWorkflowDesignerNodeTest(
  jobId: string
): Promise<WorkflowDesignerNodeTestResult> {
  return parseWorkflowDesignerNodeTest(
    await requestJson<unknown>(`/workflows/designer/node-tests/${encodeURIComponent(validateInternalId(jobId))}`)
  );
}
export function parseWorkflowDesignerAnalysis(value: unknown): WorkflowDesignerAnalysis {
  const raw = object(value);
  return {
    templateId: internalId(raw.templateId),
    flowCode: text(raw.flowCode),
    version: positiveInteger(raw.version),
    authoringDigest: text(raw.authoringDigest),
    revisionDigest: text(raw.revisionDigest),
    nativeConditionAvailable: boolean(raw.nativeConditionAvailable),
    nativeConditionUnavailableReason: optionalText(raw.nativeConditionUnavailableReason),
    nodes: array(raw.nodes).map(nodeContract),
    edges: array(raw.edges).map(edgeContract),
    diagnostics: array(raw.diagnostics).map(parseWorkflowTemplateValidationError)
  };
}
export function parseWorkflowDesignerNodeTest(value: unknown): WorkflowDesignerNodeTestResult {
  const raw = object(value);
  return {
    mode: enumValue(raw.mode, testModes),
    status: enumValue(raw.status, ['SUCCEEDED', 'UNSUPPORTED', 'QUEUED', 'FAILED']),
    templateId: internalId(raw.templateId),
    authoringDigest: text(raw.authoringDigest),
    nodeKey: optionalText(raw.nodeKey),
    edgeKey: optionalText(raw.edgeKey),
    jobId: raw.jobId == null ? undefined : internalId(raw.jobId),
    output: object(raw.output),
    selectedPorts: array(raw.selectedPorts).map(text),
    diagnostics: array(raw.diagnostics).map(parseWorkflowTemplateValidationError),
    unavailableReason: optionalText(raw.unavailableReason)
  };
}
function field(value: unknown): WorkflowDesignerField {
  const raw = object(value);
  return {
    path: text(raw.path),
    label: optionalText(raw.label)?.trim() || text(raw.path),
    type: enumValue(raw.type, fieldTypes),
    elementType: raw.elementType == null ? undefined : enumValue(raw.elementType, fieldTypes),
    required: boolean(raw.required),
    nullable: boolean(raw.nullable),
    description: optionalText(raw.description),
    enumValues: array(raw.enumValues)
  };
}
function inputCandidate(value: unknown): WorkflowDesignerInputCandidate {
  const raw = object(value);
  return {
    path: text(raw.path),
    referenceKey: optionalText(raw.referenceKey),
    sourceNodeKey: text(raw.sourceNodeKey),
    sourcePort: optionalText(raw.sourcePort),
    type: enumValue(raw.type, fieldTypes),
    elementType: raw.elementType == null ? undefined : enumValue(raw.elementType, fieldTypes),
    required: boolean(raw.required),
    nullable: boolean(raw.nullable),
    available: boolean(raw.available),
    argumentReference: boolean(raw.argumentReference),
    reason: optionalText(raw.reason)
  };
}
function nodeContract(value: unknown): WorkflowDesignerNodeContract {
  const raw = object(value);
  return {
    runtimeAvailable: raw.runtimeAvailable == null ? undefined : boolean(raw.runtimeAvailable),
    runtimeUnavailableReason: optionalText(raw.runtimeUnavailableReason),
    nodeKey: text(raw.nodeKey),
    inputFields: array(raw.inputFields).map(field),
    argumentFields: array(raw.argumentFields).map(field),
    argumentsSchema: object(raw.argumentsSchema),
    availableInputs: array(raw.availableInputs).map(inputCandidate),
    inputAvailable: boolean(raw.inputAvailable),
    unavailableReason: optionalText(raw.unavailableReason),
    testModes: array(raw.testModes).map((mode) => enumValue(mode, testModes)),
    outputPorts: array(raw.outputPorts).map((value) => {
      const port = object(value);
      return {
        portKey: text(port.portKey),
        fields: array(port.fields).map(field),
        available: boolean(port.available),
        unavailableReason: optionalText(port.unavailableReason)
      };
    })
  };
}
function edgeContract(value: unknown): WorkflowDesignerEdgeContract {
  const raw = object(value);
  return {
    edgeKey: text(raw.edgeKey),
    sourceNodeKey: text(raw.sourceNodeKey),
    sourcePort: text(raw.sourcePort),
    targetNodeKey: text(raw.targetNodeKey),
    sourceFields: array(raw.sourceFields).map(field),
    targetFields: array(raw.targetFields).map(field),
    available: boolean(raw.available),
    runtimeAvailable: boolean(raw.runtimeAvailable),
    testModes: array(raw.testModes).map((mode) => enumValue(mode, testModes)),
    unavailableReason: optionalText(raw.unavailableReason)
  };
}
