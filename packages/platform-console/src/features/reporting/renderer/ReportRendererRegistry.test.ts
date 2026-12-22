import { describe, expect, it } from 'vitest';

import type { ReportRendererCatalogItem } from '../../../entities/reporting/rendererTypes';
import backendRendererCapabilities from '../../../../../../backend/saasforge-app/src/main/resources/reporting/reportRendererCapabilities.json';
import frontendRendererCapabilities from './reportRendererCapabilities.json';

import {
  createDefaultReportRendererRegistry,
  getCompatibleRenderers,
  rendererRegistrationCompatibilityIssues
} from './ReportRendererRegistry';

describe('getCompatibleRenderers', () => {
  it('keeps the deployed backend and frontend capability manifests identical', () => {
    expect(frontendRendererCapabilities).toEqual(backendRendererCapabilities);
  });

  it('keeps only renderers registered on both server and frontend', () => {
    const compatible = getCompatibleRenderers([
      {
        rendererKey: 'operation_summary',
        contractVersion: 'v1',
        displayName: 'Operation summary',
        capabilities: ['SCREEN'],
        requiredSlots: [],
        optionalSlots: [],
        configSchema: {},
        defaultConfig: {}
      },
      {
        rendererKey: 'server_only',
        contractVersion: 'v1',
        displayName: 'Server only',
        capabilities: ['SCREEN'],
        requiredSlots: [],
        optionalSlots: [],
        configSchema: {},
        defaultConfig: {}
      }
    ], createDefaultReportRendererRegistry());

    expect(compatible.map((item) => item.rendererKey)).toEqual(['operation_summary']);
  });

  it('requires an exact slot and capability contract instead of identity alone', () => {
    const catalogItem: ReportRendererCatalogItem = {
      rendererKey: 'operation_summary', contractVersion: 'v1', displayName: 'Operation summary',
      capabilities: ['SCREEN', 'PRINT'],
      requiredSlots: [{ slotKey: 'headline', slotType: 'SCALAR' as const }],
      optionalSlots: [{ slotKey: 'trend', slotType: 'CHART' as const }],
      configSchema: {}, defaultConfig: {}
    };

    expect(getCompatibleRenderers([catalogItem], createDefaultReportRendererRegistry())).toEqual([]);
    expect(rendererRegistrationCompatibilityIssues(catalogItem, createDefaultReportRendererRegistry().get('operation_summary', 'v1')!))
      .toEqual(expect.arrayContaining([expect.stringContaining('requiredSlots'), expect.stringContaining('optionalSlots'), expect.stringContaining('capabilities')]));
  });

  it('registers the exact v1 and v2 trusted operation summary contracts', () => {
    const registry = createDefaultReportRendererRegistry();

    expect(registry.get('operation_summary', 'v1')).toMatchObject({ requiredSlots: [], optionalSlots: [], capabilities: ['SCREEN'] });
    expect(registry.get('operation_summary', 'v2')).toMatchObject({ requiredSlots: [], optionalSlots: [], capabilities: ['SCREEN', 'PRINT'] });
  });
});
