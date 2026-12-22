import { describe, expect, it } from 'vitest';
import { createReportRequestKey } from './reportRequestKey';

describe('report request keys', () => {
  it.each(['report-' + 'x'.repeat(128), 'report-' + '客户报表'.repeat(40)])('keeps long report prefixes HTTP-safe and within the 128-byte contract: %s', (prefix) => {
    const key = createReportRequestKey(prefix);
    expect(new TextEncoder().encode(key).length).toBeLessThanOrEqual(128);
    expect(key).toMatch(/^[A-Za-z0-9_-]+$/);
    expect(createReportRequestKey(prefix)).not.toBe(key);
  });
});
