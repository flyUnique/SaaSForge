import type { ComponentType } from 'react';

import type { ReportScalar } from '../../../entities/reporting/formulaTypes';
import type { ReportRendererCapability, ReportRendererCatalogItem, ReportRendererSlotContract } from '../../../entities/reporting/rendererTypes';
import type { ReportCellRangeSlotView, ReportChartSlotView, ReportRepeatRegionView, ReportRepeatRowView, ReportSnapshotManifestView, ReportTablePageRow, ReportTableView } from '../../../entities/reporting/snapshotTypes';
import type { PageResult } from '../../../shared/api/pageTypes';
import { OperationSummaryRenderer } from './builtinRenderers/OperationSummaryRenderer';
import rendererCapabilities from './reportRendererCapabilities.json';

export type ReportSlotPageLoader = (slotKey: string, pageNo: number, pageSize: number) => Promise<PageResult<ReportTablePageRow>>;
export type ReportRegionPageLoader = (regionKey: string, pageNo: number, pageSize: number) => Promise<PageResult<ReportRepeatRowView>>;
export type ReportRendererProps = { manifest: ReportSnapshotManifestView; slotAccessor: ReportRendererSlotAccessor; locale: string; zoneId: string; config: Readonly<Record<string, unknown>>; capabilities: readonly ReportRendererCapability[]; commands: ReportRendererCommands; };
export type ReportRendererSlotAccessor = { scalarSlots: Record<string, ReportScalar>; tableSlots: Record<string, ReportTableView | ReportRepeatRegionView>; cellRangeSlots: Record<string, ReportCellRangeSlotView>; chartSlots: Record<string, ReportChartSlotView>; loadTablePage: ReportSlotPageLoader; paged?: boolean; };
export type ReportRendererCommands = { exportPdf?: () => void | Promise<void>; exportXlsx?: () => void | Promise<void>; exportPng?: () => void | Promise<void>; rerun?: () => void | Promise<void>; print?: () => void | Promise<void>; share?: () => void | Promise<void>; };
export type ReportSnapshotCommands = { exportPdf?: (snapshotId: string) => void | Promise<void>; exportXlsx?: (snapshotId: string) => void | Promise<void>; exportPng?: (snapshotId: string) => void | Promise<void>; rerun?: (snapshotId: string) => void | Promise<void>; print?: (snapshotId: string) => void | Promise<void>; share?: (snapshotId: string) => void | Promise<void>; };
export type ReportRendererRegistration = { rendererKey: string; contractVersion: string; requiredSlots: ReportRendererSlotContract[]; optionalSlots: ReportRendererSlotContract[]; capabilities: ReportRendererCapability[]; component: ComponentType<ReportRendererProps>; };

export class ReportRendererRegistry {
  private readonly registrations = new Map<string, ReportRendererRegistration>();
  constructor(registrations: ReportRendererRegistration[] = []) { registrations.forEach((registration) => this.register(registration)); }
  register(registration: ReportRendererRegistration): void { this.registrations.set(identity(registration.rendererKey, registration.contractVersion), registration); }
  get(rendererKey: string, contractVersion: string): ReportRendererRegistration | undefined { return this.registrations.get(identity(rendererKey, contractVersion)); }
  has(rendererKey: string, contractVersion: string): boolean { return this.get(rendererKey, contractVersion) !== undefined; }
}

export function createDefaultReportRendererRegistry(): ReportRendererRegistry {
  return new ReportRendererRegistry(rendererCapabilities.map((capability) => ({
    rendererKey: capability.rendererKey,
    contractVersion: capability.contractVersion,
    requiredSlots: capability.requiredSlots as ReportRendererSlotContract[],
    optionalSlots: capability.optionalSlots as ReportRendererSlotContract[],
    capabilities: capability.capabilities as ReportRendererCapability[],
    component: OperationSummaryRenderer
  })));
}

export function rendererRegistrationCompatibilityIssues(catalogItem: ReportRendererCatalogItem, registration: ReportRendererRegistration | undefined): string[] {
  if (registration === undefined) return [`未注册本地 Renderer ${catalogItem.rendererKey}:${catalogItem.contractVersion}`];
  const issues: string[] = [];
  if (!sameContracts(catalogItem.requiredSlots, registration.requiredSlots)) issues.push('requiredSlots 与本地注册不一致');
  if (!sameContracts(catalogItem.optionalSlots, registration.optionalSlots)) issues.push('optionalSlots 与本地注册不一致');
  if (!sameValues(catalogItem.capabilities, registration.capabilities)) issues.push('capabilities 与本地注册不一致');
  return issues;
}
export function getCompatibleRenderers(catalog: ReportRendererCatalogItem[], registry: ReportRendererRegistry): ReportRendererCatalogItem[] { return catalog.filter((item) => rendererRegistrationCompatibilityIssues(item, registry.get(item.rendererKey, item.contractVersion)).length === 0); }
function sameContracts(left: readonly ReportRendererSlotContract[], right: readonly ReportRendererSlotContract[]): boolean { return sameValues(left.map(contractIdentity), right.map(contractIdentity)); }
function sameValues(left: readonly string[], right: readonly string[]): boolean { return [...left].sort().join('|') === [...right].sort().join('|'); }
function contractIdentity(contract: ReportRendererSlotContract): string { return `${contract.slotKey}:${contract.slotType}`; }
function identity(rendererKey: string, contractVersion: string): string { return `${rendererKey}:${contractVersion}`; }
