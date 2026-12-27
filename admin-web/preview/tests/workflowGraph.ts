import type { Page } from '@playwright/test';
import { openMenu } from './console';

export const initial = { startInput: { schemaVersion: 1, mode: 'EMPTY', fields: [] } };
export const node = (
  nodeKey: string,
  type: string,
  sortNo: number,
  settings: Record<string, unknown> = {},
  actions: string[] = []
) => ({
  nodeKey,
  nodeType: type,
  nodeName: nodeKey,
  viewCode: nodeKey,
  ownerType: 'PLATFORM',
  sortNo,
  config: settings,
  required: true,
  nextRules: {},
  actionSchema: type === 'FORM' ? { actions } : {},
  extension: {}
});
export const edge = (sourceNodeKey: string, targetNodeKey: string, sourcePort: string) => ({
  edgeKey: sourceNodeKey + '-' + sourcePort,
  sourceNodeKey,
  targetNodeKey,
  sourcePort,
  inputMapping: {}
});
export async function importGraph(page: Page, nodes: ReturnType<typeof node>[], edges: ReturnType<typeof edge>[]) {
  await openMenu(page, '/platform/workflow-templates');
  const main = page.locator('main');
  const payload = {
    format: 'platform.workflow-template.v2',
    flowCode: 'waiting-step',
    sourceVersion: 1,
    template: {
      metadataScope: 'APP',
      flowName: '待办核对',
      flowMode: 'GRAPH',
      nodes,
      graphDefinition: {
        edges,
        limits: {},
        designerPayload: {}
      }
    }
  };
  await main.getByText('导入模板', { exact: true }).click();
  const dialog = page.getByRole('dialog').last();
  await dialog.getByLabel('模板 JSON').fill(JSON.stringify(payload));
  await dialog.getByText('导入为草稿').click();
  const canvas = page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
  await canvas.getByText('知道了', { exact: true }).click();
  return { main, dialog, canvas };
}
