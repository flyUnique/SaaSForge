import { expect, type Page } from '@playwright/test';
import { test, openMenu, choose } from './console';

async function newProfile(page: Page) {
  await openMenu(page, '/platform/file-parsing/profiles');
  const main = page.locator('main');
  const open = main.getByRole('button', { name: '新建配置' });
  await open.click();
  const modal = page.getByRole('dialog', { name: '新建文件解析配置' });
  const code = modal.getByLabel('profileCode');
  const name = modal.getByLabel('显示名称');
  const next = modal.getByRole('button', { name: '继续配置' });
  const configure = async (profileCode: string, displayName: string) => {
    await code.fill(profileCode);
    await name.fill(displayName);
    await choose(page, modal.getByRole('combobox', { name: 'businessHandlerCode' }), 'generic-file-parse');
    await next.click();
    await expect(modal.getByLabel('最大页数')).toBeVisible();
  };
  return { main, open, modal, code, name, next, configure };
}

test('新增解析配置前校验基础信息，返回上一步保留输入，放弃修改后重新创建不带旧值', async ({ consolePage: page }) => {
  const { open, modal, code, next, configure } = await newProfile(page);
  await next.click();
  await expect(modal).toContainText('请输入 profileCode');
  await expect(modal).toContainText('请输入显示名称');
  await expect(modal).toContainText('请选择业务处理器');
  await expect(code).toBeFocused();
  await configure('qa-discard', '待取消配置');
  const pages = modal.getByLabel('最大页数');
  const original = await pages.inputValue();
  await pages.fill('47');
  await modal.getByRole('button', { name: '下一步' }).click();
  await expect(modal.getByRole('region', { name: '阶段处理配置' })).toBeVisible();
  await modal.getByRole('button', { name: '上一步' }).click();
  await expect(pages).toHaveValue('47');
  await modal.getByText('返回基础信息').click();
  await expect(code).toHaveValue('qa-discard');
  await expect(code).toBeFocused();
  await next.click();
  await expect(pages).toHaveValue('47');
  await expect(modal.getByRole('tab', { name: '输入策略' })).toBeFocused();
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(pages).toHaveValue('47');
  await modal.getByText('返回基础信息').click();
  await modal.getByRole('button', { name: '取消' }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(modal).toBeHidden();
  await expect(open).toBeFocused();
  await open.click();
  await expect(code).toHaveValue('');
  await configure('qa-reset', '新建配置重置');
  await expect(pages).toHaveValue(original);
});

test('新配置逐区填写、保存并校验草稿，取消和确认发布，进入详情克隆下一版本', async ({ consolePage: page }) => {
  const { main, modal, configure } = await newProfile(page);
  await configure('qa-profile', '样例审核配置');
  const tab = (name: string) => modal.getByRole('tab', { name, exact: true });
  await modal.getByLabel('最大页数').fill('42');
  await tab('阶段处理').click();
  await expect(modal.getByRole('region', { name: '阶段处理配置' })).toBeVisible();
  await tab('输出结构').click();
  await expect(modal.getByRole('region', { name: '输出结构配置' })).toBeVisible();
  await tab('质量与留存').click();
  await modal.getByLabel('最低质量分').fill('83');
  await modal.getByLabel('中间产物保留天数').fill('23');
  await tab('输入策略').click();
  await expect(modal.getByLabel('最大页数')).toHaveValue('42');
  await tab('质量与留存').click();
  await modal.getByRole('button', { name: '创建草稿' }).click();
  await expect(page).toHaveURL(/profiles\/[^/?#]+\/editor/);
  await expect(main).toContainText('草稿 v1');
  const pages = main.getByLabel('最大页数');
  const section = (name: string) =>
    main.getByRole('menu', { name: '配置分区' }).getByRole('menuitem', { name, exact: true }).click();
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  await expect(pages).toHaveValue('42');
  await section('质量与留存');
  await expect(main.getByLabel('最低质量分')).toHaveValue('83');
  await expect(main.getByLabel('中间产物保留天数')).toHaveValue('23');
  await section('输入策略');
  await pages.fill('44');
  await expect(button('校验草稿')).toBeDisabled();
  await button('保存草稿').click();
  await button('校验草稿').click();
  await expect(main).toContainText('草稿校验通过');
  await button('发布').click();
  const confirm = page.locator('.ant-popconfirm:visible');
  await confirm.getByRole('button', { name: '取消' }).click();
  await expect(main).toContainText('草稿 v1');
  await button('发布').click();
  await confirm.getByRole('button', { name: '发布' }).click();
  await expect(main).toContainText('已发布 v1');
  await expect(pages).toBeDisabled();
  await button('返回列表').click();
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'qa-profile' });
  await row.getByText('查看', { exact: true }).click();
  await page.getByRole('dialog').getByText('查看完整详情').click();
  await button('编辑配置').click();
  await main.getByText('创建草稿', { exact: true }).click();
  await expect(main).toContainText('草稿 v2');
  await expect(pages).toHaveValue('44');
  const info = async (revision: string) => {
    await button('版本信息').click();
    const popover = page.locator('.ant-popover:visible');
    const value = (label: string) =>
      popover
        .getByRole('row')
        .filter({ has: page.getByText(label, { exact: true }) })
        .locator('.ant-descriptions-item-content');
    await expect(value('版本修订号')).toHaveText(revision);
    const hash = value('内容摘要');
    await expect(hash).toHaveText(/^[a-f0-9]{64}$/);
    const result = await hash.innerText();
    await button('版本信息').click();
    await expect(popover).toBeHidden();
    return result;
  };
  const selectOld = () => choose(page, main.getByRole('combobox', { name: '查看配置版本' }), '已发布 v1 · 303');
  await pages.fill('45');
  await selectOld();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(pages).toHaveValue('45');
  await selectOld();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(pages).toHaveValue('44');
  await expect(pages).toBeDisabled();
  await expect(page).toHaveURL(/versionId=303/);
  await button('查看最新版本').click();
  await expect(pages).toBeEnabled();
  await expect(page).not.toHaveURL(/versionId=/);
  await pages.fill('46');
  await button('保存草稿').click();
  const digest = await info('1');
  await button('保存草稿').click();
  expect(await info('2')).toBe(digest);
  await button('校验草稿').click();
  await button('发布').click();
  await confirm.getByRole('button', { name: '发布' }).click();
  await expect(main).toContainText('已发布 v2');
  expect(await info('3')).toBe(digest);
  await selectOld();
  await expect(pages).toHaveValue('44');
  expect(await info('2')).not.toBe(digest);
  await button('查看最新版本').click();
  await expect(pages).toHaveValue('46');
});

test('跨区创建遇到缺少页数和重复编码时保留表单，修正后仅创建一条草稿', async ({ consolePage: page }) => {
  const { main, modal, code, name, next, configure } = await newProfile(page);
  await configure('demo-batch-document', '校验输入');
  const pages = modal.getByLabel('最大页数');
  const submit = async () => {
    await modal.getByRole('tab', { name: '质量与留存' }).click();
    await modal.getByRole('button', { name: '创建草稿' }).click();
  };
  await pages.clear();
  await submit();
  await expect(modal).toContainText('请输入最大页数');
  await expect(pages).toBeFocused();
  await pages.fill('24');
  await submit();
  await expect(modal).toContainText('方案编码已存在');
  await modal.getByText('返回基础信息').click();
  await expect(name).toHaveValue('校验输入');
  await code.fill('qa-retry');
  await next.click();
  await expect(modal).not.toContainText('方案编码已存在');
  await modal.getByRole('tab', { name: '输入策略' }).click();
  await expect(pages).toHaveValue('24');
  await submit();
  await expect(modal).toBeHidden();
  await expect(main.getByLabel('最大页数')).toHaveValue('24');
  await main.getByRole('button', { name: '返回列表' }).click();
  await expect(main.locator('tr[data-row-key]').filter({ hasText: '校验输入' })).toHaveCount(1);
});

async function editBatchProfile(page: Page, narrow: boolean) {
  await openMenu(page, '/platform/file-parsing/profiles');
  if (narrow) await page.setViewportSize({ width: 657, height: 989 });
  const main = page.locator('main');
  const rows = narrow
    ? main.getByRole('region', { name: '解析配置列表' }).getByRole('listitem')
    : main.locator('tr[data-row-key]');
  const row = rows.filter({ hasText: '批量文档解析' });
  const edit = row.getByRole('button', { name: '编辑', exact: true });
  await edit.click();
  const drawer = page.getByRole('dialog', { name: /编辑解析配置/ });
  await expect(drawer.getByLabel('最大页数')).toHaveValue('20');
  const fullEditor = async () => {
    await drawer.getByRole('button', { name: '打开完整编辑' }).click();
    await expect(drawer).toBeHidden();
    await expect(main).toContainText('编辑 · 批量文档解析');
  };
  return { main, row, drawer, edit, fullEditor };
}

for (const narrow of [true, false]) {
  test(
    (narrow ? '窄屏' : '桌面') + '先关闭版本信息，再退出配置抽屉，完整编辑也能键盘收起版本信息',
    async ({ consolePage: page }) => {
      const { main, drawer, edit, fullEditor } = await editBatchProfile(page, narrow);
      const info = page.getByRole('tooltip').filter({ hasText: '显示版本 ID' });
      const open = drawer.getByRole('button', { name: '版本信息' });
      await open.click();
      await expect(info).toContainText('301');
      await page.keyboard.press('Escape');
      await expect(info).toBeHidden();
      await expect(drawer).toBeVisible();
      await expect(open).toBeFocused();
      await expect(open).toHaveAttribute('aria-expanded', 'false');
      await page.keyboard.press('Escape');
      await expect(drawer).toBeHidden();
      await expect(edit).toBeFocused();
      await edit.press('Enter');
      await fullEditor();
      const version = main.getByRole('button', { name: '版本信息' });
      await version.press('Enter');
      await expect(info).toBeVisible();
      await expect(version).toHaveAttribute('aria-expanded', 'true');
      await page.keyboard.press('Escape');
      await expect(info).toBeHidden();
      await expect(version).toBeFocused();
      await version.press('Space');
      await expect(info).toBeVisible();
      await page.keyboard.press('Tab');
      await expect(info).toBeHidden();
      await expect(main.getByRole('button', { name: '返回列表' })).toBeVisible();
    }
  );
}
