import { webcrypto } from 'node:crypto';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { Fields } from './runtime';
import { createWorkflowApplication } from './workflowApplication';
import { demoWorkflow } from './workflowFixtures';
import { createWorkflowToolSamples } from './workflowToolSamples';
import { createWorkflowReleases } from './workflowReleases';
import { createWorkflows } from './workflows';

beforeEach(() => {
  vi.stubGlobal('crypto', webcrypto);
});
afterEach(() => {
  vi.unstubAllGlobals();
});

function catalogs(appId: string) {
  const app = createWorkflowApplication({ appId, appName: '应用' + appId, appCode: 'app-' + appId, appVersion: '1' });
  return (tenantId: string) =>
    app.forTenant(() => ({
      tenantId,
      tenantName: '租户' + tenantId,
      tenantCode: 'tenant-' + tenantId,
      tenantType: 'ORGANIZATION',
      tenantVersion: '1'
    }));
}
function application(appId: string) {
  const catalogFor = catalogs(appId);
  return (tenantId: string) => {
    const catalog = catalogFor(tenantId);
    const handle = createWorkflows(
      catalog,
      createWorkflowToolSamples(() => [], { enqueue: vi.fn(), listOwnOpenTodos: vi.fn() })
    );
    return async (url: string, body?: Fields, method = body ? 'POST' : 'GET') => {
      const [path, query] = url.split('?');
      return handle({
        method,
        path,
        params: new URLSearchParams(query),
        body: body ?? {},
        headers: new Headers(),
        signal: new AbortController().signal
      });
    };
  };
}

function draft(flowName: string, metadataScope: 'APP' | 'TENANT') {
  const { flowMode, nodes, graphDefinition } = demoWorkflow('request-review', flowName, '100', metadataScope, true);
  return { metadataScope, flowName, flowMode, nodes, graphDefinition };
}

const templates = '/workflow/templates/request-review';
const manual = '/workflows/runs/manual';
const preview = manual + '/preview?flowCode=request-review';

it('shares app drafts but keeps same-code tenant versions, history and writes in the owning catalog', async () => {
  const first = application('20');
  const a = first('101');
  const b = first('102');
  const other = application('30')('101');
  const shared = templates + '/versions/2?metadataScope=APP';
  const local = templates + '/versions/1?metadataScope=TENANT';
  const history = '/metadata-changes/WORKFLOW_TEMPLATE/request-review/revisions?metadataScope=APP';
  await a(templates + '/drafts', draft('共享审批', 'APP'));
  await a(templates + '/drafts', draft('部门审批', 'TENANT'));
  await expect(b(shared)).resolves.toMatchObject({ flowName: '共享审批', status: 'DRAFT' });
  await expect(a(local)).resolves.toMatchObject({ flowName: '部门审批', version: 1 });
  await expect(b(local)).rejects.toThrow('记录不存在');
  await expect(other(shared)).rejects.toThrow('记录不存在');
  await expect(other(local)).rejects.toThrow('记录不存在');
  await expect(other(shared, draft('越界修改', 'APP'), 'PUT')).rejects.toThrow('记录不存在');
  await expect(a(shared)).resolves.toMatchObject({ flowName: '共享审批' });
  await expect(b(history)).resolves.toMatchObject({
    total: '2',
    items: [{ identity: { appId: '20', scope: 'APP' } }, { identity: { appId: '20', scope: 'APP' }, versionNo: '1' }]
  });
  await expect(other(history)).resolves.toMatchObject({ total: '1', items: [{ identity: { appId: '30' } }] });
  await expect(a(templates + '/drafts', { flowName: '缺少范围' })).rejects.toThrow('请选择模板范围');
});

it('binds manual starts to the previewed app and tenant and keeps receipt and execution reads local', async () => {
  const first = application('20');
  const a = first('101');
  const b = first('102');
  const other = application('30')('101');
  const confirmed = (await a(preview)) as { confirmationDigest: string };
  expect(confirmed).toMatchObject({
    tenantId: '101',
    appId: '20',
    appName: '应用20',
    metadataScope: 'APP',
    version: 1
  });
  const command = {
    requestId: 'review-qa',
    flowCode: 'request-review',
    version: 1,
    confirmationDigest: confirmed.confirmationDigest,
    input: { title: '本租户的申请' }
  };
  for (const isolated of [b, other]) await expect(isolated(manual, command)).rejects.toThrow('工作流版本已变更');
  const accepted = await a(manual, command);
  expect(accepted).toMatchObject({ runId: '27' });
  const receipt = manual + '/receipts/' + command.requestId;
  await expect(first('101')(receipt)).resolves.toEqual(accepted);
  await expect(a('/workflows/runs/27')).resolves.toMatchObject({ tenantId: '101', sourceAppId: '20', flowVersion: 1 });
  for (const isolated of [b, other]) {
    await expect(isolated(receipt)).rejects.toThrow('未找到启动记录');
    await expect(isolated('/workflows/runs/27')).rejects.toThrow('记录不存在');
  }
  await expect(other('/workflows/runs/1')).resolves.toMatchObject({ tenantId: '101', sourceAppId: '30' });
});

it('protects only the exact version with active runs, including when the second tenant is opened after publication', async () => {
  const first = application('20');
  const a = first('101');
  const publish = async (session: typeof a) => {
    const saved = (await session(templates + '/drafts', draft('复核版本', 'APP'))) as {
      authoringDigest: string;
      revisionDigest: string;
    };
    await session(templates + '/versions/2/publish?metadataScope=APP', {
      expectedAuthoringDigest: saved.authoringDigest,
      expectedRevisionDigest: saved.revisionDigest
    });
  };
  await publish(a);
  const { confirmationDigest } = (await a(preview)) as { confirmationDigest: string };
  await a(manual, {
    flowCode: 'request-review',
    version: 2,
    confirmationDigest,
    requestId: 'running',
    input: { title: '复核' }
  });
  const b = first('102');
  await expect(b('/workflows/runs/1/template')).resolves.toMatchObject({ flowCode: 'request-review', version: 1 });
  const archive = templates + '/versions/2/archive?metadataScope=APP';
  await expect(b(archive, {})).rejects.toThrow('该版本仍有运行中的工作流');
  const other = application('30')('101');
  await publish(other);
  await expect(other(archive, {})).resolves.toMatchObject({ status: 'ARCHIVED' });
  await expect(a(preview)).resolves.toMatchObject({ version: 2 });
  await expect(other(preview)).resolves.toMatchObject({ version: 1 });
});

it('reserves a hidden installation version in the right App and detects a later draft before publication', async () => {
  const first = catalogs('21');
  const local = first('101');
  const peer = first('102');
  const other = catalogs('22')('101');
  const releases = createWorkflowReleases(local, () => true);
  const key = {
    metadataScope: 'APP' as const,
    resourceCode: 'request-review',
    resourceType: 'WORKFLOW_TEMPLATE',
    appCode: 'app-21'
  };
  const originDomain = 'workflow';
  const root = { ...key, originDomain, localVersionId: local.shared[0].id };
  const { version, payloadJson, capabilities } = await releases.exportVersion(root);
  const ref = { key, version, originDomain, portableDigest: 'approval' };
  expect(capabilities).toMatchObject([{ kind: 'WORKFLOW_RUNTIME', code: 'GRAPH', contractVersion: '1' }]);
  expect(JSON.parse(payloadJson)).toMatchObject({ flowName: '申请审批', nodes: local.shared[0].nodes });
  const id = await releases.sealCandidate!(ref, payloadJson, { bindings: [], dependencies: [] });
  const publish = () => releases.publication(ref, payloadJson, [], true, id);
  expect(publish()).toBeTypeOf('function');
  expect(peer.templates().find((row) => row.id === id)).toBeUndefined();
  expect(peer.latestVersion('APP', key.resourceCode)).toBe(2);
  expect(other.latestVersion('APP', key.resourceCode)).toBe(1);
  expect(local.latestVersion('TENANT', key.resourceCode)).toBe(0);
  const editor = createWorkflows(
    peer,
    createWorkflowToolSamples(() => [], { enqueue: vi.fn(), listOwnOpenTodos: vi.fn() })
  );
  const saved = await editor({
    method: 'POST',
    path: templates + '/drafts',
    params: new URLSearchParams(),
    body: draft('新的共享审批', 'APP'),
    headers: new Headers(),
    signal: new AbortController().signal
  });
  expect(saved).toMatchObject({ version: 3, status: 'DRAFT' });
  expect(publish).toThrow('安装后已变化');
  expect(local.shared.filter((row) => row.flowCode === key.resourceCode).map((row) => row.version)).toEqual([3, 1]);
  await expect(releases.exportVersion({ ...root, localVersionId: local.shared[0].id })).rejects.toThrow('未发布');
});
