declare module '@univerjs/preset-sheets-core' {
  type UniverRange = {
    startRow: number;
    startColumn: number;
    endRow: number;
    endColumn: number;
  };

  export type ISetSelectionsOperationParams = {
    subUnitId?: string;
    selections?: Array<{
      range: UniverRange;
      primary?: unknown;
    }>;
  };

  export const CalculationMode: { NO_CALCULATION: number };
  export const AddWorksheetMergeCommand: { id: string };
  export const RemoveWorksheetMergeCommand: { id: string };
  export const SetActivateCellEditOperation: { id: string };
  export const SetColWidthCommand: { id: string };
  export const SetFrozenCommand: { id: string };
  export const SetRangeValuesCommand: { id: string };
  export const SetRangeValuesMutation: { id: string };
  export const SetRowHeightCommand: { id: string };
  export const SetSelectionsOperation: { id: string };
  export const ScrollToCellCommand: { id: string };
  export const SelectRangeCommand: { id: string };
  export function UniverSheetsCorePreset(options: object): unknown;
}

declare module '@univerjs/preset-sheets-core/locales/zh-CN' {
  const zhCN: Record<string, unknown>;
  export default zhCN;
}

declare module '@univerjs/core/lib/facade' {
  type UniverWorksheet = {
    getSheetId(): string;
    getMergedRanges(): unknown[];
  };

  type UniverSheetFacade = {
    worksheet: UniverWorksheet;
  };

  type UniverWorkbookFacade = {
    getSheetBySheetId(sheetId: string): UniverWorksheet | null | undefined;
    setActiveSheet(sheetId: string): UniverWorksheet;
    setEditable(value: boolean): UniverWorkbookFacade;
    isCellEditing(): boolean;
  };

  type UniverApi = {
    readonly Event: { readonly LifeCycleChanged: 'LifeCycleChanged' };
    addEvent(event: 'LifeCycleChanged', listener: (event: { stage: number }) => void): { dispose(): void };
    createWorkbook(workbook: Record<string, unknown>): UniverWorkbookFacade;
    executeCommand(commandId: string, params?: object): Promise<boolean>;
    getActiveSheet(): UniverSheetFacade | null | undefined;
    getActiveWorkbook(): UniverWorkbookFacade | null | undefined;
    getCurrentLifecycleStage(): number;
    onBeforeCommandExecute(listener: (command: Readonly<{ id: string }>) => void): { dispose(): void };
    onCommandExecuted(listener: (command: Readonly<{ id: string; params?: object }>, options?: { fromFormula?: boolean }) => void): { dispose(): void };
    syncExecuteCommand(commandId: string, params?: object): boolean;
  };

  export const FUniver: {
    newAPI(univer: unknown): UniverApi;
  };
}
