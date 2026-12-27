import { describe, expect, it } from 'vitest';

import { consumerIdentity } from './settings';

describe('subscription consumer identities', () => {
  const id = '9007199254740993';
  it('qualifies each app using the subscription owner and keeps global names unqualified', () => {
    for (const appId of ['10', '29']) {
      expect(consumerIdentity(' workers ', { id, owner: { scope: 'APP', appId } }))
        .toBe(`app-${appId}-sub-${id}-workers`);
    }
    expect(consumerIdentity('workers', { id, owner: { scope: 'GLOBAL' } })).toBe('workers');
    expect(() => consumerIdentity('workers', { id, owner: { scope: 'APP' } })).toThrow('标识缺失');
  });

  it('checks logical UTF-16 length and physical UTF-8 bytes including the app prefix', () => {
    const boundary = '组'.repeat(80);
    expect(consumerIdentity(boundary)).toBe(boundary);
    expect(() => consumerIdentity(boundary, { id, owner: { scope: 'APP', appId: '10' } })).toThrow('240 字节');
    expect(() => consumerIdentity(boundary + 'x')).toThrow('240 字节');
    expect(() => consumerIdentity('x'.repeat(129))).toThrow('128');
    expect(() => consumerIdentity('job\nworker')).toThrow('可显示字符');
  });
});
