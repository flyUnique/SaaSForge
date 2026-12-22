declare module '@univerjs/presets' {
  export type ICommandInfo = {
    id: string;
    params?: unknown;
  };

  export type IStyleData = Record<string, unknown>;

  export type IWorkbookData = Record<string, unknown>;

  export const BooleanNumber: {
    TRUE: number;
    FALSE: number;
  };

  export const BorderStyleTypes: {
    NONE: string;
    THIN: string;
    MEDIUM: string;
    THICK: string;
  };

  export const CellValueType: {
    NUMBER: number;
    BOOLEAN: number;
    STRING: number;
  };

  export const HorizontalAlign: {
    LEFT: string;
    CENTER: string;
    RIGHT: string;
  };

  export const LocaleType: {
    ZH_CN: string;
  };

  export enum LifecycleStages {
    Starting = 0,
    Ready = 1,
    Rendered = 2,
    Steady = 3
  }

  export const VerticalAlign: {
    TOP: string;
    MIDDLE: string;
    BOTTOM: string;
  };

  type UniverWorksheet = {
    getSheetId(): string;
    getMergedRanges(): unknown[];
  };

  type UniverSheetFacade = {
    worksheet: UniverWorksheet;
  };

  type UniverWorkbookFacade = {
    getSheetBySheetId(sheetId: string): UniverWorksheet | null | undefined;
    setEditable(value: boolean): UniverWorkbookFacade;
    isCellEditing(): boolean;
  };

  type UniverApi = {
    readonly Event: { readonly LifeCycleChanged: 'LifeCycleChanged' };
    addEvent(event: 'LifeCycleChanged', listener: (event: { stage: LifecycleStages }) => void): { dispose(): void };
    createWorkbook(workbook: Partial<IWorkbookData>): UniverWorkbookFacade;
    executeCommand(commandId: string, params?: object): Promise<boolean>;
    getActiveSheet(): UniverSheetFacade | null | undefined;
    getActiveWorkbook(): UniverWorkbookFacade | null | undefined;
    getCurrentLifecycleStage(): LifecycleStages;
    onCommandExecuted(listener: (command: Readonly<ICommandInfo>, options?: { fromFormula?: boolean }) => void): { dispose(): void };
    syncExecuteCommand(commandId: string, params?: object): boolean;
  };

  export function createUniver(options: object): {
    univer: { dispose(): void };
    univerAPI: UniverApi;
  };
}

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
