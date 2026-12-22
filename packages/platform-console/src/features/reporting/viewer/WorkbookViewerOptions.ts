export type WorkbookViewerOptions = {
  mode?: 'STANDARD' | 'EMBEDDED';
  showHeader?: boolean;
  showMetadata?: boolean;
  showTableSlots?: boolean;
  showSheetTabs?: boolean;
  showGridlines?: boolean;
  readingMode?: 'PAGED' | 'CONTINUOUS';
  activeSheetKey?: string;
  onActiveSheetChange?: (sheetKey: string) => void;
};
