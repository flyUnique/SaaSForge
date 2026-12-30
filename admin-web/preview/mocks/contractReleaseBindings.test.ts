import { expect, it } from 'vitest';
import { signingCandidates, signingRequirements, resolveSigningOptions } from './contractReleaseBindings';
import { createSigning } from './signing';

it('合同发布只带签署约束，按目标应用可用授权重新绑定，不传来源 ID', () => {
  const { directory } = createSigning();
  const source = {
    entities: [{ signingEntityId: '1101', defaultOption: true }],
    signers: [{ signingAuthorizationId: '1251', defaultOption: true }],
    seals: [{ sealProfileId: '1301', defaultOption: true }]
  };
  const { options, requirements } = signingRequirements(source, directory);
  expect(JSON.stringify({ options, requirements })).not.toMatch(/1101|1251|1301/);
  expect(requirements.map((r) => r.contract)).toEqual([
    { schemaVersion: 1, jurisdiction: 'CN' },
    { schemaVersion: 1, capacity: 'OPERATOR' },
    { schemaVersion: 1, purpose: 'COMPANY_SEAL' }
  ]);
  const targets = [
    { kind: 'SIGNING_ENTITY', resourceId: '41' },
    { kind: 'SIGNING_SIGNER', resourceId: '42' },
    { kind: 'SIGNING_SEAL', resourceId: '43' }
  ];
  let sequence = 1;
  const next = () => String(sequence++);
  expect(resolveSigningOptions(options, targets, next)).toMatchObject({
    entities: [{ id: '1', signingEntityId: '41', defaultOption: true }],
    signers: [{ id: '2', signingAuthorizationId: '42' }],
    seals: [{ id: '3', sealProfileId: '43' }]
  });
  expect(() => resolveSigningOptions(options, targets.reverse(), next)).toThrow('签署选项');
});

it('仅列出当前生效且类型匹配的签署授权，主体变更会使三种旧绑定修订失效', () => {
  const { directory } = createSigning();
  const list = (kind: string, fields: Record<string, string>, allowed = true) =>
    signingCandidates(directory, () => allowed, {
      kind,
      logicalKey: 'slot',
      contractDigest: 'digest',
      contractJson: JSON.stringify({ schemaVersion: 1, ...fields })
    })!;
  const candidates = () => [
    list('SIGNING_ENTITY', { jurisdiction: 'CN' }),
    list('SIGNING_SIGNER', { capacity: 'OPERATOR' }),
    list('SIGNING_SEAL', { purpose: 'COMPANY_SEAL' })
  ];
  const before = candidates();
  expect(before.map((items) => items.map((item) => item.label))).toEqual([['DEMO'], ['OPERATOR / DEMO'], ['COMPANY']]);
  expect(list('SIGNING_ENTITY', { jurisdiction: 'CN' }, false)).toEqual([]);
  expect(list('SIGNING_ENTITY', { jurisdiction: 'OTHER' })).toEqual([]);
  expect(list('SIGNING_SEAL', { purpose: 'OTHER_SEAL' })).toEqual([]);
  directory.entities[0].versionNo = '2';
  candidates().forEach((items, i) => expect(items[0].targetConfigRevision).not.toBe(before[i][0].targetConfigRevision));
  directory.authorizations[0].effectiveTo = '2000-01-01T00:00:00Z';
  expect(candidates()[1]).toEqual([]);
  directory.authorizations[0].effectiveTo = undefined;
  directory.signers[0].status = 'DISABLED';
  expect(candidates()[1]).toEqual([]);
  directory.entities[0].status = 'DISABLED';
  expect(candidates()).toEqual([[], [], []]);
});
