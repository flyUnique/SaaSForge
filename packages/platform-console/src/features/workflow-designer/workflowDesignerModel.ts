import type {
  WorkflowFlowMode,
  WorkflowGraphEdge,
  WorkflowNodeType,
  WorkflowOwnerType,
  WorkflowTemplateScope,
  WorkflowTemplateStatus
} from '../../entities/workflow/types';

export type WorkflowDesignerPoint = {
  x: number;
  y: number;
};

export type WorkflowDesignerSize = {
  width: number;
  height: number;
};

export type WorkflowDesignerPortDirection = 'input' | 'output';

export type WorkflowDesignerPort = {
  portKey: string;
  label: string;
  direction: WorkflowDesignerPortDirection;
};

export type WorkflowDesignerNode = {
  nodeKey: string;
  nodeName: string;
  nodeType: WorkflowNodeType;
  ownerType: WorkflowOwnerType;
  viewCode: string;
  sortNo: number;
  required: boolean;
  ports: WorkflowDesignerPort[];
  nextRules: Record<string, unknown>;
  actionSchema: Record<string, unknown>;
  config: Record<string, unknown>;
  extension: Record<string, unknown>;
  position: WorkflowDesignerPoint;
  size: WorkflowDesignerSize;
};

export type WorkflowDesignerEdge = WorkflowGraphEdge;

export type WorkflowDesignerDocument = {
  metadataScope: WorkflowTemplateScope;
  flowCode: string;
  flowName: string;
  flowMode: WorkflowFlowMode;
  version: number;
  status: WorkflowTemplateStatus;
  nodes: WorkflowDesignerNode[];
  edges: WorkflowDesignerEdge[];
  limits: Record<string, unknown>;
  designerPayload?: Record<string, unknown>;
};

export type WorkflowDesignerSelection =
  | { type: 'node'; nodeKey: string }
  | { type: 'edge'; edgeKey: string }
  | { type: 'none' };

export type WorkflowDesignerFocusRequest = {
  requestId: number;
  selection: WorkflowDesignerSelection;
  field?: string;
};

export type WorkflowDesignerDiagnosticSeverity = 'error' | 'warning';

export type WorkflowDesignerDiagnostic = {
  code: string;
  message: string;
  severity: WorkflowDesignerDiagnosticSeverity;
  nodeKey?: string;
  edgeKey?: string;
  field?: string;
};

export type WorkflowUnavailableNodeTypes = Partial<Record<WorkflowNodeType, string>>;
