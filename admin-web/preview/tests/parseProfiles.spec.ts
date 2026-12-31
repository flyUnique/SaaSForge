import { expect, type Page } from '@playwright/test';
import { holdRead, holdRequest, interrupt } from './mockTransport';
import { advance } from '../mocks/runtime';
import {
  test,
  openMenu,
  choose,
  mockClipboard,
  switchTenant,
  selectMenu,
  currentTenantLabel,
  watchVisibleDialog,
  expectReadyButton,
  expectSectionMenu
} from './console';

test('解析配置列表改用手机卡片时，复制和编辑入口仍指向同一配置', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/profiles');
  const list = page.getByRole('region', { name: '解析配置列表' });
  const table = list.locator('tr[data-row-key]');
  const cards = list.getByRole('listitem');
  await table.first().getByRole('button', { name: '复制当前版本' }).focus();
  await page.setViewportSize({ width: 390, height: 780 });
  await expect(cards.first().getByRole('button', { name: '复制当前版本' })).toBeFocused();
  const profile = cards.filter({ hasText: '批量文档解析' });
  await profile.getByRole('button', { name: '编辑', exact: true }).focus();
  await page.setViewportSize({ width: 1440, height: 930 });
  const edit = table.filter({ hasText: '批量文档解析' }).getByRole('button', { name: '编辑', exact: true });
  await expect(edit).toBeFocused();
  await expect(edit).toBeInViewport();
});

async function newProfile(page: Page) {
  await openMenu(page, '/platform/file-parsing/profiles');
  const main = page.locator('main');
  const open = main.getByRole('button', { name: '新建配置', exact: true });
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
  await modal.getByLabel('中间产物保留天数').fill('6');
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
  await expect(main.getByLabel('中间产物保留天数')).toHaveValue('6');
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
  await expect(modal).toContainText('请输入 1 至 200 的整数');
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

async function editBatchProfile(page: Page, narrow: boolean, width = 657) {
  await openMenu(page, '/platform/file-parsing/profiles');
  if (narrow) await page.setViewportSize({ width, height: 989 });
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
      await expectReadyButton(edit);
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

test('窄屏配置更多操作键盘打开，历史关闭、刷新和停用确认均回到原菜单', async ({ consolePage: page }) => {
  const { main, fullEditor } = await editBatchProfile(page, true);
  await fullEditor();
  const more = main.getByRole('button', { name: '更多操作', exact: true });
  const item = (name: string) => page.getByRole('menuitem', { name, exact: true });
  const refresh = item('刷新配置');
  const history = item('版本历史');
  await more.press('ArrowDown');
  await expect(refresh).toBeFocused();
  await page.keyboard.press('ArrowDown');
  await expect(history).toBeFocused();
  await page.keyboard.press('Enter');
  const drawer = page.getByRole('dialog').filter({ hasText: '比较所选版本' });
  await expect(drawer.getByRole('button', { name: '比较所选版本' })).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(more).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(refresh).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(refresh).toBeHidden();
  await expect(more).toBeFocused();
  await more.click();
  await refresh.click();
  await expect(refresh).toBeHidden();
  await expect(more).toBeEnabled();
  await expect(more).toBeFocused();
  await more.click();
  await item('停用配置').click();
  const confirm = page.getByRole('dialog', { name: '确认停用该配置？' });
  await expect(confirm.getByRole('button', { name: '取消' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(confirm).toBeHidden();
  await expect(more).toBeFocused();
  await more.click();
  await item('停用配置').click();
  await confirm.getByRole('button', { name: '停用' }).click();
  await expect(main.getByText('停用', { exact: true })).toBeVisible();
  await expect(more).toBeFocused();
  async function verifyHistory(enabled: boolean) {
    await more.click();
    await history.click();
    const list = drawer.locator('.metadata-version-list li');
    await expect(list).toHaveCount(1);
    await expect(list).toContainText('已发布');
    await expect(list.filter({ hasText: '当前生效' })).toHaveCount(enabled ? 1 : 0);
    await expect(drawer.getByRole('button', { name: '发布', exact: true })).toBeDisabled();
    await expect(drawer).toContainText('仅当前草稿可发布');
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden();
    await expect(more).toBeFocused();
  }
  await verifyHistory(false);
  await more.click();
  await item('启用配置').click();
  await expect(main.getByText('启用', { exact: true })).toBeVisible();
  await expect(more).toBeFocused();
  await verifyHistory(true);
});

test('从历史发布解析配置，切换旧版不可发布，取消或确认后回到所选版本并同步编辑器', async ({ consolePage: page }) => {
  const { main, fullEditor } = await editBatchProfile(page, false);
  await fullEditor();
  await main.getByRole('button', { name: '创建草稿' }).click();
  const pages = main.getByLabel('最大页数');
  await pages.fill('33');
  await expect(main.getByRole('button', { name: '发布', exact: true })).toBeDisabled();
  await main.getByRole('button', { name: '更多操作' }).click();
  await page.getByRole('menuitem', { name: '版本历史' }).click();
  const readOnly = page.getByRole('dialog').filter({ hasText: '比较所选版本' });
  await expect(readOnly.getByRole('button', { name: '发布', exact: true })).toBeDisabled();
  await expect(readOnly).toContainText('编辑器中有未保存的修改，请先保存草稿再发布');
  await readOnly.getByRole('checkbox', { name: '选择版本 1 参与比较' }).check();
  await readOnly.getByRole('checkbox', { name: '选择版本 2 参与比较' }).check();
  await readOnly.getByRole('button', { name: '比较所选版本' }).click();
  await expect(readOnly).toContainText('两个版本内容相同');
  await page.keyboard.press('Escape');
  await expect(readOnly).toBeHidden();
  await expect(pages).toHaveValue('33');
  await main.getByRole('button', { name: '保存草稿' }).click();
  await expect(main.getByRole('button', { name: '校验草稿' })).toBeEnabled();
  const more = main.getByRole('button', { name: '更多操作', exact: true });
  await more.click();
  await page.getByRole('menuitem', { name: '版本历史' }).click();
  const history = page.getByRole('dialog').filter({ hasText: '比较所选版本' });
  const versions = history.locator('.metadata-version-list li');
  await expect(versions).toHaveCount(2);
  await expect(versions.last()).toContainText('当前生效');
  const publish = history.getByRole('button', { name: '发布', exact: true });
  await history.getByRole('button', { name: '查看版本 1' }).click();
  await expect(publish).toBeDisabled();
  await history.getByRole('button', { name: '查看版本 2' }).click();
  await publish.click();
  const confirmation = page.getByRole('dialog', { name: '确认发布' });
  const confirm = confirmation.getByRole('button', { name: '确认发布' });
  await expect(confirm).toBeDisabled();
  await confirmation.getByRole('button', { name: '取消' }).click();
  await expect(confirmation).toBeHidden();
  await expect(publish).toBeFocused();
  await expect(versions.first()).toContainText('草稿');
  await publish.click();
  await confirmation.getByLabel('操作原因').fill('调整文档页数');
  await confirm.click();
  await expect(confirmation).toBeHidden();
  await expect(versions.first()).toContainText('当前生效');
  await expect(versions.last()).not.toContainText('当前生效');
  await expect(publish).toBeDisabled();
  await expect(history.getByRole('button', { name: '查看版本 2' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(history).toBeHidden();
  await expect(more).toBeFocused();
  await expect(main).toContainText('已发布 v2');
  await expect(pages).toBeDisabled();
  await expect(pages).toHaveValue('33');
});

test('创建、保存、校验和发布配置草稿保留操作位置，比较两版可见实际修改', async ({ consolePage: page }) => {
  const { main, fullEditor, edit, row } = await editBatchProfile(page, true);
  await fullEditor();
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const create = button('创建草稿');
  const save = button('保存草稿');
  const validate = button('校验草稿');
  const publish = button('发布');
  const pages = main.getByLabel('最大页数');
  await create.click();
  await expect(main).toContainText('草稿 v2');
  await expect(save).toBeFocused();
  await pages.fill('24');
  await expect(validate).toBeDisabled();
  await expect(publish).toBeDisabled();
  await save.click();
  await expect(validate).toBeEnabled();
  await expect(save).toBeFocused();
  await validate.click();
  await expect(main).toContainText('草稿校验通过');
  await expect(validate).toBeFocused();
  const more = button('更多操作');
  await more.click();
  await page.getByRole('menuitem', { name: '版本历史' }).click();
  const drawer = page.getByRole('dialog').filter({ hasText: '比较所选版本' });
  const compare = drawer.getByRole('button', { name: '比较所选版本' });
  const check = (version: string) => drawer.getByRole('checkbox', { name: '选择版本 ' + version + ' 参与比较' });
  await check('2').check();
  await expect(compare).toBeDisabled();
  await check('1').check();
  await compare.click();
  const diff = drawer.getByRole('region', { name: '版本差异' });
  await expect(diff).toContainText('版本 1 → 版本 2');
  await expect(diff.locator('tr[data-row-key]')).toHaveCount(1);
  const change = diff.getByRole('row').filter({ hasText: 'maxPages' });
  await expect(change.getByRole('cell').first()).toHaveText('输入策略 / maxPages');
  await expect(change.getByRole('cell').nth(1)).toHaveText('20');
  await expect(change.getByRole('cell').nth(2)).toHaveText('24');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(more).toBeFocused();
  const confirm = page.locator('.ant-popconfirm:visible');
  await publish.click();
  await confirm.getByRole('button', { name: '取消' }).click();
  await expect(publish).toBeFocused();
  await publish.click();
  await confirm.getByRole('button', { name: '发布' }).click();
  await expect(main).toContainText('已发布 v2');
  await expect(pages).toBeDisabled();
  await expect(pages).toHaveValue('24');
  await expect(create).toBeFocused();
  await button('返回列表').click();
  await expect(row).toContainText('303');
  await expect(edit).toBeFocused();
});

test('配置抽屉新建草稿后聚焦保存，保存后关闭回到原行', async ({ consolePage: page }) => {
  const { drawer, edit } = await editBatchProfile(page, false);
  await drawer.getByRole('button', { name: '创建草稿' }).click();
  const save = drawer.getByRole('button', { name: '保存草稿' });
  await expect(save).toBeFocused();
  await drawer.getByLabel('最大页数').fill('25');
  await save.click();
  await expect(page.getByText('草稿已保存')).toBeVisible();
  await expect(save).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(edit).toBeFocused();
});

test('新启用的阶段在切换、开关及校验失败后保留参数，保存并重新打开读回同一份草稿', async ({ consolePage: page }) => {
  const { drawer, edit } = await editBatchProfile(page, true);
  await drawer.getByRole('button', { name: '创建草稿' }).click();
  const save = drawer.getByRole('button', { name: '保存草稿' });
  await expect(save).toBeFocused();
  const tab = (name: string) => drawer.getByRole('tab', { name, exact: true }).click();
  const stage = (name: string) => choose(page, drawer.getByRole('combobox', { name: '当前处理阶段' }), name);
  const preprocessing = drawer.getByRole('switch', { name: '启用预处理阶段' });
  const parameters = drawer.getByRole('button', { name: /安全参数/ });
  const key = drawer.getByLabel('PREPROCESS 参数键 1');
  const value = drawer.getByLabel('PREPROCESS 参数值 1');
  await tab('阶段处理');
  await stage('2. 预处理');
  await preprocessing.click();
  await expect(drawer).toContainText('权重 20%');
  await parameters.click();
  await drawer.getByRole('button', { name: '新增参数' }).click();
  await expect(key).toBeFocused();
  await value.fill('precision');
  await stage('3. 上下文初始化');
  await drawer.getByRole('switch', { name: '启用上下文初始化阶段' }).click();
  await stage('2. 预处理');
  await expect(drawer).toContainText('权重 17%');
  await expect(value).toHaveValue('precision');
  await preprocessing.click();
  await expect(value).toBeHidden();
  await preprocessing.click();
  await expect(value).toHaveValue('precision');
  await parameters.click();
  await expect(value).toBeHidden();
  await tab('输入策略');
  await save.click();
  await expect(key).toBeFocused();
  await expect(key).toHaveAttribute('aria-invalid', 'true');
  await expect(value).toHaveValue('precision');
  await key.fill('mode');
  await expect(drawer.getByText('请输入配置 key')).toHaveCount(0);
  await expect(drawer.getByRole('combobox', { name: '处理器', exact: true })).toBeEnabled();
  await tab('输入策略');
  await drawer.getByLabel('允许的内容类型').press('Backspace');
  await drawer.getByLabel('最大文件大小 (MB)').fill('12.75');
  await drawer.getByLabel('单页最大像素').fill('21000000');
  await drawer.getByLabel('最大页数').fill('24');
  await tab('输出结构');
  await drawer.getByRole('button', { name: '新增 Schema 字段' }).click();
  await drawer.getByLabel('输出 Schema键 3').fill('description');
  await drawer.getByLabel('输出 Schema值 3').fill('文档解析验收');
  await save.click();
  await expect(page.getByText('草稿已保存')).toBeVisible();
  await expect(save).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(edit).toBeFocused();
  await edit.click();
  await expect(drawer.getByLabel('最大文件大小 (MB)')).toHaveValue('12.75');
  await expect(drawer.getByLabel('最大页数')).toHaveValue('24');
  await expect(drawer.getByLabel('单页最大像素')).toHaveValue('21000000');
  await expect(drawer.getByText('image/webp', { exact: true })).toBeHidden();
  await tab('输出结构');
  await expect(drawer.getByLabel('输出 Schema值 3')).toHaveValue('文档解析验收');
  await tab('阶段处理');
  await stage('2. 预处理');
  await expect(preprocessing).toBeChecked();
  await parameters.click();
  await expect(key).toHaveValue('mode');
  await expect(value).toHaveValue('precision');
});

test('人审开关校验定位、改正后清错，保留质量和留存设置', async ({ consolePage: page }) => {
  const { drawer } = await editBatchProfile(page, true);
  await drawer.getByRole('button', { name: '创建草稿' }).click();
  const save = drawer.getByRole('button', { name: '保存草稿' });
  await expect(save).toBeEnabled();
  await drawer.getByRole('tab', { name: '质量与留存' }).click();
  const review = drawer.getByRole('switch', { name: '需要人工审核' });
  await review.click();
  await drawer.getByLabel('最低质量分').fill('88');
  await drawer.getByLabel('中间产物保留天数').fill('5');
  await drawer.getByRole('tab', { name: '输出结构' }).click();
  await save.click();
  await expect(review).toBeFocused();
  await expect(review).toHaveAttribute('aria-invalid', 'true');
  await expect(review).toHaveAccessibleDescription(/必须开启人工审核/);
  await page.keyboard.press('Space');
  await expect(review).toBeChecked();
  await expect(drawer.getByText('当前后端要求必须开启人工审核')).toBeHidden();
  await expect(drawer.getByText('请完善配置表单后再提交')).toBeHidden();
  await save.click();
  await expect(page.getByText('草稿已保存')).toBeVisible();
  await expect(drawer.getByLabel('最低质量分')).toHaveValue('88');
  await expect(drawer.getByLabel('中间产物保留天数')).toHaveValue('5');
});

test('完整阶段开关、处理器、路由策略和权重随创建与再次保存保持一致', async ({ consolePage: page }) => {
  const { main, modal, configure } = await newProfile(page);
  await configure('qa-pipeline', '阶段配置验收');
  await modal.getByRole('tab', { name: '阶段处理' }).click();
  const stages = [
    '输入校验',
    '预处理',
    '上下文初始化',
    '预解析',
    '路由',
    '抽取',
    '清洗',
    '归一化',
    '字段映射',
    '聚合',
    '业务匹配',
    '业务校验',
    '构建候选'
  ];
  const required = new Set(['输入校验', '抽取', '业务校验', '构建候选']);
  const nav = page.getByRole('navigation', { name: '处理阶段' });
  const toggle = (stage: string) => nav.getByRole('switch', { name: '启用' + stage + '阶段' });
  const select = async (stage: string) => {
    const button = nav.getByRole('button', { name: '选择' + stage + '阶段' });
    await button.click();
    await expect(button).toHaveAttribute('aria-current', 'step');
    return page.getByRole('region', { name: stage + '阶段', exact: true });
  };
  await expect(nav.getByRole('switch')).toHaveCount(13);
  for (const stage of stages) {
    const card = await select(stage);
    const enabled = toggle(stage);
    if (required.has(stage)) {
      await expect(enabled).toBeDisabled();
    } else {
      await expect(enabled).not.toBeChecked();
      await expect(card).toContainText('此阶段未启用');
      await enabled.click();
    }
    await expect(enabled).toBeChecked();
    await expect(card.getByRole('combobox', { name: '处理器', exact: true })).toBeEnabled();
    await expect(card).toContainText('builtin.');
    await expect(card).toContainText('local-only-v1');
    if (stage === '清洗') await choose(page, card.getByRole('combobox', { name: '路由策略' }), 'sandbox-only-v1');
  }
  await modal.getByRole('tab', { name: '质量与留存' }).click();
  await modal.getByRole('button', { name: '创建草稿' }).click();
  await expect(main).toContainText('草稿 v1');
  const checkWeights = async (skip?: string) => {
    await main.getByRole('menuitem', { name: '阶段处理', exact: true }).click();
    let total = 0;
    for (const stage of stages) {
      const card = await select(stage);
      if (skip === stage) {
        await expect(toggle(stage)).not.toBeChecked();
        await expect(card).toContainText('此阶段未启用');
        continue;
      }
      await expect(toggle(stage)).toBeChecked();
      const weight = await card.getByText(/^权重 \d+%$/).innerText();
      const n = parseInt(weight.slice(3), 10);
      expect(n).toBeGreaterThan(0);
      total += n;
      await expect(card).toContainText(stage === '清洗' ? 'sandbox-only-v1' : 'local-only-v1');
    }
    expect(total).toBe(100);
  };
  await checkWeights();
  await toggle('归一化').click();
  await expect(main.getByRole('button', { name: '校验草稿' })).toBeDisabled();
  await main.getByRole('button', { name: '保存草稿' }).click();
  await main.getByRole('button', { name: '校验草稿' }).click();
  await expect(main).toContainText('草稿校验通过');
  await main.getByRole('button', { name: '返回列表' }).click();
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'qa-pipeline' });
  await row.getByRole('button', { name: '编辑', exact: true }).click();
  await page.getByRole('dialog').getByText('打开完整编辑').click();
  await expect(main).toContainText('草稿 v1');
  await checkWeights('归一化');
});

test('配置入口按钮只读出操作名，刷新不改变当前筛选', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/profiles');
  const main = page.locator('main');
  await expect(main.getByRole('button', { name: '新建配置', exact: true })).toBeEnabled();
  const keyword = main.getByLabel('关键字');
  await keyword.fill('demo-batch');
  await main.getByRole('button', { name: '查询', exact: true }).click();
  const rows = main.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(1);
  const reload = main.getByRole('button', { name: '刷新', exact: true });
  await reload.click();
  await expect(reload).toBeFocused();
  await expect(keyword).toHaveValue('demo-batch');
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('批量文档解析');
});

test('解析配置复制当前版本可手选重试，详情进编辑再返回时还原分区、版本和筛选后的原行', async ({
  consolePage: page
}) => {
  await mockClipboard(page, true);
  await openMenu(page, '/platform/file-parsing/profiles');
  const main = page.locator('main');
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const rows = main.locator('tr[data-row-key]:visible');
  const keyword = main.getByLabel('关键字');
  await keyword.fill('demo-batch');
  await button('查询').click();
  await expect(rows).toHaveCount(1);
  const copy = button('复制当前版本');
  await copy.click();
  const raw = rows.getByRole('textbox', { name: '当前版本' });
  await expect(raw).toHaveValue('301');
  await raw.focus();
  expect(
    await raw.evaluate((el: HTMLInputElement) => el.value.substring(el.selectionStart ?? 0, el.selectionEnd ?? 0))
  ).toBe('301');
  await copy.click();
  await expect(raw).toBeHidden();
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe('301');
  const view = button('查看');
  await view.click();
  await page.getByRole('dialog').getByRole('button', { name: '查看完整详情' }).click();
  await expect(main).toContainText('详情 · 批量文档解析');
  const tab = main.getByRole('tab', { name: '质量与留存' });
  await tab.click();
  const score = main.getByLabel('最低质量分');
  await expect(score).toBeDisabled();
  const initial = await score.inputValue();
  await button('编辑配置').click();
  await expect(main).toContainText('编辑 · 批量文档解析');
  await expect(score).toBeVisible();
  await button('创建草稿').click();
  await expect(score).toBeEnabled();
  await score.fill('87');
  const back = button('返回来源页面');
  await back.click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(back).toBeFocused();
  await expect(score).toHaveValue('87');
  await button('保存草稿').click();
  await expect(page.getByText('草稿已保存')).toBeVisible();
  await back.click();
  await expect(page).toHaveURL(/\/profiles\/1\?versionId=301$/);
  await expect(tab).toHaveAttribute('aria-selected', 'true');
  await expect(score).toBeDisabled();
  await expect(score).toHaveValue(initial);
  await button('查看最新版本').click();
  await expect(score).toHaveValue('87');
  await expect(score).toBeDisabled();
  await button('返回列表').click();
  await expect(keyword).toHaveValue('demo-batch');
  await expect(rows).toHaveCount(1);
  await expect(view).toBeFocused();
});

test('解析配置抽屉切完整编辑先确认，继续编辑保留草稿，离开后从持久版本恢复并可返回', async ({ consolePage: page }) => {
  const { drawer, main, edit } = await editBatchProfile(page, true);
  await drawer.getByRole('button', { name: '创建草稿' }).click();
  const pages = drawer.getByLabel('最大页数');
  await expect(pages).toBeEnabled();
  await pages.fill('39');
  const full = drawer.getByRole('button', { name: '打开完整编辑' });
  await full.click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(pages).toHaveValue('39');
  await expect(full).toBeFocused();
  await full.click();
  await page.getByRole('button', { name: '离开', exact: true }).click();
  await expect(drawer).toBeHidden();
  await expect(main).toContainText('编辑 · 批量文档解析');
  await expect(main.getByLabel('最大页数')).toHaveValue('20');
  await expect(main.getByLabel('最大页数')).toBeEnabled();
  await main.getByRole('button', { name: '返回列表' }).click();
  await expect(edit).toBeFocused();
});

const detailPath = /\/profiles\/demo-batch-document$/;

async function openDraftWorkspace(page: Page) {
  const { main, fullEditor } = await editBatchProfile(page, false);
  await fullEditor();
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  await button('创建草稿').click();
  const save = button('保存草稿');
  await expect(save).toBeFocused();
  const pages = main.getByLabel('最大页数');
  const refresh = async () => {
    await button('更多操作').click();
    await page.getByRole('menuitem', { name: '刷新配置' }).click();
  };
  const revision = async (expected: string) => {
    await button('版本信息').click();
    const popover = page.locator('.ant-popover:visible');
    await expect(
      popover
        .getByRole('row')
        .filter({ has: page.getByText('版本修订号', { exact: true }) })
        .locator('.ant-descriptions-item-content')
    ).toHaveText(expected);
    await button('版本信息').click();
    await expect(popover).toBeHidden();
  };
  return { main, save, button, pages, refresh, revision };
}

test('草稿在另一入口发布后聚焦刷新配置，放弃旧输入并加载生效版本后可直接创建草稿', async ({ consolePage: page }) => {
  const { main, save, button, pages } = await openDraftWorkspace(page);
  await pages.fill('28');
  // Model another editor approving the saved revision in the same isolated mock.
  expect(
    await page.evaluate(async () => {
      const response = await fetch('/api/v1/file-parsing/profiles/demo-batch-document/draft/publish', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ expectedVersionNo: '0' })
      });
      return response.status;
    })
  ).toBe(200);
  await save.click();
  await expect(main).toContainText('草稿版本已变化');
  await expect(pages).toHaveValue('28');
  await expect(save).toBeDisabled();
  const refresh = button('刷新配置');
  await expect(refresh).toBeFocused();
  await button('更多操作').click();
  await page.getByRole('menuitem', { name: '版本历史' }).click();
  const history = page.getByRole('dialog').filter({ hasText: '比较所选版本' });
  await expect(history).toContainText('请先核对当前配置，再从版本历史发布');
  await page.keyboard.press('Escape');
  await expect(history).toBeHidden();
  await refresh.click();
  const confirm = page.getByRole('dialog', { name: '放弃未保存的修改？' });
  await confirm.getByRole('button', { name: '继续编辑' }).click();
  await expect(confirm).toBeHidden();
  await expect(pages).toHaveValue('28');
  await expect(refresh).toBeFocused();
  await refresh.press('Enter');
  await confirm.getByRole('button', { name: '放弃修改' }).click();
  await expect(confirm).toBeHidden();
  await expect(main).toContainText('已发布 v2');
  await expect(pages).toHaveValue('20');
  await expect(pages).toBeDisabled();
  await expect(button('创建草稿')).toBeFocused();
});

for (const retry of [true, false]) {
  test(
    retry
      ? '历史发布后重载中断，聚焦重试，重新加载后回到生效版本'
      : '发布后等待版本历史刷新时主动移到关闭按钮，不抢回焦点',
    async ({ consolePage: page }) => {
      const { button } = await openDraftWorkspace(page);
      await button('更多操作').click();
      await page.getByRole('menuitem', { name: '版本历史' }).click();
      const history = page.getByRole('dialog').filter({ hasText: '比较所选版本' });
      await history.getByRole('button', { name: '发布', exact: true }).click();
      const confirmation = page.getByRole('dialog', { name: '确认发布' });
      await confirmation.getByLabel('操作原因').fill('复核版本读取');
      const versions = /\/FILE_PARSE_PROFILE\/demo-batch-document\/versions$/;
      if (retry) await interrupt(page, versions, 'send', 'GET');
      const resume = retry ? undefined : await holdRead(page, versions);
      await confirmation.getByRole('button', { name: '确认发布' }).click();
      await expect(confirmation).toBeHidden();
      const selected = history.getByRole('button', { name: '查看版本 2' });
      const close = history.getByLabel('关闭', { exact: true });
      if (resume) {
        await expect(selected).toBeHidden();
        await close.focus();
        await resume();
      } else {
        const reload = history.getByRole('button', { name: '重新加载' });
        await expect(reload).toBeFocused();
        await reload.press('Enter');
      }
      await expect(selected).toContainText('当前生效');
      await expect(history.getByRole('button', { name: '发布', exact: true })).toBeDisabled();
      await expect(retry ? selected : close).toBeFocused();
      await page.keyboard.press('Escape');
      await expect(history).toBeHidden();
      await expect(button('更多操作')).toBeFocused();
    }
  );
}

test('解析配置按保存回执更新版本，手动刷新失败不影响已保存值，再次编辑使用新版本', async ({ consolePage: page }) => {
  const { main, save, button, pages, refresh, revision } = await openDraftWorkspace(page);
  await pages.fill('37');
  await interrupt(page, detailPath, 'send', 'GET');
  await save.click();
  await expect(button('校验草稿')).toBeEnabled();
  await expect(save).toBeFocused();
  await expect(main.getByRole('alert')).toBeHidden();
  await expect(pages).toHaveValue('37');
  await revision('1');
  await refresh();
  await expect(main.getByRole('alert')).toBeVisible();
  await expect(pages).toHaveValue('37');
  await refresh();
  await expect(main.getByRole('alert')).toBeHidden();
  await expect(pages).toHaveValue('37');
  await pages.fill('38');
  await save.click();
  await expect(button('校验草稿')).toBeEnabled();
  await revision('2');
  await refresh();
  await expect(pages).toHaveValue('38');
});

const draftPath = /\/profiles\/demo-batch-document\/draft$/;
test('草稿保存回执丢失后按身份、修订和实际内容核对，不重放保存，继续编辑仍可校验和发布', async ({
  consolePage: page
}) => {
  const { main, save, pages, button, revision, refresh } = await openDraftWorkspace(page);
  await pages.fill('35');
  await interrupt(page, draftPath, 'send', 'PUT');
  await save.click();
  await expect(main).toContainText('仍为原修订');
  await expect(pages).toHaveValue('35');
  await expect(save).toBeEnabled();
  await expect(button('校验草稿')).toBeDisabled();
  await revision('0');
  await pages.fill('36');
  await interrupt(page, draftPath, 'response', 'PUT');
  await save.click();
  await expect(main).toContainText('已核对到与输入一致的草稿');
  await expect(button('校验草稿')).toBeEnabled();
  await expect(pages).toHaveValue('36');
  await revision('1');
  await refresh();
  await expect(main).not.toContainText('已核对到与输入一致的草稿');
  await expect(pages).toHaveValue('36');
  await pages.fill('39');
  await save.click();
  await expect(button('校验草稿')).toBeEnabled();
  await revision('2');
  await button('校验草稿').click();
  await expect(main).toContainText('草稿校验通过');
  await expect(button('发布')).toBeEnabled();
});

test('解析抽屉保存和核对均中断，仅允许核对，读取完成恢复编辑，关闭重开不会重复保存', async ({ consolePage: page }) => {
  const { drawer, edit } = await editBatchProfile(page, true);
  await drawer.getByRole('button', { name: '创建草稿' }).click();
  const pages = drawer.getByLabel('最大页数');
  const save = drawer.getByRole('button', { name: '保存草稿' });
  await expect(save).toBeFocused();
  await pages.fill('32');
  await interrupt(page, detailPath, 'send', 'GET');
  await interrupt(page, draftPath, 'response', 'PUT');
  await save.click();
  const retry = drawer.getByRole('button', { name: '核对保存结果' });
  await expect(drawer).toContainText('暂时无法确认草稿是否已保存');
  await expect(pages).toBeDisabled();
  await expect(pages).toHaveValue('32');
  await expect(save).toBeHidden();
  await expect(retry).toBeFocused();
  const resume = await holdRead(page, detailPath);
  try {
    await retry.press('Enter');
    await expect(drawer.getByRole('button', { name: '取消' })).toBeDisabled();
    await page.keyboard.press('Escape');
    await expect(drawer).toBeVisible();
  } finally {
    await resume();
  }
  await expect(drawer).toContainText('已核对到与输入一致的草稿');
  await expect(save).toBeFocused();
  await expect(pages).toBeEnabled();
  await expect(pages).toHaveValue('32');
  await drawer.getByRole('button', { name: '取消' }).click();
  await expect(edit).toBeFocused();
  await edit.click();
  await expect(pages).toHaveValue('32');
  await expect(drawer).not.toContainText('已核对到与输入一致的草稿');
  await drawer.getByRole('button', { name: '版本信息' }).click();
  const row = page
    .locator('.ant-popover:visible')
    .getByRole('row')
    .filter({ has: page.getByText('版本修订号', { exact: true }) });
  await expect(row.locator('.ant-descriptions-item-content')).toHaveText('1');
});

test('首次发布前不能启用配置，键盘可退出菜单，发布后原位置即可停用', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/profiles');
  const row = page.locator('main tr[data-row-key]').filter({ hasText: '文件内容核对' });
  const edit = row.getByRole('button', { name: '编辑', exact: true });
  await edit.click();
  const drawer = page.getByRole('dialog', { name: /编辑解析配置/ });
  await drawer.getByRole('button', { name: '打开完整编辑' }).click();
  const main = page.locator('main');
  const more = main.getByRole('button', { name: '更多操作', exact: true });
  await more.press('ArrowDown');
  await expect(page.getByRole('menuitem', { name: '启用配置（需先发布）' })).toHaveAttribute('aria-disabled', 'true');
  await page.keyboard.press('Escape');
  await expect(more).toBeFocused();
  await main.getByRole('button', { name: '发布', exact: true }).click();
  await page.locator('.ant-popconfirm:visible').getByRole('button', { name: '发布' }).click();
  await expect(main).toContainText('已发布 v1');
  await more.click();
  await page.getByRole('menuitem', { name: '停用配置' }).click();
  await page.getByRole('dialog', { name: '确认停用该配置？' }).getByRole('button', { name: '停用' }).click();
  await expect(more).toBeFocused();
  await expect(main.getByText('停用', { exact: true })).toBeVisible();
  await main.getByRole('button', { name: '返回列表' }).click();
  await expect(edit).toBeFocused();
  await expect(row).toContainText('停用');
});

test('无当前版本、重复建草稿和已发布后重试分别返回冲突，版本只推进一次', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/profiles');
  const post = (action: string) =>
    page.evaluate(async (action) => {
      const response = await fetch('/api/v1/file-parsing/profiles/file-review/' + action, {
        method: 'POST',
        body: JSON.stringify({ expectedVersionNo: '0' }),
        headers: { 'Content-Type': 'application/json' }
      });
      const { code, data } = await response.json();
      return { status: response.status, code, row: data?.rowVersionNo, state: data?.status };
    }, action);
  expect(await post('enable')).toMatchObject({ status: 409, code: 'FILE_PARSE_PROFILE_NO_CURRENT_VERSION' });
  expect(await post('draft')).toMatchObject({ status: 409, code: 'FILE_PARSE_PROFILE_DRAFT_EXISTS' });
  expect(await post('draft/publish')).toMatchObject({ status: 200, row: '1', state: 'ACTIVE' });
  expect(await post('draft/publish')).toMatchObject({ status: 409, code: 'FILE_PARSE_PROFILE_DRAFT_MISSING' });
  expect(await post('disable')).toMatchObject({ status: 409 });
});

test('模拟修订号超出安全整数范围仍精确递增并拒绝过期写入', () => {
  const version = '9007199254740993007';
  const next = advance(version, version);
  expect(next).toBe('9007199254740993008');
  expect(() => advance(next, version)).toThrow(expect.objectContaining({ status: 409 }));
});

test('创建版本中断时区分未发送和回执丢失，核对后定位唯一草稿', async ({ consolePage: page }) => {
  const { main, fullEditor } = await editBatchProfile(page, false);
  await fullEditor();
  const create = main.getByRole('button', { name: '创建草稿', exact: true });
  await interrupt(page, draftPath, 'send');
  await create.click();
  await expect(main).toContainText('配置仍为原状态');
  await expect(create).toBeFocused();
  await expect(main).toContainText('已发布 v1');
  await interrupt(page, draftPath, 'response');
  await create.click();
  await expect(main).toContainText('已核对到新草稿');
  await expect(create).toBeHidden();
  await expect(main).toContainText('草稿 v2');
  await expect(main.getByRole('button', { name: '保存草稿' })).toBeFocused();
  const pages = main.getByLabel('最大页数');
  await expect(pages).toHaveValue('20');
  await expect(pages).toBeEnabled();
  await pages.fill('47');
  await expect(main.getByText(/已核对到新草稿/)).toBeHidden();
});

test('发布后回查失败时禁止重复提交，再次核对只读到已发布版本并恢复操作', async ({ consolePage: page }) => {
  const { main, button, pages } = await openDraftWorkspace(page);
  await pages.fill('58');
  await button('保存草稿').click();
  await expect(button('校验草稿')).toBeEnabled();
  await interrupt(page, detailPath, 'send', 'GET');
  await interrupt(page, /\/profiles\/demo-batch-document\/draft\/publish$/, 'response');
  await button('发布').click();
  await page.locator('.ant-popconfirm:visible').getByRole('button', { name: '发布' }).click();
  const verify = button('核对发布结果');
  await expect(verify).toBeVisible();
  await expect(button('发布')).toBeDisabled();
  await expect(button('保存草稿')).toBeDisabled();
  await expect(pages).toBeDisabled();
  await expect(pages).toHaveValue('58');
  await verify.click();
  await expect(main).toContainText('已核对到发布版本');
  await expect(main).toContainText('已发布 v2');
  await expect(verify).toBeHidden();
  await expect(button('创建草稿')).toBeFocused();
  await button('创建草稿').click();
  await expect(main).toContainText('草稿 v3');
  await expect(pages).toHaveValue('58');
});

test('启停配置回执丢失后同步列表和菜单，未保存草稿保持原输入和离开保护', async ({ consolePage: page }) => {
  const { main, button, pages } = await openDraftWorkspace(page);
  const more = button('更多操作');
  await pages.fill('73');
  await interrupt(page, /\/profiles\/demo-batch-document\/disable$/, 'response');
  await more.click();
  await page.getByRole('menuitem', { name: '停用配置' }).click();
  await page.getByRole('dialog', { name: '确认停用该配置？' }).getByRole('button', { name: '停用' }).click();
  await expect(main.getByText('停用', { exact: true })).toBeVisible();
  await expect(main).toContainText('已核对到配置停用');
  await expect(more).toBeFocused();
  await expect(pages).toHaveValue('73');
  await interrupt(page, /\/profiles\/demo-batch-document\/enable$/, 'response');
  await more.click();
  await page.getByRole('menuitem', { name: '启用配置' }).click();
  await expect(main.getByText('启用', { exact: true })).toBeVisible();
  await expect(main).toContainText('已核对到配置启用');
  await expect(pages).toHaveValue('73');
  await button('返回列表').click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(pages).toHaveValue('73');
  await button('保存草稿').click();
  await expect(button('校验草稿')).toBeEnabled();
  await button('返回列表').click();
  await expect(main.locator('tr[data-row-key]').filter({ hasText: '批量文档解析' })).toContainText('启用');
});

test('新建配置发送前中断时保留输入，重试回执丢失后定位匹配的唯一草稿', async ({ consolePage: page }) => {
  const { main, modal, configure } = await newProfile(page);
  await configure('qa-recover-create', '创建中断复核');
  await modal.getByLabel('最大页数').fill('46');
  await modal.getByRole('tab', { name: '质量与留存' }).click();
  await modal.getByLabel('最低质量分').fill('86');
  const create = modal.getByRole('button', { name: '创建草稿' });
  const createPath = /\/file-parsing\/profiles$/;
  await interrupt(page, createPath, 'send');
  await create.click();
  await expect(modal).toContainText('未查到新配置');
  await expect(modal.getByLabel('最低质量分')).toHaveValue('86');
  await expect(create).toBeEnabled();
  await interrupt(page, createPath, 'response');
  await create.click();
  await expect(modal).toBeHidden();
  await expect(main).toContainText('编辑 · 创建中断复核');
  await expect(main).toContainText('草稿 v1');
  await expect(main.getByLabel('最大页数')).toHaveValue('46');
  await main.getByRole('menuitem', { name: '质量与留存', exact: true }).click();
  await expect(main.getByLabel('最低质量分')).toHaveValue('86');
  await main.getByRole('button', { name: '返回列表' }).click();
  await expect(main.locator('tr[data-row-key]').filter({ hasText: 'qa-recover-create' })).toHaveCount(1);
});

test('新建配置与回查都中断时保留表单，核对只读不再次提交，取消仍有保护', async ({ consolePage: page }) => {
  const { main, modal, configure } = await newProfile(page);
  await configure('qa-confirm-new', '回查失败复核');
  await modal.getByRole('tab', { name: '质量与留存' }).click();
  await modal.getByLabel('最低质量分').fill('88');
  await interrupt(page, /\/profiles\/qa-confirm-new$/, 'send', 'GET');
  await interrupt(page, /\/file-parsing\/profiles$/, 'response');
  await modal.getByRole('button', { name: '创建草稿' }).click();
  const verify = modal.getByRole('button', { name: '核对创建结果' });
  await expect(verify).toBeFocused();
  await expect(modal.getByRole('button', { name: '返回基础信息' })).toBeDisabled();
  const score = modal.getByLabel('最低质量分');
  await expect(score).toBeDisabled();
  await expect(score).toHaveValue('88');
  await page.keyboard.press('Escape');
  await page.getByText('继续编辑', { exact: true }).click();
  await verify.click();
  await expect(modal).toBeHidden();
  await expect(main).toContainText('编辑 · 回查失败复核');
  await expect(main).toContainText('草稿 v1');
});

test('已有同编码且数据不同的草稿不能作为创建结果，改编码可提交', async ({ consolePage: page }) => {
  const { main, modal, code, configure } = await newProfile(page);
  await configure('file-review', '不能覆盖已有配置');
  const quality = modal.getByRole('tab', { name: '质量与留存' });
  const create = modal.getByRole('button', { name: '创建草稿' });
  await quality.click();
  await interrupt(page, /\/file-parsing\/profiles$/, 'send');
  await create.click();
  await expect(modal).toContainText('同编码配置与本次输入不一致');
  await modal.getByRole('button', { name: '返回基础信息' }).click();
  await expect(code).toHaveValue('file-review');
  await code.fill('qa-other-profile');
  await modal.getByRole('button', { name: '继续配置' }).click();
  await quality.click();
  await create.click();
  await expect(main).toContainText('编辑 · 不能覆盖已有配置');
});

test('应用级解析配置跨租户接续保存、发布和停启，已发布参数可从另一租户查看', async ({ consolePage: page }) => {
  const { main, button, pages } = await openDraftWorkspace(page);
  await pages.fill('37');
  await button('保存草稿').click();
  await expect(button('校验草稿')).toBeEnabled();
  await button('返回列表').click();
  const row = main.locator('tr[data-row-key]').filter({ hasText: '批量文档解析' });
  const open = async () => {
    await row.getByRole('button', { name: '编辑', exact: true }).click();
    const dialog = page.getByRole('dialog', { name: /编辑解析配置/ });
    await expect(dialog.getByLabel('最大页数')).toHaveValue('37');
    await dialog.getByRole('button', { name: '打开完整编辑' }).click();
    await expect(dialog).toBeHidden();
  };
  await switchTenant(page, '研发租户');
  await open();
  await expect(main).toContainText('草稿 v2');
  await button('校验草稿').click();
  await button('发布').click();
  await page.locator('.ant-popconfirm:visible').getByRole('button', { name: '发布', exact: true }).click();
  await expect(main).toContainText('已发布 v2');
  await button('更多操作').click();
  await page.getByRole('menuitem', { name: '停用配置' }).click();
  await page.getByRole('dialog', { name: '确认停用该配置？' }).getByRole('button', { name: '停用' }).click();
  await expect(main.getByText('停用', { exact: true })).toBeVisible();
  await button('返回列表').click();
  await switchTenant(page, '演示租户');
  await expect(row).toContainText('停用');
  await open();
  await expect(main).toContainText('已发布 v2');
  await button('更多操作').click();
  await page.getByRole('menuitem', { name: '启用配置' }).click();
  await expect(main.getByText('启用', { exact: true })).toBeVisible();
  await button('返回列表').click();
  await switchTenant(page, '研发租户');
  await expect(row).toContainText('启用');
});

async function returnToLoadingProfiles(page: Page) {
  const { main, edit, fullEditor } = await editBatchProfile(page, false);
  await fullEditor();
  const resume = await holdRead(page, /\/file-parsing\/profiles$/);
  await main.getByRole('button', { name: '返回列表' }).click();
  await expect(main.getByRole('region', { name: '解析配置列表' })).toBeVisible();
  const showRows = async () => {
    await resume();
    await expect(edit).toBeVisible();
    // Let the list's scheduled focus restoration run before checking the active control.
    await page.evaluate(
      () => new Promise<void>((resolve) => requestAnimationFrame(() => requestAnimationFrame(() => resolve())))
    );
  };
  return { main, edit, showRows };
}

test('返回解析配置列表时先打开租户选择器，迟到的行定位不会关闭下拉框或抢走输入焦点', async ({ consolePage: page }) => {
  const { edit, showRows } = await returnToLoadingProfiles(page);
  const field = page.getByRole('combobox', { name: '当前租户' });
  await field.press('ArrowDown');
  const menu = await selectMenu(page, field);
  await field.fill('研发');
  const target = menu.getByTitle('研发租户', { exact: true });
  await expect(target).toBeVisible();
  await showRows();
  await expect(field).toBeFocused();
  await expect(field).toHaveValue('研发');
  await target.click();
  await expect(currentTenantLabel(page)).toHaveText('研发租户');
  await expect(field).toBeEnabled();
  await expect(edit).toBeVisible();
});

test('解析配置返回期间已在关键字框输入，原行加载后仍可继续筛选', async ({ consolePage: page }) => {
  const { main, showRows } = await returnToLoadingProfiles(page);
  const keyword = main.getByLabel('关键字');
  await keyword.fill('demo');
  await showRows();
  await expect(keyword).toBeFocused();
  await keyword.pressSequentially('-batch');
  await keyword.press('Enter');
  await expect(keyword).toHaveValue('demo-batch');
  const rows = main.locator('tr[data-row-key]:visible');
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('批量文档解析');
});

test('窄屏查询一完成就能点击编辑，收起筛选时首行操作不再滑走', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/profiles');
  await page.setViewportSize({ width: 657, height: 989 });
  const main = page.locator('main');
  const filters = main.getByRole('button', { name: /筛选条件/ });
  await filters.click();
  const keyword = main.getByLabel('关键字');
  await keyword.fill('demo-batch');
  await main.getByRole('button', { name: '查询', exact: true }).click();
  await expect(filters).toHaveAttribute('aria-expanded', 'false');
  await expect(main.getByRole('group', { name: '生效中的筛选条件' })).toContainText('demo-batch');
  const edit = main.getByRole('button', { name: '编辑', exact: true });
  // Use the position the user first sees. Locator.click() would wait for the button to stop moving.
  const point = await edit.evaluate((button) => {
    const box = button.getBoundingClientRect();
    return { x: box.left + box.width / 2, y: box.top + box.height / 2 };
  });
  await expect(keyword).toBeHidden();
  await page.mouse.click(point.x, point.y);
  const editor = page.getByRole('dialog', { name: /编辑解析配置/ });
  await expect(editor).toBeVisible();
  await expect(editor.getByLabel('最大页数')).toHaveValue('20');
  await editor.getByRole('button', { name: '关闭', exact: true }).first().click();
  await expect(edit).toBeFocused();
  await filters.click();
  await expect(keyword).toHaveValue('demo-batch');
});

test('解析配置新建与完整编辑跨区校验文件、页数、像素、质量和留存上限，失焦不改写输入', async ({
  consolePage: page
}) => {
  const { main, modal, configure } = await newProfile(page);
  await configure('limits-check', '解析限制验收');
  const bytes = modal.getByLabel('最大文件大小 (MB)');
  const pages = modal.getByLabel('最大页数');
  const pixels = modal.getByLabel('单页最大像素');
  const score = modal.getByLabel('最低质量分');
  const days = modal.getByLabel('中间产物保留天数');
  const tab = (name: string) => modal.getByRole('tab', { name, exact: true }).click();
  const submit = modal.getByRole('button', { name: '创建草稿' });
  await bytes.fill('50.001');
  await pages.fill('0');
  await pixels.fill('123.5');
  await tab('质量与留存');
  await score.fill('101');
  await days.fill('8');
  await submit.click();
  await expect(bytes).toBeFocused();
  await expect(bytes).toHaveValue('50.001');
  await expect(pages).toHaveValue('0');
  await expect(pixels).toHaveValue('123.5');
  await expect(modal).toContainText('1 字节至 50 MB');
  await expect(modal).toContainText('1 至 200 的整数');
  await expect(modal).toContainText('1 至 40000000 的整数');
  await bytes.fill('50');
  await pages.fill('201');
  await pixels.fill('40000001');
  await tab('质量与留存');
  await submit.click();
  await expect(pages).toBeFocused();
  await expect(pixels).toHaveAttribute('aria-invalid', 'true');
  await pages.fill('200');
  await pixels.fill('40000000');
  await tab('质量与留存');
  await submit.click();
  await expect(score).toBeFocused();
  await expect(score).toHaveValue('101');
  await expect(days).toHaveValue('8');
  await expect(modal).toContainText('0 至 100 的整数');
  await expect(modal).toContainText('1 至 7 的整数');
  await score.fill('0');
  await days.fill('7');
  await submit.click();
  await expect(modal).toBeHidden();
  await expect(main.getByLabel('最大文件大小 (MB)')).toHaveValue(/^50(?:\.0+)?$/);
  await expect(main.getByLabel('最大页数')).toHaveValue('200');
  await expect(main.getByLabel('单页最大像素')).toHaveValue('40000000');
  const section = (name: string) =>
    main.getByRole('menu', { name: '配置分区' }).getByRole('menuitem', { name, exact: true }).click();
  await section('质量与留存');
  const quality = main.getByLabel('最低质量分');
  const retention = main.getByLabel('中间产物保留天数');
  await expect(quality).toHaveValue('0');
  await expect(retention).toHaveValue('7');
  await quality.fill('99.5');
  await retention.fill('0');
  await section('输入策略');
  const oneByte = '0.00000095367431640625';
  const size = main.getByLabel('最大文件大小 (MB)');
  await size.fill(oneByte);
  const save = main.getByRole('button', { name: '保存草稿', exact: true });
  await save.click();
  await expect(quality).toBeFocused();
  await expect(quality).toHaveValue('99.5');
  await expect(retention).toHaveValue('0');
  await quality.fill('100');
  await retention.fill('1');
  await save.click();
  await expect(page.getByText('草稿已保存')).toBeVisible();
  await expect(quality).toHaveValue('100');
  await expect(retention).toHaveValue('1');
  await section('输入策略');
  await expect(size).toHaveValue(oneByte);
});

for (const width of [390, 657, 1366]) {
  test(
    '配置抽屉首屏按下创建草稿到入场结束松开仍生效，关闭时保持原标题和操作 · ' + width,
    async ({ consolePage: page }) => {
      if (width >= 768) await page.setViewportSize({ width, height: 860 });
      const { drawer, edit } = await editBatchProfile(page, width < 768, width);
      const create = drawer.getByRole('button', { name: '创建草稿' });
      // A press starts the moment the button is on screen. Release when the drawer has settled.
      await expect(create).toBeInViewport({ ratio: 1 });
      const point = await create.evaluate((el) => {
        const rect = el.getBoundingClientRect();
        return { x: rect.left + rect.width / 2, y: rect.top + rect.height / 2 };
      });
      await page.mouse.move(point.x, point.y);
      await page.mouse.down();
      try {
        const panel = page.locator('.ant-drawer-content-wrapper:visible');
        await expect(panel).toHaveCSS('opacity', '1');
        await expect(panel).toHaveCSS('transform', 'none');
      } finally {
        await page.mouse.up();
      }
      const save = drawer.getByRole('button', { name: '保存草稿' });
      await expect(save).toBeFocused({ timeout: 2800 });
      await expect(drawer).toContainText('草稿 v2');
      const check = await watchVisibleDialog(drawer);
      await drawer.getByRole('button', { name: '取消', exact: true }).click();
      await expect(page.getByRole('dialog')).toBeHidden();
      await check();
      await expect(edit).toBeFocused();
    }
  );
}

test('解析抽屉退出前编辑配置的标题与创建按钮不消失', async ({ consolePage: page }) => {
  const { drawer } = await editBatchProfile(page, false);
  await expect(drawer.getByRole('button', { name: '创建草稿' })).toBeEnabled();
  const check = await watchVisibleDialog(drawer);
  await drawer.getByRole('button', { name: '关闭', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
  await check();
});
test('多模态抽取草稿保存并回读，在候选和基线之间按实际用例核对原生模板', async ({ consolePage: page }) => {
  const { main, row, drawer, edit } = await editBatchProfile(page, true, 390);
  const btn = (name: string) => drawer.getByRole('button', { name, exact: true });
  await page.setViewportSize({ width: 390, height: 820 });
  await btn('创建草稿').click();
  await drawer.getByRole('tab', { name: '阶段处理' }).click();
  await choose(page, drawer.getByRole('combobox', { name: '当前处理阶段' }), '6. 抽取');
  const multimodal = 'builtin.document-multimodal-ai-extract-v1@1';
  await choose(page, drawer.getByRole('combobox', { name: '处理器', exact: true }), multimodal);
  await expect(drawer).toContainText('必填参数：aiUseCaseCode、outputSchema');
  await drawer.getByRole('button', { name: /安全参数/ }).click();
  await expect(btn('新增参数')).toBeHidden();
  await drawer.getByRole('tab', { name: '质量与留存' }).click();
  await btn('保存草稿').click();
  await expect(drawer).toContainText('缺少必填字段 aiUseCaseCode');
  // A trial click scrolls the drawer and could hide an opener covered by the sticky footer.
  await expect(btn('新增参数')).toBeFocused();
  await expect
    .poll(() =>
      btn('新增参数').evaluate((button) => {
        const panel = button.closest('.ant-collapse-content');
        if (panel && panel.clientHeight < panel.scrollHeight) return false;
        const { left, top, width, height } = button.getBoundingClientRect();
        return button.contains(document.elementFromPoint(left + width / 2, top + height / 2));
      })
    )
    .toBe(true);
  const input = (field: string) => drawer.getByLabel('EXTRACT 参数' + field, { exact: true });
  await btn('新增参数').click();
  await input('键 1').fill('aiUseCaseCode');
  await input('值 1').fill('document-summary');
  await btn('新增参数').click();
  await input('键 2').fill('outputSchema');
  const type = drawer.getByRole('combobox', { name: 'EXTRACT 参数类型 2', exact: true });
  await input('值 2').fill('object');
  await btn('保存草稿').click();
  await expect(drawer).toContainText('类型必须为 object');
  await expect(type).toBeFocused();
  await expect(type).toBeInViewport();
  await expect(type).toHaveAttribute('aria-invalid', 'true');
  await choose(page, type, '对象');
  await expect(type).not.toHaveAttribute('aria-invalid', 'true');
  await btn('新增子参数 2').click();
  await input('键 2.1').fill('type');
  await input('值 2.1').fill('object');
  await btn('保存草稿').click();
  await expect(page.getByText('草稿已保存')).toBeVisible();
  await btn('取消').click();
  await expect(edit).toBeFocused();
  await row.getByRole('button', { name: '查看', exact: true }).click();
  await page.getByRole('button', { name: '查看完整详情' }).click();
  await main.getByRole('tab', { name: '阶段处理' }).click();
  await choose(page, main.getByRole('combobox', { name: '当前处理阶段' }), '6. 抽取');
  await expect(main.getByLabel('EXTRACT 参数值 1', { exact: true })).toHaveValue('document-summary');
  await expect(main.getByLabel('EXTRACT 参数值 2.1', { exact: true })).toHaveValue('object');
  await main.getByText('进入 Golden 验证').click();
  await main.getByRole('button', { name: '切换样本与版本' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: '打开样例 doc-sample' }).click();
  await choose(page, dialog.getByRole('combobox', { name: '工作区 Golden 版本' }), 'Golden v1');
  await expect(main).toContainText('入口默认候选版本 303 · CAS 1 · 草稿快照');
  await main.getByText('运行此样本', { exact: true }).click();
  await choose(page, dialog.getByRole('combobox', { name: '评估模式' }), '解析对比（两侧可能调用 OCR/AI）');
  const action = (name: string) => dialog.getByRole('button', { name, exact: true });
  await action('基线 Profile 批量文档解析 (demo-batch-document)').click();
  await action('基线 PUBLISHED 1 · ID 301').click();
  await action('选择原生 AI 模板（可选）').click();
  const useCase = dialog.getByRole('combobox', { name: '原生 AI 用例' });
  const app = action('使用 APP 模板 7101 · 版本 1 · ACTIVE');
  await choose(page, useCase, 'document-summary · structured');
  await app.click();
  await action('提交评估').click();
  await expect(dialog).toContainText('请核对解析配置使用的 AI 用例');
  await action('基线 DRAFT 2 · ID 303').click();
  await expect(dialog).not.toContainText('原生模板 ID 7101');
  await expect(dialog).not.toContainText('请核对解析配置使用的 AI 用例');
  await choose(page, useCase, 'document-summary · structured');
  await app.click();
  await expect(dialog).toContainText('已选 DRAFT / 303');
  await expect(dialog).toContainText('原生模板 ID 7101');
  await expect
    .poll(() => dialog.locator('.ant-drawer-body').evaluate((el) => [el.scrollLeft, el.scrollWidth - el.clientWidth]))
    .toEqual([0, 0]);
  await action('提交评估').click();
  await expect(dialog).toBeHidden();
  await expect(main).toContainText('通过 1 · 差异 0');
});

test('内容类型筛选只接受注册值，跨页清空定位，键盘与鼠标选择后回读', async ({ consolePage: page }) => {
  const { drawer, edit } = await editBatchProfile(page, true, 390);
  const action = (name: string) => drawer.getByRole('button', { name, exact: true });
  await action('创建草稿').click();
  const types = drawer.getByRole('combobox', { name: /允许的内容类型/ });
  await types.click();
  await types.press('Escape');
  await expect(drawer).toBeVisible();
  for (const mime of ['image/webp', 'image/png', 'image/jpeg', 'application/pdf']) {
    await types.press('Backspace');
    await expect(drawer.getByText(mime, { exact: true })).toHaveCount(0);
  }
  await drawer.getByRole('tab', { name: '质量与留存' }).click();
  await action('保存草稿').click();
  await expect(drawer.getByRole('tab', { name: '输入策略' })).toHaveAttribute('aria-selected', 'true');
  await expect(types).toBeFocused();
  await expect(drawer).toContainText('至少选择一种内容类型');
  await types.fill('text/plain');
  await expect(page.getByRole('listbox')).toContainText('暂无可选项');
  await types.press('Enter');
  await expect(drawer).toContainText('至少选择一种内容类型');
  await types.fill('png');
  await types.press('Enter');
  await expect(drawer.getByText('image/png', { exact: true })).toBeVisible();
  await types.fill('pdf');
  await page
    .locator('.ant-select-dropdown:visible .ant-select-item-option-content')
    .filter({ hasText: 'application/pdf' })
    .click();
  await types.press('Escape');
  await expect(types).toBeFocused();
  await expect(drawer).not.toContainText('至少选择一种内容类型');
  await action('保存草稿').click();
  await expect(page.getByText('草稿已保存')).toBeVisible();
  await action('取消').click();
  await expectReadyButton(edit);
  await edit.click();
  await expect(types).toBeVisible();
  await expect(drawer.locator('.ant-select-selection-item-content')).toHaveText(['image/png', 'application/pdf']);
});

test('完整编辑在窄屏直接切换四个配置分区，回到输入策略及取消离开时保留草稿', async ({ consolePage: page }) => {
  const { main, fullEditor, edit, drawer } = await editBatchProfile(page, true, 360);
  await fullEditor();
  const menu = main.getByRole('menu', { name: '配置分区' });
  const section = (name: string) => menu.getByRole('menuitem', { name, exact: true });
  const pages = main.getByLabel('最大页数');
  await main.getByRole('button', { name: '创建草稿' }).click();
  await pages.fill('58');
  const names = ['质量与留存', '输出结构', '阶段处理', '输入策略'];
  for (const width of [360, 320, 657, 960, 360]) {
    await page.setViewportSize({ width, height: 820 });
    await expectSectionMenu(menu, names);
    if (width < 768) {
      await expect
        .poll(() =>
          section('质量与留存').evaluate((el) => {
            const row = el.closest('[role=menu]')!.getBoundingClientRect();
            return Math.abs(row.right - el.getBoundingClientRect().right);
          })
        )
        .toBeLessThanOrEqual(1);
    }
    await expect.poll(() => main.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
  }
  for (const label of names) {
    await section(label).click();
    await expect(section(label)).toHaveClass(/\bant-menu-item-selected\b/);
    await expect(main.getByRole('region', { name: label + '配置' })).toBeVisible();
  }
  await expect(pages).toHaveValue('58');
  const back = main.getByRole('button', { name: '返回列表' });
  await back.click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(back).toBeFocused();
  await expect(pages).toHaveValue('58');
  await back.click();
  await page.getByRole('button', { name: '离开', exact: true }).click();
  await edit.click();
  await expect(drawer.getByLabel('最大页数')).toHaveValue('20');
  await drawer.getByText('取消', { exact: true }).click();
  await expect(drawer).toBeHidden();
  await expect(edit).toBeFocused();
});

test('解析草稿退出登录先确认，取消后保留输入，放弃后回到登录页', async ({ consolePage: page }) => {
  const { main, fullEditor } = await editBatchProfile(page, true, 390);
  await fullEditor();
  await main.getByRole('button', { name: '创建草稿' }).click();
  await expect(main).toContainText('草稿 v2');
  const pages = main.getByLabel('最大页数');
  await pages.fill('43');
  const user = page.getByRole('button', { name: '打开用户菜单：常飞' });
  const confirm = page.getByRole('dialog', { name: '放弃修改并退出登录？' });
  const exit = async () => {
    await user.click();
    await page.getByRole('menuitem', { name: '退出', exact: true }).click();
    await expect(confirm).toBeVisible();
    await expect(confirm.getByRole('button', { name: '继续编辑' })).toBeFocused();
  };
  await exit();
  await page.keyboard.press('Escape');
  await expect(confirm).toBeHidden();
  await expect(user).toBeFocused();
  await expect(pages).toHaveValue('43');
  await exit();
  await confirm.getByRole('button', { name: '放弃并退出' }).click();
  await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(pages).toBeHidden();
});

test('批量解析配置保存期间禁止退出登录，保存结束后可以直接退出', async ({ consolePage: page }) => {
  const { main, fullEditor } = await editBatchProfile(page, false);
  await fullEditor();
  await main.getByRole('button', { name: '创建草稿' }).click();
  await expect(main).toContainText('草稿 v2');
  const pages = main.getByLabel('最大页数');
  await pages.fill('41');
  const exit = page.getByRole('button', { name: '退出', exact: true });
  const finish = await holdRequest(page, /\/profiles\/[^/]+\/draft$/, 'PUT');
  try {
    await main.getByRole('button', { name: '保存草稿' }).click();
    await expect(exit).toBeDisabled();
    await page.setViewportSize({ width: 390, height: 844 });
    const user = page.getByRole('button', { name: '打开用户菜单：常飞' });
    await user.click();
    await expect(page.getByRole('menuitem', { name: '退出', exact: true })).toBeDisabled();
    await page.keyboard.press('Escape');
    await expect(user).toBeFocused();
    await page.setViewportSize({ width: 1440, height: 900 });
    await expect(exit).toBeDisabled();
    await expect(page.getByRole('dialog')).toHaveCount(0);
    await expect(pages).toHaveValue('41');
  } finally {
    await finish();
  }
  await expect(main.getByRole('button', { name: '校验草稿' })).toBeEnabled();
  await expect(exit).toBeEnabled();
  await exit.click();
  await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible();
  await expect(page.getByRole('dialog')).toHaveCount(0);
});
