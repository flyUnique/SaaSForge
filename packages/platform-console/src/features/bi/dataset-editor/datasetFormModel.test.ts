import { describe, expect, it } from 'vitest';

import { buildCreateDatasetPayload, buildPreviewValues } from './datasetFormModel';

describe('datasetFormModel', () => {
  it('preserves required/default bindings and restores exact scalar types from the pinned parameter schema', () => {
    const payload = buildCreateDatasetPayload({ code: 'native', name: 'Native', queryVersionId: '401', maxRows: 100, queryTimeoutSeconds: 10, cacheTtlSeconds: 180,
      parameters: [ { name: 'minimum', type: 'number', required: true }, { name: 'id', type: 'integer', required: true }, { name: 'date', type: 'string', format: 'date', required: true }, { name: 'enabled', type: 'boolean', required: true } ],
      bindings: [ { name: 'minimum', type: 'FIXED', value: '9007199254740993.12345678901234567890', required: true },
        { name: 'id', type: 'FIXED', value: '9223372036854775807', required: true },
        { name: 'date', type: 'VIEWER_FILTER', value: '2026-11-08', viewerFilterKey: 'business_day', required: true },
        { name: 'enabled', type: 'FIXED', value: 'false', required: true } ] });
    expect(payload.bindings).toEqual([
      { name: 'minimum', type: 'FIXED', value: '9007199254740993.12345678901234567890', required: true, scalarType: 'DECIMAL' },
      { name: 'id', type: 'FIXED', value: '9223372036854775807', required: true, scalarType: 'INTEGER' },
      { name: 'date', type: 'VIEWER_FILTER', value: '2026-11-08', viewerFilterKey: 'business_day', required: true, scalarType: 'DATE' },
      { name: 'enabled', type: 'FIXED', value: false, required: true, scalarType: 'BOOLEAN' }
    ]);
  });

  it('omits blank viewer filters when building dataset preview values', () => {
    expect(buildPreviewValues([
      { name: 'start_date', type: 'VIEWER_FILTER', value: '' },
      { name: 'region', type: 'VIEWER_FILTER', value: 'ALL' },
      { name: 'fixed_region', type: 'FIXED', value: 'HK' }
    ], [
      { name: 'start_date', type: 'string', format: 'date', required: true },
      { name: 'region', type: 'string', required: false }
    ])).toEqual({
      region: { type: 'STRING', value: 'ALL' }
    });
  });

  it('uses parameter schema types for dataset preview values', () => {
    expect(buildPreviewValues([
      { name: 'business_date', type: 'VIEWER_FILTER', value: '2026-08-24' },
      { name: 'quantity', type: 'VIEWER_FILTER', value: '7' },
      { name: 'amount', type: 'VIEWER_FILTER', value: '12.30' },
      { name: 'enabled', type: 'VIEWER_FILTER', value: 'true' }
    ], [
      { name: 'business_date', type: 'string', format: 'date', required: true },
      { name: 'quantity', type: 'integer', required: false },
      { name: 'amount', type: 'number', required: false },
      { name: 'enabled', type: 'boolean', required: false }
    ])).toEqual({
      business_date: { type: 'DATE', value: '2026-08-24' },
      quantity: { type: 'INTEGER', value: '7' },
      amount: { type: 'DECIMAL', value: '12.30' },
      enabled: { type: 'BOOLEAN', value: true }
    });
  });

  it('preserves full Long values in integer viewer filters', () => {
    expect(buildPreviewValues([{ name: 'id', type: 'VIEWER_FILTER', value: '9007199254740993' }],
      [{ name: 'id', type: 'integer', required: true }])).toEqual({ id: { type: 'INTEGER', value: '9007199254740993' } });
  });

  it('uses viewer filter keys instead of parameter names for dataset preview values', () => {
    expect(buildPreviewValues([
      { name: 'region', type: 'VIEWER_FILTER', viewerFilterKey: 'region_filter', value: 'HK' }
    ], [
      { name: 'region', type: 'string', required: false }
    ])).toEqual({
      region_filter: { type: 'STRING', value: 'HK' }
    });
  });
});
