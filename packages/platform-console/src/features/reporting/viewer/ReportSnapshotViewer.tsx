import type { ReactNode } from 'react';
import type { ReportWorkbookViewDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import { ReportRendererHost } from '../renderer/ReportRendererHost';
import type { ReportRegionPageLoader, ReportSlotPageLoader, ReportSnapshotCommands } from '../renderer/ReportRendererRegistry';
import type { WorkbookViewerOptions } from './WorkbookViewerOptions';
import { SpreadsheetViewer } from './SpreadsheetViewer';

export function ReportSnapshotViewer({ definition, snapshot, revisionNo, commands, toolbar, showReportName, loadTablePage, loadRegionPage, allowWorkbookExport = true, workbookOptions }: {
  definition?: ReportWorkbookViewDefinition;
  snapshot: ReportSnapshotView;
  revisionNo?: number;
  commands: ReportSnapshotCommands;
  toolbar?: ReactNode;
  showReportName?: boolean;
  loadTablePage: ReportSlotPageLoader;
  loadRegionPage?: ReportRegionPageLoader;
  allowWorkbookExport?: boolean;
  workbookOptions?: WorkbookViewerOptions;
}) {
  if (snapshot.presentation?.viewType !== 'CUSTOM') {
    return definition === undefined
      ? <p role="alert">工作簿定义不可用</p>
      : <SpreadsheetViewer toolbar={toolbar} showReportName={showReportName} definition={definition} snapshot={snapshot} revisionNo={revisionNo} loadTablePage={loadTablePage} loadRegionPage={loadRegionPage} allowExport={allowWorkbookExport} options={workbookOptions} />;
  }
  return <ReportRendererHost snapshot={snapshot} revisionNo={revisionNo} definition={definition} commands={commands} loadTablePage={loadTablePage} loadRegionPage={loadRegionPage} allowWorkbookExport={allowWorkbookExport} />;
}
