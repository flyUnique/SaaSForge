import { describe, expect, it } from 'vitest';
import { argumentFields, bindingConfig, bindingCompatibility, mappingEntry } from './workflowDataBinding';

describe('workflow data binding', () => {
  it('projects actual top level schema fields with enum descriptions and required metadata', () => {
    expect(argumentFields({ type: 'object', properties: {
      name: { type: 'string', title: '公司名称', description: '英文名称' },
      mode: { type: 'string', enum: ['FAST', 'FULL'] },
      details: { type: 'object', properties: { code: { type: 'string' } } }
    }, required: ['name'] })).toEqual([
      expect.objectContaining({ path: 'name', label: '公司名称', type: 'STRING', required: true, description: '英文名称' }),
      expect.objectContaining({ path: 'mode', enumValues: ['FAST', 'FULL'], required: false }),
      expect.objectContaining({ path: 'details', type: 'OBJECT' })
    ]);
    expect(argumentFields({ oneOf: [{ type: 'object' }] })).toEqual([]);
  });

  it('changes only one binding and preserves unknown parameters and current references', () => {
    const before = { extensionFlag: 'keep', arguments: { name: 'fixed', unknown: 4 }, argumentRefs: { other: 'otherInput' } };
    expect(bindingConfig(before, 'name', { mode: 'reference', value: 'company' })).toEqual({
      ...before, arguments: { unknown: 4 }, argumentRefs: { other: 'otherInput', name: 'company' }
    });
    expect(before.arguments.name).toBe('fixed');
    expect(bindingConfig({ ...before, argumentRefs: { name: 'company' } }, 'name', { mode: 'fixed', value: false }))
      .toEqual({ ...before, arguments: { name: false, unknown: 4 }, argumentRefs: {} });
  });

  it('does not convert a removed snake-case reference field into current references', () => {
    const config = { argument_refs: { other: 'removed' }, extensionFlag: 'keep' };
    expect(bindingConfig(config, 'name', { mode: 'reference', value: 'company' })).toEqual({
      ...config, arguments: {}, argumentRefs: { name: 'company' }
    });
  });

  it('keeps special JSON argument names as own data properties', () => {
    const result = bindingConfig({}, '__proto__', { mode: 'fixed', value: { safe: true } });
    expect(Object.prototype.hasOwnProperty.call(result.arguments, '__proto__')).toBe(true);
    expect(Object.getPrototypeOf(result.arguments)).toBe(Object.prototype);
  });

  it('retains explicit empty bindings so removing the last parameter never turns into pass-through', () => {
    expect(bindingConfig({ arguments: { name: 'old' }, argumentRefs: { name: 'input' } }, 'name', { mode: 'unset' }))
      .toEqual({ arguments: {}, argumentRefs: {} });
  });

  it('rejects unavailable, nested, sensitive and incompatible tool input references', () => {
    const target = { path: 'n', type: 'NUMBER', required: true, nullable: false };
    const source = { path: 'count', type: 'NUMBER', required: true, nullable: false, available: true };
    expect(bindingCompatibility(target, source)).toBeUndefined();
    expect(bindingCompatibility(target, { ...source, path: 'result.count' })).toContain('顶层');
    expect(bindingCompatibility(target, { ...source, available: false, reason: '分支不保证产生' })).toBe('分支不保证产生');
    expect(bindingCompatibility(target, { ...source, type: 'STRING' })).toContain('类型');
    expect(bindingCompatibility(target, { ...source, nullable: true })).toContain('为空');
    expect(bindingCompatibility({ ...target, required: false, nullable: true }, { ...source, required: false })).toContain('缺失');
    expect(bindingCompatibility(target, { ...source, exposable: false })).toContain('不可引用');
  });

  it('recognizes only the exact backend mapping grammar without rewriting extension entries', () => {
    expect(mappingEntry({ source: '$.output.name', required: true })).toEqual({ source: '$.output.name', required: true });
    expect(mappingEntry({ source: 'output.name', required: true })).toBeUndefined();
    expect(mappingEntry({ source: '$.name', required: true, future: 1 })).toBeUndefined();
  });
});
