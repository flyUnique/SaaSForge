import { describe, expect, it } from 'vitest';
import {
  queryFields, querySecurityContract, validateOutputSchema, validateQueryLimits, validateQuerySql
} from './queryAuthoring';

describe('query editor validation and payloads', () => {
  it.each(['maxRows', 'queryTimeoutSeconds'] as const)('checks %s before writing the query', name => {
    const fields = queryFields('summary', '1');
    for (const value of [0, -1, 1.5, 2147483648, NaN]) {
      expect(() => validateQueryLimits({ ...fields, [name]: value })).toThrowError(
        expect.objectContaining({ field: name, section: '2' })
      );
    }
    expect(() => validateQueryLimits({ ...fields, [name]: 2147483647 })).not.toThrow();
  });

  it('normalizes relations and checks optional permission segments and length against the scope contract', () => {
    const permission = 'bi:' + 'a'.repeat(157);
    const fields = { ...queryFields('summary'), resourceCode: ' bi:dataset ',
      protectedRelations: ' sales.orders,\n sales.orders sales.details ', requiredPermission: permission };
    expect(querySecurityContract(fields)).toMatchObject({
      resourceCode: 'bi:dataset', requiredPermissionCode: permission, supportedDataScopeTypes: ['ALL'],
      protectedRelationsOrViews: ['sales.orders', 'sales.details']
    });
    for (const requiredPermission of [permission + 'a', 'admin::read', 'read', 'bi:Read', 'bi:read_write']) {
      expect(() => querySecurityContract({ ...fields, requiredPermission })).toThrowError(
        expect.objectContaining({ field: 'requiredPermission', section: '1' })
      );
    }
    expect(querySecurityContract({ ...fields, dataScope: 'PLATFORM' })).toBeUndefined();
    const policy = { ...querySecurityContract(fields)!, enforcementMode: 'DATABASE_POLICY' as const };
    expect(querySecurityContract(queryFields('old'), policy)).toBe(policy);
  });

  it('distinguishes tenant SQL requirements and locates a case-insensitive duplicate on its own row', () => {
    const fields = queryFields('summary');
    expect(() => validateQuerySql('SELECT total FROM metrics', fields.dataScope)).toThrowError(
      expect.objectContaining({ field: 'sql', section: '1' })
    );
    expect(validateQuerySql(' SELECT total FROM metrics ', 'PLATFORM')).toBe('SELECT total FROM metrics');
    const next = { name: ' AMOUNT ', type: 'INTEGER' as const, sensitive: true };
    expect(() => validateOutputSchema([...fields.outputSchema, next])).toThrowError(
      expect.objectContaining({ field: ['outputSchema', 1, 'name'], section: '2' })
    );
    expect(validateOutputSchema([...fields.outputSchema, { ...next, name: ' count ' }])).toEqual([
      { name: 'amount', type: 'number', sensitive: false },
      { name: 'count', type: 'integer', sensitive: true }
    ]);
  });
});
