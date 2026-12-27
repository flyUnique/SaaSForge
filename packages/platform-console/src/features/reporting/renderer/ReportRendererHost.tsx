import { Alert, Button } from 'antd';
import { useEffect, useState, type ReactNode } from 'react';

import type { ReportWorkbookViewDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportRepeatRegionView, ReportSlotView, ReportSnapshotView, ReportTableView } from '../../../entities/reporting/snapshotTypes';
import { SpreadsheetViewer } from '../viewer/SpreadsheetViewer';
import { ReportRendererErrorBoundary } from './ReportRendererErrorBoundary';
import type { ReportRendererRegistration, ReportRendererSlotAccessor, ReportRegionPageLoader, ReportSlotPageLoader, ReportSnapshotCommands } from './ReportRendererRegistry';
import { createDefaultReportRendererRegistry, ReportRendererRegistry } from './ReportRendererRegistry';

export type ReportRendererHostProps = { snapshot: ReportSnapshotView; revisionNo?: number; definition?: ReportWorkbookViewDefinition; registry?: ReportRendererRegistry; commands: ReportSnapshotCommands; loadTablePage?: ReportSlotPageLoader; loadRegionPage?: ReportRegionPageLoader; mode?: 'snapshot' | 'preview'; allowWorkbookExport?: boolean; };

export function ReportRendererHost({ snapshot, revisionNo, definition, registry = createDefaultReportRendererRegistry(), commands, loadTablePage, loadRegionPage, mode = 'snapshot', allowWorkbookExport = true }: ReportRendererHostProps) {
  const [workbookConsentIdentity, setWorkbookConsentIdentity] = useState<string>();
  const presentation = snapshot.presentation;
  const rendererIdentity = presentation?.viewType === 'CUSTOM' ? `${presentation.rendererKey}:${presentation.rendererContractVersion}` : 'WORKBOOK';
  const rendererInstanceIdentity = `${snapshot.id}:${rendererIdentity}`;
  useEffect(() => setWorkbookConsentIdentity(undefined), [rendererInstanceIdentity]);
  if (presentation?.viewType !== 'CUSTOM') {
    return definition === undefined ? <Alert type="error" showIcon message="工作簿定义不可用" /> : <SpreadsheetViewer definition={definition} snapshot={snapshot} revisionNo={revisionNo} mode={mode} loadTablePage={loadTablePage} loadRegionPage={loadRegionPage} allowExport={allowWorkbookExport} />;
  }
  const registration = presentation?.viewType === 'CUSTOM' ? registry.get(presentation.rendererKey, presentation.rendererContractVersion) : undefined;
  const mismatch = registration === undefined ? '本地未注册该 Renderer' : requiredSnapshotSlotMismatch(registration, snapshot);
  const workbook = workbookConsentIdentity === rendererInstanceIdentity && definition !== undefined ? <SpreadsheetViewer definition={definition} snapshot={snapshot} revisionNo={revisionNo} mode={mode} loadTablePage={loadTablePage} loadRegionPage={loadRegionPage} allowExport={allowWorkbookExport} /> : undefined;
  if (registration === undefined || mismatch !== undefined) return <RendererFallback identity={rendererIdentity} detail={mismatch ?? '本地未注册该 Renderer'} onShowWorkbook={definition === undefined ? undefined : () => setWorkbookConsentIdentity(rendererInstanceIdentity)} workbook={workbook} />;
  const Renderer = registration.component;
  return <ReportRendererErrorBoundary key={rendererInstanceIdentity} fallback={() => <RendererFallback identity={rendererIdentity} detail="Renderer 执行失败，请稍后重试或查看工作簿。" onShowWorkbook={definition === undefined ? undefined : () => setWorkbookConsentIdentity(rendererInstanceIdentity)} workbook={workbook} />}>
    <Renderer manifest={snapshot.manifest} slotAccessor={slotAccessor(snapshot, mode === 'preview' ? undefined : loadTablePage)} locale={snapshot.manifest.locale} zoneId={snapshot.manifest.zoneId} config={Object.freeze({ ...(presentation?.viewType === 'CUSTOM' ? presentation.rendererConfig : {}) })} capabilities={Object.freeze([...registration.capabilities])} commands={bindCommands(snapshot.id, commands, registration.capabilities)} />
  </ReportRendererErrorBoundary>;
}

function RendererFallback({ identity, detail, onShowWorkbook, workbook }: { identity: string; detail: string; onShowWorkbook?: () => void; workbook?: ReactNode }) {
  if (workbook !== undefined) return <>{workbook}</>;
  return <Alert type="error" showIcon message={`自定义报表渲染器不可用：${identity}`} description={detail} action={onShowWorkbook === undefined ? undefined : <Button onClick={onShowWorkbook}>查看工作簿</Button>} />;
}
function bindCommands(snapshotId: string, commands: ReportSnapshotCommands, capabilities: readonly string[]) {
  const bound = (command: ((id: string) => void | Promise<void>) | undefined) => command === undefined ? undefined : () => command(snapshotId);
  return { exportPdf: capabilities.includes('PDF') ? bound(commands.exportPdf) : undefined, exportPng: capabilities.includes('IMAGE') ? bound(commands.exportPng) : undefined, print: capabilities.includes('PRINT') ? bound(commands.print) : undefined, exportXlsx: bound(commands.exportXlsx), rerun: bound(commands.rerun), share: bound(commands.share) };
}
function slotAccessor(snapshot: ReportSnapshotView, loader: ReportSlotPageLoader | undefined): ReportRendererSlotAccessor {
  const scalarSlots = { ...snapshot.cellValues };
  const tableSlots: Record<string, ReportTableView | ReportRepeatRegionView> = {};
  const cellRangeSlots: ReportRendererSlotAccessor['cellRangeSlots'] = {};
  const chartSlots: ReportRendererSlotAccessor['chartSlots'] = {};
  Object.values(snapshot.slotResults).forEach((slot: ReportSlotView) => {
    if (slot.type === 'SCALAR') scalarSlots[slot.slotKey] = slot.value;
    if (slot.type === 'TABLE') tableSlots[slot.slotKey] = slot.value;
    if (slot.type === 'CELL_RANGE') cellRangeSlots[slot.slotKey] = slot.value;
    if (slot.type === 'CHART') chartSlots[slot.slotKey] = slot.value;
  });
  return { scalarSlots, tableSlots, cellRangeSlots, chartSlots, paged: loader !== undefined, loadTablePage: loader ?? (() => Promise.reject(new Error('结果分页不可用'))) };
}
function requiredSnapshotSlotMismatch(registration: ReportRendererRegistration, snapshot: ReportSnapshotView): string | undefined {
  for (const required of registration.requiredSlots) {
    const actual = snapshot.slotResults[required.slotKey];
    if (actual === undefined) return `缺少必填 Slot ${required.slotKey}`;
    if (actual.type !== required.slotType) return `${required.slotKey} expected ${required.slotType} but was ${actual.type}`;
  }
  return undefined;
}
