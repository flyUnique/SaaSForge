export type ReportRendererCapability = 'SCREEN' | 'PRINT' | 'PDF' | 'IMAGE';

export type ReportRendererSlotContract = {
  slotKey: string;
  slotType: 'SCALAR' | 'TABLE' | 'CELL_RANGE' | 'CHART';
};

export type ReportRendererCatalogItem = {
  rendererKey: string;
  contractVersion: string;
  displayName: string;
  description?: string | null;
  requiredSlots: ReportRendererSlotContract[];
  optionalSlots: ReportRendererSlotContract[];
  capabilities: ReportRendererCapability[];
  configSchema: Record<string, unknown>;
  defaultConfig: Record<string, unknown>;
};
