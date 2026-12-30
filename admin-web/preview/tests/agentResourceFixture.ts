import { expect, type Page } from '@playwright/test';
import { openMenu, choose, selectMenu } from './console';
import { createAgentApplication, createAgentCatalog } from '../mocks/agentCatalog';

export async function resources(page: Page, tab = 'Skill 与 MCP') {
  await openMenu(page, '/platform/agents');
  const main = page.locator('main');
  await main.getByRole('tab', { name: tab }).click();
  const section = page.getByRole('dialog').last();
  const find = (key: string) => main.locator('tr[data-row-key]:visible').filter({ hasText: key });
  const action = (name: string) => section.getByRole('button', { name, exact: true });
  const field = (id: string) => section.locator('#' + id);
  const select = (id: string, label: string) => choose(page, field(id), label);
  const pick = (name: string, label: string) => choose(page, main.getByRole('combobox', { name, exact: true }), label);
  const confirm = async (verb: string) => {
    await section.locator('textarea').fill('已核对演示引用');
    await action('提交' + verb).click();
    await action('确认' + verb).click();
    await expect(section).toBeHidden();
  };
  const publish = async () => {
    await section.getByText('查看并发布暂存版本').click();
    await action('发布版本').click();
    await expect(action('确认发布版本')).toBeDisabled();
    await section.locator('textarea').fill('已完成能力核验');
    await action('确认发布版本').click();
    await expect(section.locator('button[aria-current="true"]')).toContainText('已启用');
    await expect(section.locator('button[aria-current="true"]')).not.toContainText('当前生效');
    await expect(action('发布版本')).toBeDisabled();
    await action('关闭').first().click();
  };
  return { main, section, find, field, select, pick, action, confirm, publish };
}

export async function pickCapabilityOption(page: Page, id: string, label: string, search = false) {
  const field = page
    .getByRole('dialog')
    .last()
    .locator('#' + id);
  await field.press('ArrowDown');
  if (search) await field.fill(label);
  const list = await selectMenu(page, field);
  await list.getByTitle(label, { exact: true }).click();
  await field.press('Escape');
}

export const addCapabilityPermission = (page: Page) =>
  pickCapabilityOption(page, 'requiredPermissions', 'agent:definition:read', true);

export function adminCatalog(tenantId: string) {
  return createAgentCatalog({
    app: createAgentApplication('10'),
    tenantId,
    canPublish: () => true,
    isPlatformAdmin: () => true
  });
}

export async function publishMcpTool(page: Page) {
  const { main, section, find, field, select, action, publish } = await resources(page);
  await main.getByText('新建 MCP').click();
  await field('code').fill('local-tools');
  await field('name').fill('演示工具');
  await field('endpointUri').fill('https://tools.example.invalid/mcp');
  await action('下一步').click();
  await action('新增认证 Header').click();
  await section.getByLabel('认证 Header 1').fill('X-Api-Key');
  await choose(page, section.getByRole('combobox', { name: '通用凭据 1' }), '演示 API_KEY · API_KEY');
  await action('新增出站规则').click();
  await section.getByLabel('Egress Policy键 1').fill('allowHosts');
  await section.getByLabel('Egress Policy值 1').fill('tools.example.invalid');
  await action('完成').click();
  const item = find('local-tools');
  await item.getByText('编辑').click();
  await field('name').fill('本地复核工具');
  await action('下一步').click();
  await expect(section).toContainText('x-api-key');
  await action('完成').click();
  await expect(item).toContainText('本地复核工具');
  await item.getByText('发现与暂存').click();
  await action('执行发现').click();
  await expect(section).toContainText('发现结果与当前连接配置一致');
  await select('toolName', 'lookup_document');
  await field('capabilityCode').fill('review.document');
  await field('capabilityName').fill('审核资料');
  await field('capabilityVersion').fill('1');
  await field('requiredPermissions').fill('agent:definition:read');
  await field('requiredPermissions').press('Enter');
  await field('requiredPermissions').press('Escape');
  await select('riskLevel', '只读');
  await select('minimumApprovalMode', '无需审批');
  await select('idempotencyMode', 'IDEMPOTENT');
  await select('dataClassification', '内部');
  await field('timeoutMillis').fill('10000');
  await field('maxInputBytes').fill('65536');
  await field('maxOutputBytes').fill('65536');
  await action('暂存所选工具').click();
  await expect(section).toContainText('已暂存 review.document v1');
  await publish();
  await expect(section).toContainText('已发布 review.document v1');
  return { main, section, find, action };
}
