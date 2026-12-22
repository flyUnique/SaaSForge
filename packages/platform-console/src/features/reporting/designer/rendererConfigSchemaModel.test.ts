import { describe, expect, it } from 'vitest';

import {
  deleteRendererConfigValue,
  rendererConfigEditorMode,
  setRendererConfigValue,
  validateRendererConfig
} from './rendererConfigSchemaModel';

describe('rendererConfigSchemaModel', () => {
  it('validates the same object subset as the backend', () => {
    expect(validateRendererConfig(operationSummarySchema(), {
      density: 'WIDE', showSlotTitles: true, emptyText: '无', tablePageSize: 20
    })).toContainEqual({ path: 'density', message: '值不在允许范围内' });

    expect(validateRendererConfig(operationSummarySchema(), {
      density: 'COMPACT', showSlotTitles: true, emptyText: '无', tablePageSize: 20,
      unknown: true
    })).toContainEqual({ path: 'unknown', message: '不允许额外字段' });
  });

  it('reports every nested required, type, integer and null validation issue at its path', () => {
    const schema = {
      type: 'object',
      required: ['enabled', 'count', 'amount', 'note', 'details'],
      additionalProperties: false,
      properties: {
        enabled: { type: 'boolean' },
        count: { type: 'integer' },
        amount: { type: 'number' },
        note: { type: 'null' },
        details: {
          type: 'object',
          required: ['title'],
          additionalProperties: false,
          properties: { title: { type: 'string' } }
        }
      }
    };

    expect(validateRendererConfig(schema, {
      enabled: 'true', count: 1.5, amount: '1.5', note: null, details: { extra: true }
    })).toEqual(expect.arrayContaining([
      { path: 'enabled', message: '类型应为 boolean' },
      { path: 'count', message: '类型应为 integer' },
      { path: 'amount', message: '类型应为 number' },
      { path: 'details.title', message: '必填字段不能为空' },
      { path: 'details.extra', message: '不允许额外字段' }
    ]));
  });

  it('uses JSON mode for arrays and unknown schema keywords', () => {
    expect(rendererConfigEditorMode({ type: 'object', properties: { rows: { type: 'array', items: { type: 'string' } } } })).toBe('JSON');
    expect(rendererConfigEditorMode({ type: 'object', minProperties: 1 })).toBe('JSON');
  });

  it.each([
    ['omits additionalProperties', { type: 'object', properties: { title: { type: 'string' } } }],
    ['allows additionalProperties', { type: 'object', additionalProperties: true, properties: { title: { type: 'string' } } }],
    ['omits nested additionalProperties', {
      type: 'object', additionalProperties: false,
      properties: { details: { type: 'object', properties: { title: { type: 'string' } } } }
    }],
    ['allows nested additionalProperties', {
      type: 'object', additionalProperties: false,
      properties: { details: { type: 'object', additionalProperties: true, properties: { title: { type: 'string' } } } }
    }]
  ])('uses JSON mode when an object schema %s', (_description, schema) => {
    expect(rendererConfigEditorMode(schema)).toBe('JSON');
  });

  it('keeps explicit closed operation-summary objects in structured mode', () => {
    expect(rendererConfigEditorMode(operationSummarySchema())).toBe('STRUCTURED');
  });

  it('uses JSON mode when root or nested object constraints omit an explicit object type', () => {
    expect(rendererConfigEditorMode({
      properties: { title: { type: 'string' } },
      required: ['title'],
      additionalProperties: false
    })).toBe('JSON');
    expect(rendererConfigEditorMode({
      type: 'object',
      properties: {
        details: {
          properties: { title: { type: 'string' } },
          required: ['title']
        }
      }
    })).toBe('JSON');
  });

  it('updates nested config paths immutably', () => {
    const config = { details: { title: '旧标题', visible: true }, untouched: '保留' };

    const updated = setRendererConfigValue(config, 'details.title', '新标题');

    expect(updated).toEqual({ details: { title: '新标题', visible: true }, untouched: '保留' });
    expect(updated).not.toBe(config);
    expect(updated.details).not.toBe(config.details);
    expect(config).toEqual({ details: { title: '旧标题', visible: true }, untouched: '保留' });
  });

  it('deletes optional nested config paths immutably', () => {
    const config = { details: { count: 2, enabled: true, title: '保留' }, untouched: '保留' };

    const withoutCount = deleteRendererConfigValue(config, 'details.count');
    const withoutEnabled = deleteRendererConfigValue(withoutCount, 'details.enabled');

    expect(withoutEnabled).toEqual({ details: { title: '保留' }, untouched: '保留' });
    expect(withoutEnabled).not.toBe(config);
    expect(withoutEnabled.details).not.toBe(config.details);
    expect(config).toEqual({ details: { count: 2, enabled: true, title: '保留' }, untouched: '保留' });
  });
});

export function operationSummarySchema() {
  return {
    type: 'object',
    required: ['density', 'showSlotTitles', 'emptyText', 'tablePageSize'],
    additionalProperties: false,
    properties: {
      title: { type: 'string' },
      density: { type: 'string', enum: ['COMPACT', 'COMFORTABLE'] },
      showSlotTitles: { type: 'boolean' },
      emptyText: { type: 'string' },
      tablePageSize: { type: 'integer' }
    }
  };
}
