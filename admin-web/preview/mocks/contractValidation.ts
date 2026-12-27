import type {
  ContractSignFieldDefinition,
  ContractSignerDefinition,
  ContractTemplateSigningOptions
} from '../../../packages/platform-console/src/entities/contract/types';
import { MockFailure, type Fields } from './runtime';
import { effectiveGrant } from './signing';

function entityError(entities: ContractTemplateSigningOptions['entities']) {
  if (!entities.length) return '请至少选择一个签署主体';
  if (entities.filter((item) => item.defaultOption).length !== 1) return '请选择一个默认签署主体';
}

// The service checks option shape on save and resolves the live directory on validation and publication.
export function checkDraftOptions(body: Fields) {
  const days = body.signDeadlineDays;
  if (typeof days !== 'number' || !Number.isInteger(days) || days < 1 || days > 2_147_483_647)
    throw new MockFailure('签署期限必须为正整数，最多 2147483647 天');
  const error = entityError(body.entityOptions as ContractTemplateSigningOptions['entities']);
  if (error) throw new MockFailure(error);
  for (const [list, key] of [
    ['entityOptions', 'signingEntityId'],
    ['signerOptions', 'signingAuthorizationId'],
    ['sealOptions', 'sealProfileId']
  ]) {
    const ids = (body[list] as Fields[]).map((entry) => entry[key]);
    if (new Set(ids).size !== ids.length) throw new MockFailure('签署配置不能重复');
  }
}

export function contractValidationErrors(version: Fields, directory: Record<string, Fields[]>) {
  const errors: string[] = [];
  const roles = version.signerSchema as ContractSignerDefinition[];
  const fields = version.signFieldSchema as ContractSignFieldDefinition[];
  if (!roles.length) errors.push('请选择签署人');
  const required = roles.filter((role) => role.required);
  for (const role of required) {
    if (!fields.some((field) => field.signerKey === role.signerKey))
      errors.push('请为' + role.signerRole + '设置签署区');
  }
  const needsSeal = required.some(
    (role) =>
      role.source === 'OUR_SIDE' &&
      fields.some(
        (field) =>
          field.signerKey === role.signerKey &&
          (field.sealPurpose != null || Object.values(field.actionsBySignerType).includes('ORG_SEAL'))
      )
  );
  const { entities, signers, seals } = version.signingOptions as ContractTemplateSigningOptions;
  const shape = entityError(entities);
  if (shape) return [...errors, shape];
  const allowed = new Set(entities.map((item) => item.signingEntityId));
  const signerDefaults = new Map<string, number>();
  const sealDefaults = new Map<string, number>();
  const now = Date.now();
  for (const item of signers) {
    const grant = directory.authorizations.find((row) => row.id === item.signingAuthorizationId);
    if (!grant || !effectiveGrant(grant, now)) {
      errors.push('签署人授权已失效，请重新选择');
      continue;
    }
    const owner = String(grant.signingEntityId);
    if (!allowed.has(owner)) errors.push('授权不属于所选签署主体');
    if (!directory.signers.some((row) => row.id === grant.signerProfileId && row.status === 'ACTIVE'))
      errors.push('签署人不存在或已停用');
    if (item.defaultOption) signerDefaults.set(owner, (signerDefaults.get(owner) ?? 0) + 1);
  }
  for (const item of seals) {
    const seal = directory.seals.find((row) => row.id === item.sealProfileId && row.status === 'ACTIVE');
    if (!seal) {
      errors.push('印章不存在或已停用');
      continue;
    }
    const owner = String(seal.signingEntityId);
    if (!allowed.has(owner)) errors.push('印章不属于所选签署主体');
    if (item.defaultOption) sealDefaults.set(owner, (sealDefaults.get(owner) ?? 0) + 1);
  }
  for (const id of allowed) {
    const entity = directory.entities.find((row) => row.id === id && row.status === 'ACTIVE');
    if (!entity) {
      errors.push('签署主体不存在或已停用');
      continue;
    }
    if (signerDefaults.get(id) !== 1) errors.push(entity.entityName + '需要一个默认签署人授权');
    if (needsSeal && sealDefaults.get(id) !== 1) errors.push(entity.entityName + '需要一个默认印章');
  }
  return [...new Set(errors)];
}
