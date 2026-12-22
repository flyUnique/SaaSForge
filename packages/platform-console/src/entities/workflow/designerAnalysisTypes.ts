import type { WorkflowTemplateDraftInput, WorkflowTemplateValidationError } from './types';

export type WorkflowDesignerField = {
  path: string;
  label: string;
  type: 'BOOLEAN' | 'NUMBER' | 'STRING' | 'OBJECT' | 'LIST';
  elementType?: string | null;
  required: boolean;
  nullable: boolean;
  description?: string | null;
  enumValues: unknown[];
};
export type WorkflowDesignerInputCandidate = Omit<
  WorkflowDesignerField,
  'label' | 'description' | 'enumValues'
> & {
  referenceKey?: string | null;
  sourceNodeKey: string;
  sourcePort?: string | null;
  available: boolean;
  reason?: string | null;
  argumentReference: boolean;
};
export type WorkflowDesignerPortContract = {
  portKey: string;
  fields: WorkflowDesignerField[];
  available: boolean;
  unavailableReason?: string | null;
};
export type WorkflowDesignerNodeContract = {
  runtimeAvailable?: boolean;
  runtimeUnavailableReason?: string | null;
  nodeKey: string;
  inputFields: WorkflowDesignerField[];
  outputPorts: WorkflowDesignerPortContract[];
  argumentsSchema: Record<string, unknown>;
  argumentFields: WorkflowDesignerField[];
  availableInputs: WorkflowDesignerInputCandidate[];
  inputAvailable: boolean;
  unavailableReason?: string | null;
  testModes: WorkflowDesignerTestMode[];
};
export type WorkflowDesignerEdgeContract = {
  edgeKey: string;
  sourceNodeKey: string;
  sourcePort: string;
  targetNodeKey: string;
  sourceFields: WorkflowDesignerField[];
  targetFields: WorkflowDesignerField[];
  available: boolean;
  runtimeAvailable: boolean;
  testModes: WorkflowDesignerTestMode[];
  unavailableReason?: string | null;
};
export type WorkflowDesignerAnalysisRequest = {
  flowCode: string;
  version: number;
  draft: WorkflowTemplateDraftInput;
};
export type WorkflowDesignerAnalysis = {
  templateId: string;
  flowCode: string;
  version: number;
  authoringDigest: string;
  revisionDigest: string;
  nativeConditionAvailable: boolean;
  nativeConditionUnavailableReason?: string | null;
  nodes: WorkflowDesignerNodeContract[];
  edges: WorkflowDesignerEdgeContract[];
  diagnostics: WorkflowTemplateValidationError[];
};
export type WorkflowDesignerTestMode = 'CONDITION' | 'ARGUMENTS' | 'MAPPING' | 'SAMPLE_OUTPUT' | 'TOOL';
export type WorkflowDesignerNodeTestRequest = WorkflowDesignerAnalysisRequest & {
  mode: WorkflowDesignerTestMode;
  nodeKey?: string;
  edgeKey?: string;
  sampleInput: Record<string, unknown>;
  idempotencyKey?: string;
};
export type WorkflowDesignerNodeTestResult = {
  mode: WorkflowDesignerTestMode;
  status: 'SUCCEEDED' | 'UNSUPPORTED' | 'QUEUED' | 'FAILED';
  templateId: string;
  authoringDigest: string;
  nodeKey?: string;
  edgeKey?: string;
  jobId?: string;
  output: Record<string, unknown>;
  selectedPorts: string[];
  diagnostics: WorkflowTemplateValidationError[];
  unavailableReason?: string;
};
