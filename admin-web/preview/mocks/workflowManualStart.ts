import { canonicalJsonValue } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import type { TenantContext } from '../../src/shared/api/authTypes';
import { contentDigest, MockFailure, type DemoRequest, type Fields } from './runtime';
import { consoleApp, demoAdminUserId } from './tenants';
import { startFields } from './workflowData';
import type { Template } from './workflowFixtures';

export function createManualStart(
  templates: Template[],
  tenant: () => TenantContext,
  start: (template: Template, input: Fields) => { runId: string; startedAt: string }
) {
  const receipts = new Map<string, { inputKey: string; receipt: Fields }>();
  return async function manual({ params, body, path }: DemoRequest) {
    const [, , , , action, id] = path.split('/');
    if (action === 'receipts') {
      const accepted = receipts.get(decodeURIComponent(id));
      if (!accepted) throw new MockFailure('未找到启动记录', 404, 'WORKFLOW_START_NOT_FOUND');
      return accepted.receipt;
    }
    const flowCode = params.get('flowCode') ?? body.flowCode;
    const template = templates
      .filter((item) => item.flowCode === flowCode && item.status === 'PUBLISHED')
      .sort(
        (a, b) => Number(b.metadataScope === 'TENANT') - Number(a.metadataScope === 'TENANT') || b.version - a.version
      )[0];
    const confirmationDigest =
      template &&
      (await contentDigest({
        appId: consoleApp.appId,
        tenantId: tenant().tenantId,
        actorId: demoAdminUserId,
        template
      }));
    const requestId = String(body.requestId);
    const inputKey =
      action === 'preview'
        ? ''
        : canonicalJsonValue({
            flowCode,
            version: body.version,
            confirmationDigest: body.confirmationDigest,
            input: body.input
          });
    const accepted = action !== 'preview' && receipts.get(requestId);
    if (accepted) {
      if (inputKey !== accepted.inputKey)
        throw new MockFailure('此请求已使用不同参数启动', 409, 'WORKFLOW_START_REQUEST_CONFLICT');
      return accepted.receipt;
    }
    if (!template) throw new MockFailure('未找到已发布流程', 404, 'WORKFLOW_TEMPLATE_NOT_FOUND');
    const { version, metadataScope, flowName } = template;
    if (action === 'preview') {
      const fields = startFields(template);
      return {
        ...tenant(),
        appId: consoleApp.appId,
        appName: consoleApp.appName,
        flowCode,
        flowName,
        metadataScope,
        version,
        confirmationDigest,
        inputMode: fields.length ? 'DECLARED' : 'EMPTY',
        fields,
        effects: ['FORM', 'APPROVAL', 'TOOL', 'AGENT', 'SANDBOX', 'HTTP', 'SUB_WORKFLOW'].filter((type) =>
          template.nodes.some((node) => node.nodeType === type)
        )
      };
    }
    if (version !== body.version || body.confirmationDigest !== confirmationDigest)
      throw new MockFailure('工作流版本已变更', 409, 'WORKFLOW_TEMPLATE_BINDING_INVALID');
    const receipt = { requestId, flowCode, version, ...start(template, body.input as Fields) };
    receipts.set(requestId, { inputKey, receipt });
    return receipt;
  };
}
