import { afterEach, expect, it } from 'vitest';
import { createContractApplication, createContracts } from './contracts';
import { createFilesDemo } from './files';
import { createOperationsDemo } from './operations';
import type { Fields } from './runtime';

const cleanup: Array<() => void> = [];
afterEach(() => {
  for (const close of cleanup.splice(0)) close();
});

function session(app: ReturnType<typeof createContractApplication>, tenantId: string) {
  const files = createFilesDemo();
  const contracts = createContracts(tenantId, app, files, createOperationsDemo(tenantId, app.appId).enqueue);
  cleanup.push(contracts.close, files.close);
  return async (url: string, method = 'GET', body: Fields = {}) => {
    const [path, query] = url.split('?');
    return structuredClone(
      await contracts.handle({
        path,
        method,
        body,
        params: new URLSearchParams(query),
        headers: new Headers(),
        signal: new AbortController().signal
      })
    ) as Fields;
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
