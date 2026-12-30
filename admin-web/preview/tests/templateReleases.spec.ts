import { expect } from '@playwright/test';
import { openMenu, test, selectMenu, choose } from './console';
import { library, docxFile, pdfFile } from './documentFixture';
import { releases, chooseReleaseType, previewRelease, pushRelease, bindTarget } from './releaseFixture';

test('文档模板按业务版本发布，安装旧文件与映射不改新草稿，撤回恢复原发布版', async ({ consolePage: page }) => {
  const code = 'SERVICE_DOC / v1';
  const { main, dialog } = await previewRelease(page, '文档模板', '服务协议文档', code, 1, async () => {
    const { original, editor, save, publish, replace } = await library(page);
    await replace(original, await pdfFile());
    await expect(original).toContainText('签约单位.pdf');
    await original.getByText('编辑', { exact: true }).click();
    await editor.getByLabel('模板名称').fill('新版服务文档');
    await save();
    await expect(original).toContainText('新版服务文档');
    await publish(original);
    await original.getByText('管理映射').click();
    await page.getByRole('button', { name: '编辑映射 默认映射' }).click();
    const form = page.getByRole('dialog', { name: '编辑字段映射' });
    await form.getByLabel('映射名称').fill('服务字段');
    await save(form);
    await expect(form).toBeHidden();
    await expect(original).toContainText('服务字段');
    await openMenu(page, '/platform/metadata-releases');
    const reopen = page.getByRole('row').filter({ hasText: code }).getByRole('button', { name: '查看并推送' });
    await reopen.click();
    const saved = page.getByRole('dialog', { name: '已保存发布包' });
    await expect(saved.getByRole('row').filter({ hasText: '根资源' })).toContainText(code);
    await expect(saved).not.toContainText('11:SERVICE_DOC2:v1;');
    await page.keyboard.press('Escape');
    await expect(reopen).toBeFocused();
  });
  const impact = dialog.getByRole('region', { name: code + ' 的运行时影响' });
  await expect(impact).toContainText('启用 → 启用');
  await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
  await dialog.getByLabel('操作原因').fill('核对文档发布');
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  const manage = main.getByRole('link', { name: '管理 ' + code });
  await manage.click();
  const row = main.getByRole('row').filter({ hasText: 'SERVICE_DOC' });
  const trigger = row.getByRole('button', { name: /版本与发布/ });
  async function inspect(active: number, name: string) {
    await expect(row).toContainText('有待发布修改');
    await expect(row).toContainText('新版服务文档');
    await expect(row).toContainText('服务字段');
    await expect(row).toContainText('签约单位.pdf');
    await trigger.click();
    const versions = dialog.locator('.metadata-version-list li');
    await expect(versions).toHaveCount(5);
    await expect(versions.filter({ hasText: '当前生效' })).toHaveCount(1);
    await expect(versions.nth(5 - active)).toContainText('当前生效');
    const select = async (version: number) =>
      dialog.getByRole('button', { name: '查看版本 ' + version, exact: true }).click();
    await select(active);
    await dialog.getByText('查看原始 JSON', { exact: true }).click();
    const raw = dialog.locator('details pre');
    await expect(raw).toContainText(name);
    await expect(raw).toContainText('默认映射');
    await expect(raw).toContainText(active === 5 ? 'DOCX_TEXT' : 'PDF_ACROFORM');
    await select(4);
    if (!(await raw.isVisible())) await dialog.getByText('查看原始 JSON', { exact: true }).click();
    await expect(raw).toContainText('服务字段');
    await expect(dialog.getByRole('button', { name: '发布', exact: true })).toBeEnabled();
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
    await expect(trigger).toBeFocused();
  }
  await inspect(5, '服务协议文档');
  await page.goBack();
  await expect(manage).toBeFocused();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await expect(impact).toContainText('启用 → 启用');
  await dialog.getByLabel('操作原因').fill('还原新版服务文档');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('已撤回');
  await openMenu(page, '/platform/document-templates');
  await inspect(3, '新版服务文档');
});

test('文档模板同编码多个业务版本可分别筛选，打包只读取所选版本', async ({ consolePage: page }) => {
  const { rows, create, editor, upload, save, publish } = await library(page);
  await create('SERVICE_DOC', '续签文档');
  await editor.getByLabel('模板版本').fill('v2');
  await upload.setInputFiles(await docxFile());
  await save();
  const second = rows.filter({ hasText: '续签文档' });
  await expect(second).toBeVisible();
  await publish(second);
  const { main, dialog } = await releases(page);
  await main.getByText('创建跨环境发布').click();
  await chooseReleaseType(page, dialog, '文档模板');
  const resource = dialog.getByRole('combobox', { name: '资源', exact: true });
  await resource.click();
  const menu = await selectMenu(page, resource);
  const first = menu.getByTitle('服务协议文档 (SERVICE_DOC / v1)');
  const selected = menu.getByTitle('续签文档 (SERVICE_DOC / v2)');
  await expect(first).toBeVisible();
  await expect(selected).toBeVisible();
  await resource.fill('v2');
  await expect(first).toBeHidden();
  await selected.click();
  const versions = dialog.getByRole('combobox', { name: '已发布版本' });
  await versions.click();
  const options = await selectMenu(page, versions);
  await expect(options.getByTitle('修订 1 · 7101')).toHaveCount(0);
  await options.getByTitle(/^修订 1 · 92/).click();
  await dialog.getByText('生成发布包并检查依赖').click();
  const dependency = dialog.getByRole('row').filter({ hasText: 'DOCUMENT_TEMPLATE' });
  await expect(dependency).toContainText('SERVICE_DOC / v2');
  await expect(dialog).not.toContainText('SERVICE_DOC / v1');
});

test('合同发布绑定主体、授权和印章，按签订时的文档修订安装，应用和撤回保留草稿', async ({ consolePage: page }) => {
  const { original, editor, save, publish } = await library(page);
  await original.getByText('编辑', { exact: true }).click();
  await editor.getByLabel('模板名称').fill('新文档');
  await save();
  await expect(original).toContainText('新文档');
  await publish(original);

  const { main, history, dialog } = await pushRelease(page, '合同模板', '服务协议', 'SERVICE', 1, '当前应用');
  await history.getByText('刷新').click();
  await history.getByRole('row').filter({ hasText: 'SERVICE · 合同模板' }).getByText('查看').click();
  const check = main.getByRole('button', { name: '重新预检' });
  const install = main.getByRole('button', { name: '开始安装' });
  await check.click();
  for (const [slot, name, target] of [
    ['entity', '签署主体', 'DEMO'],
    ['signer', '签署人', 'OPERATOR / DEMO'],
    ['seal', '印章', 'COMPANY']
  ]) {
    await expect(main).toContainText('待处理依赖 · ' + name);
    await expect(install).toBeDisabled();
    await bindTarget(page, new RegExp('^signing\\.' + slot + '\\.0\\.'), target);
    await check.click();
  }
  await expect(install).toBeEnabled();
  await install.click();
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  const apply = dialog.getByRole('button', { name: '应用为本地稳定版本' });
  await dialog.getByLabel('操作原因').fill('验证合同和文档关联发布');
  for (const code of ['SERVICE_DOC / v1', 'SERVICE']) {
    await expect(dialog.getByRole('region', { name: code + ' 的运行时影响', exact: true })).toContainText(
      '启用 → 启用'
    );
    await expect(apply).toBeDisabled();
    await dialog.getByRole('checkbox', { name: '确认替换 ' + code, exact: true }).check();
  }
  await apply.click();
  const manageContract = main.getByRole('link', { name: '管理 SERVICE', exact: true });
  const manageDoc = main.getByRole('link', { name: '管理 SERVICE_DOC / v1', exact: true });
  const inspect = async (active: number) => {
    const trigger = main.getByRole('button', { name: '版本历史', exact: true });
    await trigger.click();
    const version = (n: number) => dialog.getByRole('button', { name: '查看版本 ' + n, exact: true });
    await expect(version(active)).toContainText('当前生效');
    await expect(version(active === 1 ? 3 : 1)).toContainText('已退役');
    await expect(version(2)).toContainText('草稿');
    await version(active).click();
    await expect(dialog).toContainText('标准服务协议');
    await dialog.getByText('查看原始 JSON', { exact: true }).click();
    const raw = dialog.locator('details pre');
    await expect(raw).toContainText('"documentRevisionId": "' + (active === 1 ? '7101' : '9204') + '"');
    await expect(raw).toContainText('"documentMappingId": "' + (active === 1 ? '4201' : '9203') + '"');
    await expect(raw).toContainText('"signingAuthorizationId": "1251"');
    await page.keyboard.press('Escape');
    await expect(trigger).toBeFocused();
  };
  await manageContract.click();
  await inspect(3);
  await page.goBack();
  await expect(manageContract).toBeFocused();
  await manageDoc.click();
  await original.getByText('版本与发布').click();
  await expect(dialog.getByRole('button', { name: '查看版本 3' })).toContainText('当前生效');
  await expect(dialog).toContainText('服务协议文档');
  await page.keyboard.press('Escape');
  await page.goBack();
  await expect(manageDoc).toBeFocused();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await dialog.getByLabel('操作原因').fill('核对原合同和新文档分别恢复');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('已撤回');
  await openMenu(page, '/platform/contracts');
  await inspect(1);
  await openMenu(page, '/platform/document-templates');
  await original.getByText('版本与发布').click();
  const restored = dialog.getByRole('button', { name: '查看版本 2', exact: true });
  await expect(restored).toContainText('当前生效');
  await restored.click();
  await expect(dialog).toContainText('新文档');
});

test('修改印章后预检要求重新绑定，停用授权后候选列表立即排除旧签署人', async ({ consolePage: page }) => {
  const { main, history } = await pushRelease(page, '合同模板', '服务协议', 'SERVICE', 1, '当前应用');
  const check = main.getByRole('button', { name: '重新预检' });
  const install = main.getByRole('button', { name: '开始安装' });
  const review = async () => {
    await history.getByText('刷新').click();
    await history.getByRole('row').filter({ hasText: 'SERVICE · 合同模板' }).getByText('查看').click();
    await check.click();
  };
  const identities = async () => {
    await openMenu(page, '/platform/contracts');
    await main.getByRole('tab', { name: '签署身份' }).click();
  };
  await review();
  await bindTarget(page, /^signing\.entity\./, 'DEMO');
  await bindTarget(page, /^signing\.signer\./, 'OPERATOR / DEMO');
  await bindTarget(page, /^signing\.seal\./, 'COMPANY');
  await check.click();
  await expect(install).toBeEnabled();

  await identities();
  await main
    .getByRole('row')
    .filter({ hasText: 'COMPANY' })
    .filter({ hasText: '公司印' })
    .getByText('编辑', { exact: true })
    .click();
  const edit = page.getByRole('dialog');
  await edit.locator('#sealName').fill('公章修订');
  await edit.getByText('确定', { exact: true }).click();
  await expect(edit).toBeHidden();
  await expect(main).toContainText('公章修订');
  await openMenu(page, '/platform/metadata-releases');
  await review();
  await expect(main).toContainText('签署资源已修改');
  await expect(install).toBeDisabled();
  await bindTarget(page, /^signing\.seal\./, 'COMPANY');
  await check.click();
  await expect(install).toBeEnabled();
  await identities();
  await main.getByRole('button', { name: /停用签署授权 1251/ }).click();
  await page.getByText('确认停用', { exact: true }).click();
  await expect(main.getByRole('button', { name: /停用签署授权 1251/ })).toHaveCount(0);
  await openMenu(page, '/platform/metadata-releases');
  await review();
  await expect(main).toContainText('签署资源已停用、授权已失效或不再满足要求');
  await expect(install).toBeDisabled();
  await main.getByRole('button', { name: '修改环境绑定' }).click();
  const select = main.getByRole('combobox', { name: /待绑定依赖/ });
  await select.press('ArrowDown');
  await (await selectMenu(page, select)).getByTitle(/^signing\.signer\./).click();
  await expect(main).toContainText('未找到符合要求的目标资源');
  await expect(main.getByRole('radio', { name: 'OPERATOR / DEMO' })).toHaveCount(0);
  await expect(main.getByRole('button', { name: '保存绑定修订' })).toBeDisabled();
});

test('初始化发布绑定应用权限，应用与撤回影响后续执行，已提交任务保持原配置', async ({ consolePage: page }) => {
  const code = 'demo_base';
  const { main, history, dialog } = await pushRelease(page, 'IAM 初始化模板', '管理后台初始权限', code, 1, '当前应用');
  await openMenu(page, '/platform/tenant-app-initialization');
  const configure = main.getByRole('button', { name: '配置版本', exact: true });
  const app = main.getByRole('combobox', { name: '选择应用' });
  const role = dialog.getByLabel('选择角色 审计员（AUDITOR）');
  await configure.click();
  await dialog.getByLabel('版本说明').fill('双角色复核');
  await dialog.getByRole('tab', { name: '角色定义' }).click();
  await role.check();
  await dialog.getByRole('button', { name: '发布版本' }).click();
  await expect(dialog).toBeHidden();
  await expect(main.getByRole('row').filter({ hasText: '双角色复核' })).toContainText('当前版本');
  const selectedId = async () => {
    const text = await main.getByText(/^当前版本 \d+$/).innerText();
    return text.replace('当前版本 ', '');
  };
  const secondId = await selectedId();
  const visit = async () => {
    await openMenu(page, '/platform/metadata-releases');
    await history.getByText('刷新').click();
    await history.getByRole('row').filter({ hasText: code }).getByText('查看').click();
  };
  await visit();
  const check = main.getByRole('button', { name: '重新预检' });
  await check.click();
  await expect(main).toContainText('待处理依赖 · 权限');
  await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
  await bindTarget(page, /^iam\.permission\.0\./, 'bi:dashboard:view');
  await check.click();
  await main.getByRole('button', { name: '开始安装' }).click();
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  const impact = dialog.getByRole('region', { name: code + ' 的运行时影响' });
  await expect(impact).toContainText('启用 → 启用');
  await expect(impact).toContainText('激活的初始化模板');
  await expect(impact).toContainText('demo_base → demo_base');
  await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
  await dialog.getByLabel('操作原因').fill('恢复初始成员权限');
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  const manage = main.getByRole('link', { name: '管理 ' + code });
  await manage.click();
  const versions = main.getByRole('button', { name: '版本历史' });
  const inspect = async (active: number) => {
    await versions.click();
    const revision = (v: number) => dialog.getByRole('button', { name: '查看版本 ' + v, exact: true });
    await expect(revision(active)).toContainText('当前生效');
    await expect(revision(5 - active)).not.toContainText('当前生效');
    await expect(revision(3)).toContainText('已发布');
    await expect(revision(1)).toContainText('已发布');
    await page.keyboard.press('Escape');
    await expect(versions).toBeFocused();
    await configure.click();
    await expect(dialog.getByLabel('版本说明')).toHaveValue(active === 3 ? '成员默认可查看看板' : '双角色复核');
    await dialog.getByRole('tab', { name: '角色定义' }).click();
    await expect(role).toBeChecked({ checked: active === 2 });
    await dialog.getByRole('button', { name: '取消发布' }).click();
    await expect(configure).toBeFocused();
  };
  await inspect(3);
  const thirdId = await selectedId();
  expect(thirdId).not.toBe(secondId);
  await choose(page, app, '协作中心（studio）');
  await expect(main).toContainText('当前版本 402');
  await choose(page, app, '管理后台（demo）');
  await expect(main).toContainText('当前版本 ' + thirdId);
  const start = Date.now();
  await page.clock.setFixedTime(start);
  const run = async (id: string) => {
    await main.getByRole('tab', { name: '执行与结果' }).click();
    await main.getByRole('button', { name: '新建初始化' }).click();
    await choose(page, dialog.getByRole('combobox', { name: '执行目标租户' }), '研发租户（dev）');
    await dialog.getByRole('button', { name: '提交初始化' }).click();
    await expect(dialog).toContainText('待执行');
    await expect(dialog).toContainText(id);
    await dialog.getByRole('button', { name: '关闭执行详情' }).click();
    await expect(dialog).toBeHidden();
    return main.getByRole('searchbox', { name: '执行 ID' }).inputValue();
  };
  const firstRun = await run(thirdId);
  await visit();
  await main.getByRole('tab', { name: '发布结果' }).click();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await expect(impact).toContainText('demo_base → demo_base');
  await dialog.getByLabel('操作原因').fill('恢复两个角色');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('已撤回');
  await openMenu(page, '/platform/tenant-app-initialization');
  await inspect(2);
  expect(await selectedId()).toBe(secondId);
  const nextRun = await run(secondId);
  expect(nextRun).not.toBe(firstRun);
  await page.clock.setFixedTime(start + 5000);
  // Both jobs become runnable on the same poll. Only the first worker to finish adds the shared grant.
  const grantCounts: number[] = [];
  for (const [id, roleCount] of [
    [firstRun, 1],
    [nextRun, 2]
  ] as const) {
    await main.getByRole('searchbox', { name: '执行 ID' }).fill(id);
    await main.getByText('查询', { exact: true }).click();
    const row = main.getByRole('row').filter({ hasText: id });
    await expect(row).toContainText('已完成');
    await row.getByText('查看', { exact: true }).click();
    await dialog.getByText('执行摘要原文').click();
    const summary = JSON.parse(await dialog.locator('pre').innerText());
    expect(summary).toMatchObject({ roleCount, dataScopeCount: 1, roleDataScopeGrantCount: 0 });
    grantCounts.push(summary.rolePermissionGrantCount);
    await dialog.getByRole('button', { name: '关闭执行详情' }).click();
    await expect(dialog).toBeHidden();
  }
  expect(grantCounts.sort()).toEqual([0, 1]);
});
