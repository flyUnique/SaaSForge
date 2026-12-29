import type { ContractTemplateSigningOptions } from '../../../packages/platform-console/src/entities/contract/types';
import { isoInstantNanos } from '../../../packages/platform-console/src/shared/utils/isoInstant';
import { advance, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

const masked = (value: unknown) => (value ? '***' + String(value).slice(-1) : undefined);

const identityFields: Record<string, [string, string]> = {
  entities: ['entityCode', 'entityName'],
  signers: ['signerCode', 'signerName'],
  seals: ['sealCode', 'sealName']
};

function validateIdentity(kind: string, records: Fields[], data: Fields, entry?: Fields) {
  const [codeKey, nameKey] = identityFields[kind];
  const code = String(data[codeKey] ?? '')
    .trim()
    .toUpperCase();
  const name = String(data[nameKey] ?? '').trim();
  if (!/^[A-Z0-9][A-Z0-9_-]{0,79}$/.test(code))
    throw new MockFailure('编码应以字母或数字开头，只能包含字母、数字、下划线和短横线，最长 80 位');
  if (!name) throw new MockFailure('名称不能为空');
  if (kind === 'seals') {
    data.purpose = String(data.purpose ?? '').trim();
    if (!data.purpose) throw new MockFailure('请输入用途');
  }
  const entityId = entry?.signingEntityId ?? data.signingEntityId;
  if (
    records.some(
      (item) => item !== entry && item[codeKey] === code && (kind !== 'seals' || item.signingEntityId === entityId)
    )
  )
    throw new MockFailure('该编码已存在');
  data[codeKey] = code;
  data[nameKey] = name;
}

function grantStart(row: Fields) {
  return row.effectiveFrom ? (isoInstantNanos(row.effectiveFrom) ?? NaN) : -Infinity;
}
function grantEnd(row: Fields) {
  return row.effectiveTo ? (isoInstantNanos(row.effectiveTo) ?? NaN) : Infinity;
}
export function effectiveGrant(grant: Fields, at: number) {
  const now = BigInt(at) * BigInt(1_000_000);
  return grant.authorizationStatus === 'ACTIVE' && grantStart(grant) <= now && now < grantEnd(grant);
}
function validateGrant(records: Fields[], data: Fields, entry?: Fields) {
  const from = grantStart(data);
  const to = grantEnd(data);
  if (!(from < to)) throw new MockFailure('失效时间必须晚于生效时间');
  const owner = entry ?? data;
  if (
    records.some(
      (item) =>
        item !== entry &&
        item.authorizationStatus === 'ACTIVE' &&
        item.signingEntityId === owner.signingEntityId &&
        item.signerProfileId === owner.signerProfileId &&
        item.capacity === data.capacity &&
        grantStart(item) < to &&
        from < grantEnd(item)
    )
  ) {
    throw new MockFailure('该主体、签署人和授权身份的授权有效期重叠');
  }
}

export function createSigning() {
  let sequence = 1750;
  const next = () => String(++sequence);
  const active = { status: 'ACTIVE', versionNo: '1' };
  const directory: Record<string, Fields[]> = {
    entities: [
      {
        ...active,
        id: '1101',
        entityCode: 'DEMO',
        entityName: '示例技术有限公司',
        registrationNoMasked: '9***1',
        jurisdiction: 'CN',
        registeredAddressMasked: '上***'
      }
    ],
    signers: [
      {
        ...active,
        id: '1201',
        signerCode: 'OPERATOR',
        signerName: '李言',
        mobileMasked: '1***3',
        emailMasked: 'l***@example.invalid'
      }
    ],
    authorizations: [
      {
        id: '1251',
        signingEntityId: '1101',
        signerProfileId: '1201',
        capacity: 'OPERATOR',
        authorizationStatus: 'ACTIVE',
        versionNo: '1'
      }
    ],
    seals: [
      {
        ...active,
        id: '1301',
        signingEntityId: '1101',
        sealCode: 'COMPANY',
        sealName: '公司印',
        purpose: 'COMPANY_SEAL'
      }
    ]
  };
  const provider = { ...active, provider: 'ESIGNBAO' };
  const bindings: Record<string, Fields[]> = {
    subjects: [
      {
        ...provider,
        id: '1501',
        subjectType: 'SIGNING_ENTITY',
        subjectId: '1101',
        providerOrganizationIdMasked: '***1'
      },
      { ...provider, id: '1502', subjectType: 'SIGNER_PROFILE', subjectId: '1201', providerAccountIdMasked: '***2' }
    ],
    seals: [{ ...provider, id: '1503', sealProfileId: '1301', providerSealIdMasked: '***3' }]
  };
  function bound(type: 'SIGNER_PROFILE' | 'SIGNING_ENTITY' | 'SEAL_PROFILE', id: unknown) {
    const seal = type === 'SEAL_PROFILE';
    return (seal ? bindings.seals : bindings.subjects).some(
      (row) =>
        row.status === 'ACTIVE' && (seal ? row.sealProfileId === id : row.subjectType === type && row.subjectId === id)
    );
  }
  const activeProfile = (kind: string, id: unknown) =>
    directory[kind].some((row) => row.id === id && row.status === 'ACTIVE');
  function resolveSigningOptions(version: Fields, input: Fields) {
    const policy = version.signingPolicy as Fields | undefined;
    if (version.status !== 'PUBLISHED' || !policy) throw new MockFailure('请先发布完整的签署配置');
    const options = version.signingOptions as ContractTemplateSigningOptions;
    const allowed = <T extends { defaultOption: boolean }>(
      rows: T[],
      id: unknown,
      getId: (row: T) => string,
      label: string
    ) => {
      if (id == null) return rows.filter((row) => row.defaultOption);
      const selection = rows.find((row) => getId(row) === id);
      if (!selection) throw new MockFailure('发布版本未允许该' + label);
      if (!policy.allowRuntimeSelection && !selection.defaultOption)
        throw new MockFailure('发布版本只允许使用默认' + label);
      return [selection];
    };
    const entities = allowed(options.entities, input.signingEntityId, (row) => row.signingEntityId, '签署主体');
    const entity = directory.entities.find((row) => row.id === entities[0]?.signingEntityId && row.status === 'ACTIVE');
    if (entities.length !== 1 || !entity) throw new MockFailure('请选择有效的签署主体');

    const grants = allowed(
      options.signers,
      input.signingAuthorizationId,
      (row) => row.signingAuthorizationId,
      '签署人授权'
    )
      .map((option) => record(directory.authorizations, (row) => row.id === option.signingAuthorizationId))
      .filter((row) => row.signingEntityId === entity.id);
    if (grants.length !== 1 || !effectiveGrant(grants[0], Date.now()))
      throw new MockFailure('请选择该主体下仍在有效期内的签署人授权');
    const signer = directory.signers.find((row) => row.id === grants[0].signerProfileId && row.status === 'ACTIVE');
    if (!signer) throw new MockFailure('签署人不存在或已停用');

    const seals = allowed(options.seals, input.sealProfileId, (row) => row.sealProfileId, '印章')
      .map((option) => {
        const seal = directory.seals.find((row) => row.id === option.sealProfileId && row.status === 'ACTIVE');
        if (!seal) throw new MockFailure('印章不存在或已停用');
        return seal;
      })
      .filter((row) => row.signingEntityId === entity.id);
    if (seals.length > 1 || (input.sealProfileId != null && !seals.length))
      throw new MockFailure('请选择该主体下唯一的印章');
    return { entity, signer, sealProfileId: seals[0]?.id };
  }
  function canSign(contract: Fields) {
    return (
      bound('SIGNER_PROFILE', contract.signerProfileId) &&
      bound('SIGNING_ENTITY', contract.signingEntityId) &&
      (!contract.sealProfileId || bound('SEAL_PROFILE', contract.sealProfileId))
    );
  }
  function handle({ path, method, params, body }: DemoRequest) {
    const [, area, resource, kind, id, operation] = path.split('/');
    if (area === 'contracts' && resource === 'signing-identities') {
      const visible = (list: Fields[]) =>
        list.filter(
          (item) => params.get('includeDisabled') === 'true' || (item.status ?? item.authorizationStatus) === 'ACTIVE'
        );
      if (!kind) return Object.fromEntries(Object.entries(directory).map(([key, list]) => [key, visible(list)]));
      const records = directory[kind];
      if (!records) return;
      if (method === 'GET') return pageOf(visible(records), params);
      const entry = id || body.id ? record(records, (item) => item.id === (id ?? body.id)) : undefined;
      const versionNo = entry ? advance(String(entry.versionNo), body.versionNo) : '1';
      const statusKey = kind === 'authorizations' ? 'authorizationStatus' : 'status';
      if (operation === 'disable' && entry) return Object.assign(entry, { [statusKey]: 'DISABLED', versionNo });
      const { registrationNo, registeredAddress, email, mobile, ...publicFields } = body;
      const data: Fields = { ...publicFields, versionNo };
      if (registrationNo) data.registrationNoMasked = masked(registrationNo);
      if (registeredAddress) data.registeredAddressMasked = masked(registeredAddress);
      if (email) data.emailMasked = masked(email);
      if (mobile) data.mobileMasked = masked(mobile);
      if (entry && entry[statusKey] !== 'ACTIVE') throw new MockFailure('已停用的签署配置不能修改');
      if (!entry && (kind === 'authorizations' || kind === 'seals') && !activeProfile('entities', data.signingEntityId))
        throw new MockFailure('请选择已启用的签署主体');
      if (kind === 'authorizations') {
        if (!entry && !activeProfile('signers', data.signerProfileId))
          throw new MockFailure('请选择已启用的签署人档案');
        // Clearing a date removes the previous bound, including when the request omitted the key.
        data.effectiveFrom = body.effectiveFrom;
        data.effectiveTo = body.effectiveTo;
        validateGrant(records, data, entry);
      } else validateIdentity(kind, records, data, entry);
      if (entry) return Object.assign(entry, data);
      const created = { ...data, id: next(), [statusKey]: 'ACTIVE' };
      records.unshift(created);
      return created;
    }
    if (area !== 'esign' || resource !== 'provider-bindings') return;
    if (kind === 'readiness') {
      const errors: Fields[] = [];
      for (const slot of ['accountSubjectRef', 'organizationSubjectRef', 'sealSubjectRef']) {
        const subjectRef = body[slot] as Fields;
        if (!subjectRef) continue;
        const type =
          slot === 'sealSubjectRef'
            ? 'SEAL_PROFILE'
            : slot === 'accountSubjectRef'
              ? 'SIGNER_PROFILE'
              : 'SIGNING_ENTITY';
        if (!bound(type, subjectRef.id)) errors.push({ slot, subjectRef, message: '缺少启用的供应商绑定' });
      }
      return { ready: !errors.length, errors };
    }
    const list = bindings[kind];
    if (!list) return;
    if (method === 'GET')
      return pageOf(
        list.filter((row) => row.provider === params.get('provider')),
        params
      );
    const { providerAccountId, providerOrganizationId, providerSealId, ...input } = body;
    const entry = body.id ? record(list, (item) => item.id === body.id) : undefined;
    const data: Fields = { ...input, versionNo: entry ? advance(String(entry.versionNo), input.versionNo) : '1' };
    if (providerAccountId) data.providerAccountIdMasked = masked(providerAccountId);
    if (providerOrganizationId) data.providerOrganizationIdMasked = masked(providerOrganizationId);
    if (providerSealId) data.providerSealIdMasked = masked(providerSealId);
    if (entry) return Object.assign(entry, data);
    const created = { ...provider, ...data, id: next() };
    list.unshift(created);
    return created;
  }
  return { handle, directory, canSign, resolveSigningOptions };
}
