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
