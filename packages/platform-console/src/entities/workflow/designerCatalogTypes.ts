export type WorkflowDesignerCatalogScope = 'APP' | 'GLOBAL';

export type WorkflowDesignerCatalogReference = {
  metadataScope: WorkflowDesignerCatalogScope;
  code: string;
  version: number;
  displayName: string;
};

export type WorkflowDesignerCatalog = {
  nodeCapabilities: { nodeType: import('./types').WorkflowNodeType; mode?: 'SIGNAL' | 'DELAY' | 'UNTIL' | null; available: boolean; unavailableReason?: string | null }[];
  toolCapabilities: { capabilityCode: string; capabilityVersion: number; available: boolean; unavailableReason?: string | null }[];
  sandboxTemplates: WorkflowDesignerCatalogReference[];
  sandboxProfiles: WorkflowDesignerCatalogReference[];
  sandboxProviderRoutes: WorkflowDesignerCatalogReference[];
  loopReducerKeys: string[];
};
