import { describe, expect, it } from 'vitest';
import { lifecycleButtonStates, versionStatusLabel } from './biLifecycleModel';

describe('immutable BI version interaction', () => {
  const permissions = { canRead: true, canWrite: true, canPublish: true };
  it.each(['PUBLISHED', 'ARCHIVED', 'WITHDRAWN'] as const)('keeps %s content readonly even for writers', status => {
    const state = lifecycleButtonStates({ status, permissions });
    expect(state.fieldsReadonly).toBe(true);
    expect(state.saveDraftDisabled).toBe(true);
    expect(state.publishDisabled).toBe(true);
    expect(state.discardDraftDisabled).toBe(true);
  });
  it('requires a positive validation result for draft publication', () => {
    const draft = { status: 'DRAFT' as const, permissions };
    const validation = { valid: true, contentDigest: 'digest', issues: [], validatedAt: '2026-11-14T02:00:00Z' };
    expect(lifecycleButtonStates(draft).publishDisabled).toBe(true);
    expect(lifecycleButtonStates({ ...draft, validation: { ...validation, valid: false } }).publishDisabled).toBe(true);
    expect(lifecycleButtonStates({ ...draft, validation }).publishDisabled).toBe(false);
  });
  it('labels withdrawal separately from archived executable history', () => {
    expect(versionStatusLabel('WITHDRAWN')).toBe('已撤销');
    expect(versionStatusLabel('ARCHIVED')).toBe('已归档');
    expect(lifecycleButtonStates({ status: 'DRAFT', permissions }).fieldsReadonly).toBe(false);
  });
});
