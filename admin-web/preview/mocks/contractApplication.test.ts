import { webcrypto } from 'node:crypto';
import { afterEach, expect, it, vi } from 'vitest';
import { createDocumentApplication, createDocuments } from './documents';
import { createContractApplication, createContracts } from './contracts';
import { createFilesDemo } from './files';
import { createOperationsDemo } from './operations';
import type { Fields } from './runtime';

const cleanup: Array<() => void> = [];
afterEach(() => {
  for (const close of cleanup.splice(0)) close();
  vi.unstubAllGlobals();
});

function session(
  app: ReturnType<typeof createContractApplication>,
  tenantId: string,
  catalog?: ReturnType<typeof createDocumentApplication>
) {
  const files = createFilesDemo();
  const contracts = createContracts(tenantId, app, files, createOperationsDemo(tenantId, app.appId).enqueue);
  const documents = catalog && createDocuments(files, tenantId, catalog, contracts.referencesMapping);
  cleanup.push(contracts.close, files.close);
  return async (url: string, method = 'GET', body: Fields = {}) => {
    const [path, query] = url.split('?');
    const request = {
      path,
      method,
      body,
      params: new URLSearchParams(query),
      headers: new Headers(),
      signal: new AbortController().signal
    };
    return structuredClone(await (documents?.handle(request) ?? contracts.handle(request))) as Fields;
  };
}

it('应用共用模板和签署身份，其他应用同号记录独立，旧实例沿用签约快照', async () => {
  const app = createContractApplication('10');
  const first = session(app, '101');
  const other = session(createContractApplication('20'), '101');
  const templates = '/contracts/templates';
  const directory = '/contracts/signing-identities';
  const create = { templateCode: 'COMMON', bizScene: 'EXAMPLE', templateName: '协议甲' };
  const own = await first(templates, 'POST', create);
  const separate = await other(templates, 'POST', { ...create, templateName: '协议乙' });
  expect(separate.id).toEqual(own.id);
  await first(directory + '/entities/1101/disable', 'POST', { versionNo: '1' });
  await first(directory + '/seals/1301/disable', 'POST', { versionNo: '1' });
  const peer = session(app, '202');
  expect((await peer(directory)).entities).toEqual([]);
  expect((await peer(directory)).seals).toEqual([]);
  expect((await other(directory)).entities).toMatchObject([{ id: '1101', status: 'ACTIVE' }]);
  expect((await other(directory)).seals).toMatchObject([{ id: '1301', status: 'ACTIVE' }]);
  expect((await peer('/contracts/instances/6002')).signingEntitySnapshot).toMatchObject({
    id: '1101',
    status: 'ACTIVE'
  });
  const endpoint = templates + '/' + own.id;
  await peer(endpoint, 'PUT', { ...create, templateName: '修订甲', versionNo: own.versionNo });
  await expect(first(endpoint, 'PUT', { ...create, versionNo: own.versionNo })).rejects.toMatchObject({ status: 409 });
  expect((await first(templates)).items).toContainEqual(expect.objectContaining({ templateName: '修订甲' }));
  expect((await other(templates)).items).toContainEqual(
    expect.objectContaining({ templateName: '协议乙', versionNo: '0' })
  );
});

it('文档目录和版本归属按应用隔离，非上传租户修改映射不改变文件来源', async () => {
  vi.stubGlobal('crypto', webcrypto);
  const primary = createContractApplication('10');
  const secondary = createContractApplication('20');
  const documents = createDocumentApplication(primary.appId, '101');
  const others = createDocumentApplication(secondary.appId, '202');
  const owner = session(primary, '101', documents);
  const peer = session(primary, '102', documents);
  const isolated = session(secondary, '102', others);
  const endpoint = '/document/templates/4101';
  const history = '/metadata-changes/DOCUMENT_TEMPLATE/4101/versions';
  expect((await owner(endpoint)).currentFile).toMatchObject({ fileCode: 'demo-contract' });
  expect((await peer(endpoint)).currentFile).toBeNull();
  await peer(endpoint + '/mappings', 'POST', {
    mappingCode: 'STAFF',
    mappingName: '协作映射',
    definition: { fields: [] }
  });
  const item = await owner(endpoint);
  expect(item.mappings).toHaveLength(2);
  expect((await isolated(endpoint)).mappings).toHaveLength(1);
  for (const [read, appId, origin] of [
    [peer, '10', '101'],
    [isolated, '20', '202']
  ] as const) {
    const revision = await read(history + '/7101');
    expect(revision.identity).toMatchObject({ scope: 'APP', appId });
    const snapshot = JSON.parse((revision.snapshot as Fields).canonicalJson as string);
    expect(snapshot.template).toMatchObject({ appId, source: { fileTenantId: origin } });
    expect(snapshot.mappings).toMatchObject([{ appId }]);
    const template = await read('/contracts/templates', 'POST', {
      templateCode: 'NEW_CONTRACT',
      templateName: '新合同',
      bizScene: 'EXAMPLE'
    });
    const version = await read('/contracts/templates/' + template.id + '/versions', 'POST', { versionName: '首版' });
    const contract = await read('/metadata-changes/CONTRACT_TEMPLATE/' + template.id + '/versions/' + version.id);
    expect(contract.identity).toMatchObject({ scope: 'APP', appId });
  }
  const draft = await peer(history + '/' + item.draftRevisionId);
  const snapshot = JSON.parse((draft.snapshot as Fields).canonicalJson as string);
  expect(snapshot.template.source.fileTenantId).toBe('101');
  expect(snapshot.mappings).toContainEqual(expect.objectContaining({ mappingCode: 'STAFF', appId: '10' }));
});

it('创建时解析当前发布版的签署默认项，按模板、主体和运行时可选策略限制显式改选', async () => {
  const app = createContractApplication('10');
  const first = session(app, '101');
  const peer = session(app, '102');
  const url = '/contracts/instances';
  const request = {
    contractTemplateCode: 'SERVICE',
    bizType: 'SERVICE',
    bizId: '210',
    variables: {},
    idempotencyKey: 'contract-210'
  };
  const { authorizations, seals } = app.signing.directory;
  authorizations.push({ ...authorizations[0], id: '1252', capacity: 'REPRESENTATIVE' });
  seals.push({ ...seals[0], id: '1302', sealName: '备用签约章' });
  const defaults = { signingEntityId: '1101', signingAuthorizationId: '1251', sealProfileId: '1301' };
  const change = (values: Fields) => first(url, 'POST', { ...request, ...defaults, ...values });
  await expect(change({ signingAuthorizationId: '1252' })).rejects.toThrow('发布版本');
  await expect(change({ sealProfileId: '1302' })).rejects.toThrow('发布版本');
  await expect(change({ signingEntityId: '1102' })).rejects.toThrow('发布版本');
  const options = app.original.signingOptions as Record<string, Fields[]>;
  options.signers.push({ signingAuthorizationId: '1252', defaultOption: false });
  options.seals.push({ sealProfileId: '1302', defaultOption: false });
  const policy = app.original.signingPolicy as Fields;
  policy.allowRuntimeSelection = false;
  await expect(change({ signingAuthorizationId: '1252' })).rejects.toThrow('默认');
  await expect(change({ sealProfileId: '1302' })).rejects.toThrow('默认');
  await expect(first(url)).resolves.toMatchObject({ total: '2' });
  const created = await first(url, 'POST', request);
  expect(created).toMatchObject({ contractInstanceId: '6003', status: 'SIGNING' });
  expect(await first(url + '/6003')).toMatchObject({
    signingEntityId: '1101',
    signerProfileId: '1201',
    sealProfileId: '1301'
  });
  policy.allowRuntimeSelection = true;
  const alternate = { ...request, signingAuthorizationId: '1252', sealProfileId: '1302' };
  const chosen = await peer(url, 'POST', alternate);
  expect(await peer(url + '/' + chosen.contractInstanceId)).toMatchObject({
    sealProfileId: '1302',
    status: 'GENERATED'
  });
  await peer('/contracts/signing-identities/authorizations/1251/disable', 'POST', { versionNo: '1' });
  await expect(first(url, 'POST', request)).resolves.toEqual(created);
  await expect(change({ idempotencyKey: 'late' })).rejects.toThrow('授权');
  await expect(first(url, 'POST', { ...request, idempotencyKey: 'late' })).rejects.toThrow('授权');
  await expect(first(url)).resolves.toMatchObject({ total: '3' });
  await expect(session(createContractApplication('20'), '101')(url, 'POST', request)).resolves.toMatchObject({
    status: 'SIGNING'
  });
});
