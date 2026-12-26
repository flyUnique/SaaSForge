import { describe, expect, it } from 'vitest';

import { validSchemaObject, validTemperature } from './aiUseCaseRules';

describe('AI use case fields', () => {
  it('checks decimal values exactly at both temperature boundaries', () => {
    for (const value of ['0', '2', '2.00', '1.999999999999999999', '0.00125', '.02', '20e-1', ' 2e-8 ', '-0.0']) {
      expect(validTemperature(value), value).toBe(true);
    }
    for (const value of ['', ' ', '.','0x1', '0b1', '1_0', '1.0.0', '2.000000000000000001', '21e-1', '-1e-888', '1e2']) {
      expect(validTemperature(value), value).toBe(false);
    }
  });

  it('preserves literal number tokens but rejects a non-object or repeated field', () => {
    expect(validSchemaObject('  {"value":9007199254740993}  ')).toBe(true);
    for (const value of ['null', '[]', 'true', '{"a":1,"a":2}', '{']) {
      expect(validSchemaObject(value), value).toBe(false);
    }
  });
});
