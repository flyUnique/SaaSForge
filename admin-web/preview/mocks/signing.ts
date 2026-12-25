import { advance, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

const masked = (value: unknown) => (value ? '***' + String(value).slice(-1) : undefined);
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
      if (entry) return Object.assign(entry, data);
      const code = body.entityCode ?? body.signerCode ?? body.sealCode;
      if (code && records.some((item) => (item.entityCode ?? item.signerCode ?? item.sealCode) === code))
        throw new MockFailure('该编码已存在');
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
  return { handle, directory, canSign };
}
