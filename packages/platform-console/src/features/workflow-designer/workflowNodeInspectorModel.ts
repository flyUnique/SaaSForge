import type { WorkflowDesignerNodeContract } from '../../entities/workflow/designerAnalysisTypes';
import type { WorkflowFieldDraft } from './WorkflowParameterEditor';
import type { WorkflowDesignerCatalog } from '../../entities/workflow/designerCatalogTypes';
import type {
  AgentCapability,
  AgentDefinitionSummary,
  AgentReleaseDetail
} from '../../entities/agent/types';
import type { WorkflowDesignerNode } from './workflowDesignerModel';

export type WorkflowNodeCategory = 'control' | 'human' | 'automation' | 'ai';

export type WorkflowNodeAvailability = 'available' | 'runtime-disabled';

export type WorkflowNodeSummaryItem = {
  label: string;
  value: string;
};

export type WorkflowNodeInspectorCatalog = WorkflowDesignerCatalog & {
  agentDefinitions?: AgentDefinitionSummary[];
  agentReleasesByDefinitionId?: Record<string, AgentReleaseDetail[]>;
  agentCapabilities?: AgentCapability[];
};

export type WorkflowNodeInspectorProps = {
  node: WorkflowDesignerNode;
  editable: boolean;
  contract?: WorkflowDesignerNodeContract;
  nodeNames?: Record<string, string>;
  onFocusNode?: (nodeKey: string) => void;
  fieldDrafts?: Record<string, WorkflowFieldDraft>;
  onFieldDraftChange?: (field: string, draft: WorkflowFieldDraft | undefined) => void;
  catalog?: WorkflowNodeInspectorCatalog;
  onChange: (patch: Partial<WorkflowDesignerNode>) => void;
  onRemovePort?: (portKey: string) => void;
};
