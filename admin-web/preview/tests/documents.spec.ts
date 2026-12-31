import { expect, type Locator, type Page } from '@playwright/test';
import { strFromU8, strToU8, unzipSync, zipSync } from 'fflate';
import { PDFDocument } from 'pdf-lib';
import { historyResult } from '../mocks/history';
import { library, docxFile, pdfFile } from './documentFixture';
import { expectLocalFormLabels, choose, openMenu, switchTenant, test, watchVisibleDialog, removeFileOnPhone } from './console';

test('模板切成卡片时，收起的映射操作可从同一条记录继续用键盘打开', async ({ consolePage: page }) => {
  const { original } = await library(page);
  const manage = original.getByRole('button', { name: '管理映射 服务协议文档' });
  await manage.focus();
  await page.setViewportSize({ width: 390, height: 780 });
  const fields = original.getByRole('button', { name: '更多字段' });
  await expect(fields).toBeFocused();
  await expect(fields).toBeInViewport();
  await page.keyboard.press('Enter');
  await page.keyboard.press('Shift+Tab');
  await expect(manage).toBeFocused();
  await page.setViewportSize({ width: 1440, height: 930 });
  await expect(original.getByRole('article')).toHaveCount(0);
  await expect(manage).toBeFocused();
  await expect(manage).toBeInViewport();
});

test('新增文档模板校验编码、文件类型和重复版本，修正后带有默认字段映射并按编码排序', async ({ consolePage: page }) => {
  const { rows, editor, upload, create, save } = await library(page);
  await create('');
  await save();
  await expect(editor.getByLabel('模板编码')).toBeFocused();
  await expect(editor.getByLabel('模板名称')).toHaveValue('保密协议');
  await editor.getByLabel('模板编码').fill('NDA!');
  await save();
  await expect(editor).toContainText('请选择文档模板文件');
  const file = await docxFile();
  const selectFile = editor.getByRole('button', { name: '选择 DOCX / PDF', exact: true });
  const chooseFile = page.waitForEvent('filechooser');
  await selectFile.click();
  await (await chooseFile).setFiles(file);
  await removeFileOnPhone(editor, selectFile);
  await expect(editor).not.toContainText(file.name);
  await upload.setInputFiles(file);
  await save();
  await expect(editor).toContainText('编码只能包含');
  await expect(editor.getByLabel('模板编码')).toBeFocused();
  await editor.getByLabel('模板编码').fill('SERVICE_DOC');
  await save();
  await expect(editor).toContainText('模板编码和版本已存在');
  await expect(editor.getByLabel('模板编码')).toBeFocused();
  await editor.getByLabel('模板编码').fill('NDA');
  await choose(page, editor.getByRole('combobox', { name: /模板类型/ }), 'PDF 表单模板');
  await save();
  await expect(editor).toContainText('文件与模板类型不匹配');
  await expect(editor.getByLabel('模板名称')).toHaveValue('保密协议');
  await choose(page, editor.getByRole('combobox', { name: /模板类型/ }), 'DOCX 文本模板');
  await save();
  await expect(editor).toBeHidden();
  await expect(rows).toHaveCount(2);
  await expect(rows.first()).toContainText('NDA / v1');
  await expect(rows.first()).toContainText('保密协议.docx');
  await expect(rows.first()).toContainText('默认字段映射');
  await expect(rows.first()).toContainText('共 1 个映射');
  await expect(rows.first()).toContainText('发布后启用');
});

test('替换文档拒绝空文件，换为 PDF 后保留字段映射，取消停用并发布退役修订后仍保留内容历史', async ({
  consolePage: page
}) => {
  const { original, replace, confirm, publish, editor, revisions } = await library(page);
  const pdf = await pdfFile();
  await replace(original, { ...pdf, buffer: Buffer.alloc(0) });
  await expect(original).toContainText('文档模板文件不能为空');
  await expect(original).toContainText('服务协议.docx');
  await replace(original, pdf);
  await expect(original).toContainText('签约单位.pdf');
  await expect(original).toContainText('PDF 表单');
  await expect(original).toContainText('默认映射');
  await expect(original).toContainText('有待发布修改');
  await publish(original);
  await original.getByText('停用', { exact: true }).click();
  await confirm.getByText('取消', { exact: true }).click();
  await expect(original.getByRole('button', { name: /停用/ })).toBeFocused();
  await expect(original).not.toContainText('有待发布修改');
  await original.getByText('停用', { exact: true }).click();
  await confirm.getByText('确定', { exact: true }).click();
  await expect(original).toContainText('发布后停用');
  await publish(original);
  await expect(original.getByRole('button', { name: /删除/ })).toHaveCount(0);
  await original.getByText('编辑', { exact: true }).click();
  await expect(editor.getByLabel('模板编码')).toBeDisabled();
  await expect(editor.getByLabel('模板版本')).toBeDisabled();
  await editor.getByText('取消', { exact: true }).click();
  await original.getByText('版本与发布').click();
  await expect(revisions).toContainText('版本 3');
  await expect(revisions.getByText('当前生效', { exact: true })).toHaveCount(0);
  await expect(revisions.getByRole('button', { name: '发布', exact: true })).toBeDisabled();
  await revisions.getByRole('button', { name: '关闭', exact: true }).click();
  await openMenu(page, '/platform/contracts');
  await page.getByRole('button', { name: '管理版本 服务协议' }).click();
  await page.getByRole('button', { name: '编辑版本 2', exact: true }).click();
  const workspace = page.getByRole('dialog', { name: /版本工作区/ });
  await workspace.getByRole('combobox', { name: '文档发布版本' }).press('ArrowDown');
  const choices = page.locator('.ant-select-dropdown:visible');
  await expect(choices).toContainText('已固定历史修订 7101');
  await expect(choices).not.toContainText('服务协议文档 / v1');
});

test('删除新映射可取消，确认后可直接编辑模板，受引用的映射禁止删除并保留表单', async ({ consolePage: page }) => {
  const { original, editor, save, confirm } = await library(page);
  const mapping = page.getByRole('dialog', { name: /管理字段映射/ });
  const form = page.getByRole('dialog', { name: /新增字段映射|编辑字段映射/ });
  await original.getByText('管理映射').click();
  await mapping.getByRole('button', { name: '新增映射' }).click();
  await form.getByLabel('映射编码').fill('');
  await save(form);
  await expect(form.getByLabel('映射编码')).toBeFocused();
  await form.getByLabel('映射编码').fill(' DEFAULT ');
  await form.getByLabel('映射名称').fill('补充字段');
  await save(form);
  await expect(form).toContainText('字段映射编码重复');
  await expect(form.getByLabel('映射编码')).toBeFocused();
  await expect(form.getByLabel('映射名称')).toHaveValue('补充字段');
  await form.getByLabel('映射编码').fill('EXTRA!');
  await save(form);
  await expect(form).toContainText('编码只能包含');
  await expect(form.getByLabel('映射编码')).toBeFocused();
  await form.getByLabel('映射编码').fill('EXTRA');
  await save(form);
  await expect(form).toBeHidden();
  await expect(original).toContainText('共 2 个映射');
  await expect(original.getByRole('button', { name: /管理映射/ })).toBeFocused();
  await original.getByText('管理映射').click();
  await mapping.getByRole('button', { name: '编辑映射 补充字段' }).click();
  const remove = form.getByRole('button', { name: '删除映射' });
  await remove.click();
  await confirm.getByText('取消', { exact: true }).click();
  await expect(remove).toBeFocused();
  await expect(form.getByLabel('映射编码')).toHaveValue('EXTRA');
  await remove.click();
  await confirm.getByText('确定', { exact: true }).click();
  await expect(form).toBeHidden();
  await expect(original).toContainText('共 1 个映射');
  await expect(original.getByRole('button', { name: /管理映射/ })).toBeFocused();
  await original.getByText('编辑', { exact: true }).click();
  await editor.getByLabel('模板名称').fill('映射删减后保存');
  await save();
  await expect(editor).toBeHidden();
  await expect(original).toContainText('映射删减后保存');
  await original.getByText('管理映射').click();
  await mapping.getByRole('button', { name: '编辑映射 默认映射' }).click();
  await expectMappingFooter(form);
  await form.getByLabel('字段映射键 1.1.9', { exact: true }).click();
  await remove.click();
  await confirm.getByText('确定', { exact: true }).click();
  await expect(confirm).toBeHidden();
  await expect(form.getByText('该字段映射已被业务引用，不能删除')).toBeInViewport({ ratio: 1 });
  await expect(form.getByRole('button', { name: '删除映射' })).toBeFocused();
  await expect(form.getByLabel('映射编码')).toHaveValue('DEFAULT');
  await form.getByRole('button', { name: '取消', exact: true }).click();
  await expect(form).toBeHidden();
  await expect(original).toContainText('默认映射');
  await expect(original.getByRole('button', { name: /管理映射/ })).toBeFocused();
});

test('文档模板修改类型需替换源文件，不改内容保存不产生空白修订', async ({ consolePage: page }) => {
  const { original, editor, save } = await library(page);
  await original.getByText('编辑', { exact: true }).click();
  const type = editor.getByRole('combobox', { name: /模板类型/ });
  await choose(page, type, 'PDF 表单模板');
  await save();
  await expect(editor).toContainText('请通过替换文件更改模板类型');
  await choose(page, type, 'DOCX 文本模板');
  await save();
  await expect(editor).toBeHidden();
  await expect(original).not.toContainText('有待发布修改');
  await expect(original).toContainText('服务协议.docx');
});

async function firstContractVariables(page: Page, main: Locator) {
  await openMenu(page, '/platform/contracts');
  await main.getByText('新增模板', { exact: true }).click();
  const modal = page.getByRole('dialog', { name: '新增合同模板' });
  await modal.getByLabel('模板编码').fill('CONFIDENTIAL');
  await modal.getByLabel('模板名称').fill('保密合同');
  await modal.getByLabel('业务场景').fill('LEGAL');
  await modal.getByRole('button', { name: '确定', exact: true }).click();
  await main.getByRole('button', { name: '管理版本 保密合同' }).click();
  await page.getByText('新建草稿版本', { exact: true }).click();
  const workspace = page.getByRole('dialog', { name: /版本工作区/ });
  await workspace.getByText('变量与样例', { exact: true }).click();
  return workspace;
}

test('新合同从已发布的 DOCX 读取跨文字片段的变量，重复变量去重，替换草稿不影响新合同', async ({
  consolePage: page
}) => {
  const { original, replace, publish, main } = await library(page);
  const file = await docxFile();
  const archive = unzipSync(file.buffer);
  const entry = 'word/document.xml';
  archive[entry] = strToU8(
    strFromU8(archive[entry]).replace(
      '</w:body>',
      '<w:p><w:r><w:t>${service</w:t></w:r><w:r><w:t>Date} ${serviceDate} ${非法} ${bad.path}</w:t></w:r></w:p>' +
        '<w:tbl><w:tr><w:tc><w:p><w:r><w:t>${clauseTitle}</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body>'
    )
  );
  await replace(original, { ...file, name: '签署时间.docx', buffer: Buffer.from(zipSync(archive)) });
  await expect(original).toContainText('签署时间.docx');
  await publish(original);
  await replace(original, file);
  await expect(original).toContainText('保密协议.docx');
  const workspace = await firstContractVariables(page, main);
  await expect(workspace.getByLabel('变量 1 标识')).toHaveValue('customerName');
  await expect(workspace.getByLabel('变量 2 标识')).toHaveValue('serviceDate');
  await expect(workspace.getByLabel('变量 3 标识')).toHaveValue('clauseTitle');
  await expect(workspace.getByLabel('变量 4 标识')).toHaveCount(0);
});

test('新合同读取已发布的 PDF 可写字段，跳过只读字段，按字段名补齐默认映射', async ({ consolePage: page }) => {
  const { original, replace, publish, main } = await library(page);
  const pdf = await pdfFile();
  const document = await PDFDocument.load(pdf.buffer);
  const form = document.getForm();
  const sheet = document.getPage(0);
  for (const [index, name] of ['validUntil', 'serialNo', 'address'].entries()) {
    const field = form.createTextField(name);
    field.addToPage(sheet, { x: 40, y: 400 - index * 70, width: 300, height: 32 });
    if (name === 'serialNo') field.enableReadOnly();
  }
  await replace(original, { ...pdf, buffer: Buffer.from(await document.save()) });
  await expect(original).toContainText('签约单位.pdf');
  await publish(original);
  const workspace = await firstContractVariables(page, main);
  await expect(workspace.getByLabel('变量 1 标识')).toHaveValue('customerName');
  await expect(workspace.getByLabel('变量 2 标识')).toHaveValue('address');
  await expect(workspace.getByLabel('变量 3 标识')).toHaveValue('validUntil');
  await expect(workspace.getByLabel('变量 4 标识')).toHaveCount(0);
});

for (const format of ['损坏的 DOCX', '无表单的 PDF']) {
  test(format + ' 不能发布，保留失败原因和草稿，替换文件后可以重新发布', async ({ consolePage: page }) => {
    const { original, replace, publish, rejectPublication } = await library(page);
    const blank = await PDFDocument.create();
    blank.addPage([300, 500]);
    const file =
      format === '损坏的 DOCX'
        ? { ...(await docxFile()), buffer: Buffer.from('Invalid document') }
        : { ...(await pdfFile()), buffer: Buffer.from(await blank.save()) };
    await replace(original, file);
    await expect(original).toContainText('有待发布修改');
    await rejectPublication(format === '损坏的 DOCX' ? '文档内容无法读取' : 'PDF 缺少表单');
    await replace(original, { ...(await docxFile()), name: '修订文件.docx' });
    await expect(original).toContainText('修订文件.docx');
    await publish(original);
  });
}

test('文件类型修改失败后可继续编辑或放弃，错误和输入留在当前表单，返回原行', async ({ consolePage: page }) => {
  const { main, original, editor, save } = await library(page);
  const edit = original.getByRole('button', { name: /编辑/ });
  await edit.click();
  const type = editor.getByRole('combobox', { name: /模板类型/ });
  await choose(page, type, 'PDF 表单模板');
  await save();
  await expect(editor).toContainText('请通过替换文件更改模板类型');
  await editor.getByRole('button', { name: '取消', exact: true }).click();
  const discard = page.getByRole('dialog').filter({ hasText: '放弃未保存的修改' });
  await discard.getByText('继续编辑', { exact: true }).click();
  await expect(editor).toContainText('PDF 表单模板');
  await expect(editor).toContainText('请通过替换文件更改模板类型');
  await editor.getByRole('button', { name: '取消', exact: true }).click();
  await discard.getByText('放弃修改', { exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(main).not.toContainText('请通过替换文件更改模板类型');
  await expect(edit).toBeFocused();
  await edit.click();
  await expect(editor).toContainText('DOCX 文本模板');
  await expect(editor).not.toContainText('请通过替换文件更改模板类型');
  await editor.getByRole('button', { name: '取消', exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(edit).toBeFocused();
});

for (const target of ['草稿版本', '停用模板']) {
  test(`新合同草稿引用的映射不能直接删除，取消删除后仍保留，删除${target}后可移除映射`, async ({
    consolePage: page
  }) => {
    const { main, original, publish, save, confirm } = await library(page);
    const manager = page.getByRole('dialog', { name: /管理字段映射/ });
    const form = page.getByRole('dialog', { name: /新增字段映射|编辑字段映射/ });
    await original.getByText('管理映射').click();
    await manager.getByRole('button', { name: '新增映射' }).click();
    await form.getByLabel('映射编码').fill('A_CONTRACT');
    await form.getByLabel('映射名称').fill('保密条款');
    await save(form);
    await expect(form).toBeHidden();
    await expect(original).toContainText('共 2 个映射');
    await publish(original);
    const workspace = await firstContractVariables(page, main);
    await page.getByRole('button', { name: '关闭版本工作区' }).click();
    await expect(workspace).toBeHidden();

    const removeMapping = async () => {
      await openMenu(page, '/platform/document-templates');
      await original.getByText('管理映射').click();
      await manager.getByRole('button', { name: '编辑映射 保密条款' }).click();
      await form.getByRole('button', { name: '删除映射' }).click();
      await confirm.getByText('确定', { exact: true }).click();
    };
    await removeMapping();
    await expect(confirm).toBeHidden();
    await expect(form.getByText('该字段映射已被业务引用，不能删除')).toBeInViewport({ ratio: 1 });
    await expect(form.getByRole('button', { name: '删除映射' })).toBeFocused();
    await form.getByRole('button', { name: '取消', exact: true }).click();
    await expect(form).toBeHidden();

    await openMenu(page, '/platform/contracts');
    if (target === '停用模板') {
      await main.getByRole('button', { name: '停用模板 保密合同' }).click();
      await page.getByRole('dialog').getByText('停用', { exact: true }).click();
      const drop = main.getByRole('button', { name: '删除模板 保密合同' });
      await drop.click();
      await page.getByRole('dialog').getByText('取消', { exact: true }).click();
      await expect(drop).toBeVisible();
      await drop.click();
      await page.getByRole('dialog').getByText('删除模板', { exact: true }).click();
      await expect(drop).toHaveCount(0);
    } else {
      await main.getByRole('button', { name: '管理版本 保密合同' }).click();
      const list = page.getByRole('dialog', { name: '保密合同 · 版本管理' });
      const removeDraft = list.getByRole('button', { name: /删除草稿版本/ });
      await removeDraft.click();
      const discard = page.getByRole('dialog').filter({ hasText: '确认删除草稿版本？' });
      await discard.getByText('取消', { exact: true }).click();
      await expect(removeDraft).toBeFocused();
      await removeDraft.click();
      await discard.getByText('删除草稿', { exact: true }).click();
      await expect(removeDraft).toHaveCount(0);
      await page.getByRole('button', { name: '关闭版本工作区' }).click();
      await expect(list).toBeHidden();
    }
    await removeMapping();
    await expect(form).toBeHidden();
    await expect(original).toContainText('共 1 个映射');
    await expect(original).toContainText('有待发布修改');
  });
}

test('草稿状态不能直接发布，改为启用后同一份模板可以发布', async ({ consolePage: page }) => {
  const { original, editor, save, rejectPublication, publish } = await library(page);
  const change = async (status: string) => {
    await original.getByText('编辑', { exact: true }).click();
    await choose(page, editor.getByRole('combobox', { name: /发布后的状态/ }), status);
    await save();
    await expect(editor).toBeHidden();
    await expect(original).toContainText('有待发布修改');
  };
  await change('草稿');
  await expect(original.getByText('草稿', { exact: true })).toBeVisible();
  await rejectPublication('请先将发布后的状态设为启用或停用');
  await change('启用');
  await expect(original).toContainText('发布后启用');
  await publish(original);
  await expect(original.getByText('启用', { exact: true })).toBeVisible();
});

test('关闭模板和映射时保留原有标题与底栏，焦点回到入口后可以立即重开', async ({ consolePage: page }) => {
  const { main, original, editor } = await library(page);
  const create = main.getByText('新增模板', { exact: true });
  await create.click();
  const checkCreate = await watchVisibleDialog(editor);
  await editor.getByRole('button', { name: '取消' }).click();
  await expect(editor).toBeHidden();
  await checkCreate();
  const manage = original.getByText('管理映射', { exact: true });
  const manager = page.getByRole('dialog', { name: /管理字段映射/ });
  const mapping = page.getByRole('dialog', { name: /编辑字段映射|新增字段映射/ });
  await manage.click();
  const checkManager = await watchVisibleDialog(manager);
  await manager.getByRole('button', { name: '编辑映射 默认映射' }).click();
  await expect(manager).toBeHidden();
  await checkManager();
  await expectMappingFooter(mapping);
  const checkEdit = await watchVisibleDialog(mapping);
  await mapping.getByRole('button', { name: '取消' }).click();
  await expect(mapping).toBeHidden();
  await checkEdit();
  await expect(original.getByRole('button', { name: /管理映射/ })).toBeFocused();
  await manage.click();
  await manager.getByRole('button', { name: '新增映射' }).click();
  await expect(mapping.getByLabel('映射编码')).toHaveValue('default');
  await expect(mapping.getByRole('button', { name: '删除映射' })).toHaveCount(0);
  await mapping.getByRole('button', { name: '取消' }).click();
  await expect(mapping).toBeHidden();
  await expect(original.getByRole('button', { name: /管理映射/ })).toBeFocused();
});

async function expectMappingFooter(form: Locator) {
  // During the zoom transition an offscreen footer briefly looks visible.
  await expect(form).toBeVisible();
  await expect(form).not.toHaveClass(/zoom-(?:enter|appear|leave)/);
  for (const action of ['删除映射', '取消', '确定']) {
    await expect(form.getByRole('button', { name: action, exact: true })).toBeInViewport({ ratio: 0.99 });
  }
}

for (const width of [320, 390, 657]) {
  test('窄屏连续打开映射和删除确认时保持取消按钮焦点，退出只关闭最内层 ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 780 });
    await page.getByRole('button', { name: '打开导航' }).click();
    await openMenu(page, '/platform/document-templates');
    const card = page.getByRole('article', { name: /服务协议文档/ });
    await card.getByRole('button', { name: '更多字段' }).click();
    const manage = card.getByRole('button', { name: '管理映射 服务协议文档' });
    await manage.click();
    await page.getByRole('button', { name: '编辑映射 默认映射' }).click();
    const form = page.getByRole('dialog', { name: '编辑字段映射' });
    const remove = form.getByRole('button', { name: '删除映射' });
    await expectMappingFooter(form);
    await remove.click();
    const popup = page.getByRole('tooltip');
    await expect(popup).toBeVisible();
    await form.evaluate(async (element) => {
      await Promise.allSettled(
        element
          .getAnimations({ subtree: true })
          .filter((animation) => animation.effect?.getTiming().iterations !== Infinity)
          .map((animation) => animation.finished)
      );
    });
    await expect(popup.getByRole('button', { name: '取消' })).toBeFocused();
    await expect(form.getByRole('tooltip')).toBeVisible();
    await expect(popup).toBeInViewport({ ratio: 0.99 });
    await page.keyboard.press('Tab');
    await expect(popup.getByRole('button', { name: '确定' })).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(popup).toBeHidden();
    await expect(remove).toBeFocused();
    await expect(form.getByLabel('映射编码')).toHaveValue('DEFAULT');
    await page.keyboard.press('Escape');
    await expect(form).toBeHidden();
    await expect(manage).toBeFocused();
    await expect(card).toContainText('共 1 个映射');
  });
}

test('配置新增、重复键改正、版本内容来回切换及差异比较。移除配置后已发布版保持原样', async ({ consolePage: page }) => {
  const { original, editor, revisions, save, publish } = await library(page);
  const edit = () => original.getByText('编辑', { exact: true }).click();
  const add = editor.getByRole('button', { name: /新增配置字段/ });
  await edit();
  await add.click();
  await editor.getByLabel('配置键 1', { exact: true }).fill('region');
  await editor.getByLabel('配置值 1', { exact: true }).fill('East');
  await add.click();
  await editor.getByLabel('配置键 2', { exact: true }).fill('region');
  await editor.getByLabel('配置值 2', { exact: true }).fill('North');
  await save();
  await expect(editor).toContainText(/重复/);
  await expect(editor.getByLabel('配置键 2', { exact: true })).toBeFocused();
  await editor.getByLabel('配置键 2', { exact: true }).fill('backup');
  await save();
  await expect(editor).toBeHidden();
  await expect(original).toContainText('有待发布修改');
  await publish(original);
  await edit();
  await expect(editor.getByLabel('配置值 2', { exact: true })).toHaveValue('North');
  await editor.getByRole('button', { name: '删除配置 2', exact: true }).click();
  await expect(editor.getByLabel('配置值 2', { exact: true })).toHaveCount(0);
  await editor.getByLabel('配置值 1', { exact: true }).fill('South');
  await save();
  await expect(editor).toBeHidden();
  await original.getByText('版本与发布').click();
  const choices = revisions.getByRole('checkbox', { name: /参与比较/ });
  await expect(choices).toHaveCount(3);
  await choices.nth(0).check();
  await choices.nth(1).check();
  await revisions.getByText('比较所选版本', { exact: true }).click();
  const comparison = revisions.getByRole('region', { name: '版本差异' });
  await expect(comparison).toContainText('North');
  await expect(comparison).toContainText('South');
  const removed = comparison.getByRole('row').filter({ hasText: '模板设置 / backup' });
  await expect(removed.getByRole('cell').nth(1)).toHaveText('North');
  await expect(removed.getByRole('cell').nth(2)).toHaveText('（不存在）');
  const changed = comparison.getByRole('row').filter({ hasText: '模板设置 / region' });
  await expect(changed.getByRole('cell').nth(1)).toHaveText('East');
  await expect(changed.getByRole('cell').nth(2)).toHaveText('South');
  await expect(comparison).not.toContainText('templateCode');
  const tabs = revisions.getByRole('tab');
  await tabs.first().click();
  await expect(comparison).toBeHidden();
  await revisions.getByRole('tab', { name: '内容差异' }).click();
  await expect(comparison).toContainText('North');
  await revisions.getByRole('button', { name: '关闭', exact: true }).click();
  await expect(original).toContainText('有待发布修改');
});

test('映射数组增删、转换规则和重复目标字段校验，保留原行和错误行并能原地修正', async ({ consolePage: page }) => {
  const { original, save } = await library(page);
  const editor = page.getByRole('dialog', { name: '编辑字段映射' });
  const manager = page.getByRole('dialog', { name: /管理字段映射/ });
  const button = (name: string) => editor.getByRole('button', { name, exact: true });
  const key = (index: string) => editor.getByLabel('字段映射键 ' + index, { exact: true });
  const value = (index: string) => editor.getByLabel('字段映射值 ' + index, { exact: true });
  const edit = async () => {
    await original.getByText('管理映射', { exact: true }).click();
    await manager.getByRole('button', { name: '编辑映射 默认映射' }).click();
    await expect(value('1.1.1')).toHaveValue('customerName');
    await expectLocalFormLabels(editor, '发布后的状态');
  };
  await edit();
  await button('新增字段映射字段').click();
  await key('2').fill('invalid');
  await value('2').fill('extra');
  await save(editor);
  await expect(editor).toContainText('字段映射只支持 fields 属性');
  await button('删除字段映射 2').click();
  await expect(key('2')).toHaveCount(0);
  await button('新增数组项 1.1.6').click();
  await value('1.1.6.1').fill('BAD');
  await save(editor);
  await expect(editor).toContainText('字段转换规则不正确');
  await value('1.1.6.1').fill('TRIM');
  await button('新增数组项 1').click();
  for (const [i, [name, text]] of [
    ['targetField', 'customerName'],
    ['sourcePath', 'contact'],
    ['type', 'TEXT']
  ].entries()) {
    await button('新增子参数 1.2').click();
    await key('1.2.' + (i + 1)).fill(name);
    await value('1.2.' + (i + 1)).fill(text);
  }
  await save(editor);
  await expect(editor).toContainText(/目标字段.*重复/);
  await expect(value('1.2.2')).toHaveValue('contact');
  await value('1.2.1').fill('contactName');
  await save(editor);
  await expect(editor).toBeHidden();
  await edit();
  await expect(value('1.2.1')).toHaveValue('contactName');
  await expect(value('1.1.6.1')).toHaveValue('TRIM');
  await button('删除字段映射 1.1.6.1').click();
  await button('删除字段映射 1.2').click();
  await expect(value('1.2.1')).toHaveCount(0);
  await save(editor);
  await expect(editor).toBeHidden();
  await edit();
  await expect(value('1.2.1')).toHaveCount(0);
  await expect(value('1.1.6.1')).toHaveCount(0);
  await button('删除字段映射 1').click();
  await save(editor);
  await expect(editor).toContainText('字段映射的 fields 必须是数组');
  await editor.getByRole('button', { name: '取消', exact: true }).click();
  await page.getByRole('dialog').filter({ hasText: '放弃未保存的修改' }).getByText('放弃修改', { exact: true }).click();
  await expect(editor).toBeHidden();
  await edit();
});

test('模板快照比较按 JSON 指针区分删除、空值和数组顺序，忽略同值对象的键顺序', () => {
  const result = historyResult(
    {
      path: '/metadata-changes/DOCUMENT_TEMPLATE/1/versions/compare',
      method: 'GET',
      params: new URLSearchParams({ metadataScope: 'APP', leftId: '11', rightId: '12' }),
      headers: new Headers(),
      signal: new AbortController().signal,
      body: {}
    },
    () => [
      {
        id: '11',
        revisionNo: 1,
        versionNo: '11',
        status: 'PUBLISHED',
        snapshot: {
          template: { configPayload: { 'a/b': { '~key': null }, same: [{ b: 2, a: 1 }] } },
          mappings: ['a', 'b']
        }
      },
      {
        id: '12',
        revisionNo: 2,
        versionNo: '12',
        status: 'DRAFT',
        schemaVersion: 2,
        snapshot: {
          template: { configPayload: { 'a/b': {}, same: [{ a: 1, b: 2 }] } },
          mappings: ['b', 'a']
        }
      }
    ],
    { scope: 'APP', appId: '10' }
  );
  expect(result).toEqual({
    leftId: '11',
    rightId: '12',
    compatible: false,
    differences: [
      { path: '/mappings', beforeJson: '["a","b"]', afterJson: '["b","a"]' },
      { path: '/template/configPayload/a~1b/~0key', beforeJson: 'null', afterJson: undefined }
    ]
  });
});

test('映射里新增子参数和嵌套数组后定位无效数字，修正和删除不跳行，放弃后重开无残留', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  await page.getByRole('button', { name: '打开导航' }).click();
  await openMenu(page, '/platform/document-templates');
  const card = page.getByRole('article', { name: /服务协议文档/ });
  await card.getByRole('button', { name: '更多字段' }).click();
  const manage = card.getByRole('button', { name: '管理映射 服务协议文档' });
  const form = page.getByRole('dialog', { name: '编辑字段映射' });
  const open = async () => {
    await manage.click();
    await page.getByRole('button', { name: '编辑映射 默认映射' }).click();
    await expect(form.getByLabel('字段映射值 1.1.1', { exact: true })).toHaveValue('customerName');
  };
  const action = (name: string) => form.getByRole('button', { name, exact: true });
  const field = (name: string) => form.getByLabel(name, { exact: true });
  await open();
  await action('新增子参数 1.1').click();
  const extra = field('字段映射键 1.1.10');
  await expect(extra).toBeFocused();
  await extra.fill('limits');
  await choose(page, form.getByRole('combobox', { name: '字段映射类型 1.1.10', exact: true }), '数组');
  await choose(page, form.getByRole('combobox', { name: '数组元素类型 1.1.10', exact: true }), '数字');
  const add = action('新增数组项 1.1.10');
  await add.click();
  const item = field('字段映射值 1.1.10.1');
  await expect(item).toBeFocused();
  await item.fill('abc');
  await action('确定').click();
  await expect(form.getByRole('alert')).toContainText('请输入数字');
  await expect(item).toHaveAttribute('aria-invalid', 'true');
  await expect(item).toBeFocused();
  await expect(item).toBeInViewport();
  await expect(item).toHaveValue('abc');
  await item.fill('18');
  await expect(item).not.toHaveAttribute('aria-invalid', 'true');
  await expect(form.getByRole('alert')).toHaveCount(0);
  await action('删除字段映射 1.1.10.1').click();
  await expect(add).toBeFocused();
  await action('删除字段映射 1.1.10').click();
  await expect(field('字段映射键 1.1.9')).toBeFocused();
  await field('字段映射值 1.1.1').fill('newName');
  await action('取消').click();
  const discard = page.getByRole('dialog').filter({ hasText: '放弃未保存的修改' });
  await discard.getByText('继续编辑', { exact: true }).click();
  await expect(field('字段映射值 1.1.1')).toHaveValue('newName');
  await action('取消').click();
  await discard.getByText('放弃修改', { exact: true }).click();
  await expect(manage).toBeFocused();
  await open();
  await expect(extra).toHaveCount(0);
  await action('取消').click();
  await expect(manage).toBeFocused();
});

test('应用共享模板与映射，替换文件后当前文件仅上传租户可见，版本保留各自的来源', async ({ consolePage: page }) => {
  const { rows, create, save, upload, editor, revisions, replace, publish } = await library(page);
  await create('TEAM_DOC', '协作文档');
  await upload.setInputFiles({ ...(await docxFile()), name: '演示版.docx' });
  await save();
  await expect(editor).toBeHidden();
  const shared = rows.filter({ hasText: 'TEAM_DOC' });
  await expect(shared).toContainText('演示版.docx');
  await publish(shared);
  await switchTenant(page, '研发租户');
  await expect(shared).toContainText('协作文档');
  await expect(shared).toContainText('默认字段映射');
  await expect(shared).not.toContainText('演示版.docx');
  await expect(shared).toContainText('当前租户无可见文件');
  await replace(shared, { ...(await docxFile()), name: '研发版.docx' });
  await expect(shared).toContainText('研发版.docx');
  await expect(shared).toContainText('有待发布修改');
  await switchTenant(page, '演示租户');
  await expect(shared).toContainText('有待发布修改');
  await expect(shared).toContainText('当前租户无可见文件');
  await expect(shared).not.toContainText('研发版.docx');
  await shared.getByText('版本与发布').click();
  const raw = revisions.locator('details pre');
  const source = async (version: number, tenantId: string) => {
    await revisions.getByRole('button', { name: '查看版本 ' + version, exact: true }).click();
    if (!(await raw.isVisible())) await revisions.getByText('查看原始 JSON', { exact: true }).click();
    await expect(raw).toContainText('"fileTenantId": "' + tenantId + '"');
    await expect(raw).toContainText('"appId": "10"');
  };
  await source(2, '102');
  await source(1, '101');
  await revisions.getByRole('button', { name: '关闭', exact: true }).click();
  await publish(shared);
  await switchTenant(page, '研发租户');
  await expect(shared).toContainText('研发版.docx');
  await expect(shared).not.toContainText('有待发布修改');
});

test('手机文档卡片展开后收起保留焦点，映射抽屉关闭后仍定位原卡片', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/document-templates');
  await page.setViewportSize({ width: 360, height: 780 });
  const card = page.getByRole('article', { name: /服务协议文档/ });
  const more = card.getByRole('button', { name: '更多字段' }),
    less = card.getByRole('button', { name: '收起字段' });
  await more.click();
  await expect(less).toBeFocused();
  await expect(less).toHaveAttribute('aria-expanded', 'true');
  await less.press('Enter');
  await expect(more).toBeFocused();
  await expect(more).toBeInViewport();
  await expect(more).toHaveAttribute('aria-expanded', 'false');
  await more.press('Space');
  const manage = card.getByRole('button', { name: '管理映射 服务协议文档' });
  await manage.click();
  const dialog = page.getByRole('dialog').last();
  await expect(dialog).toContainText('默认映射');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(manage).toBeFocused();
  await expect(manage).toBeInViewport();
  await expect(less).toHaveAttribute('aria-expanded', 'true');
  await less.click();
  await expect(more).toBeFocused();
  await expect(more).toBeInViewport();
});

for (const action of ['新增文档模板', '编辑文档模板', '管理字段映射', '新增字段映射', '编辑字段映射']) {
  test('文档弹窗刚出现就按 Escape 返回原入口 · ' + action, async ({ consolePage: page }) => {
    const { main, original } = await library(page);
    const opener =
      action === '新增文档模板'
        ? main.getByRole('button', { name: /新增模板/ })
        : action === '编辑文档模板'
          ? original.getByRole('button', { name: /编辑/ })
          : original.getByRole('button', { name: /管理映射/ });
    await opener.click();
    if (action === '新增字段映射' || action === '编辑字段映射') {
      const manager = page.getByRole('dialog', { name: /管理字段映射/ });
      await manager
        .getByRole('button', { name: action === '新增字段映射' ? '新增映射' : '编辑映射 默认映射', exact: true })
        .click();
    }
    const dialog = page.getByRole('dialog', { name: new RegExp(action) });
    await expect(dialog).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('dialog')).toHaveCount(0, { timeout: 2000 });
    await expect(opener).toBeFocused();
    await expect(opener).toBeInViewport();
  });
}

test('新增文档模板继续编辑保留输入，放弃或取消后重开不带上次校验', async ({ consolePage: page }) => {
  const { main, editor, save } = await library(page);
  await page.setViewportSize({ width: 390, height: 844 });
  const create = main.getByRole('button', { name: '新增模板' });
  const name = editor.getByLabel('模板名称');
  const code = editor.getByLabel('模板编码');
  const cancel = editor.getByRole('button', { name: '取消' });
  const discard = page.getByRole('dialog', { name: '放弃未保存的修改？' });
  await create.click();
  await name.fill('核对草稿');
  await save();
  await expect(code).toBeFocused();
  await cancel.click();
  await discard.getByText('继续编辑').click();
  await expect(name).toHaveValue('核对草稿');
  await expect(code).toHaveAttribute('aria-invalid', 'true');
  await cancel.click();
  await discard.getByText('放弃修改').click();
  await expect(create).toBeFocused();
  await create.click();
  await expect(name).toHaveValue('');
  await expect(editor.locator('[aria-invalid="true"]')).toHaveCount(0);
  await save();
  await expect(editor.locator('[aria-invalid="true"]')).toHaveCount(2);
  await cancel.click();
  await expect(create).toBeFocused();
  // A hidden form can replay its previous errors during the next entrance animation.
  await expect(page.getByText('请输入模板编码', { exact: true })).toHaveCount(0);
  await create.press('Enter');
  await expect(editor).toBeVisible();
  await expect(editor.locator('[aria-invalid="true"]')).toHaveCount(0);
  await expect(editor.getByLabel('模板版本')).toHaveValue('v1');
});

test('放弃编辑字段映射后清除错误，新映射使用默认值，原映射不变', async ({ consolePage: page }) => {
  const { original, save } = await library(page);
  const manage = original.getByRole('button', { name: /管理映射/ });
  const manager = page.getByRole('dialog', { name: /管理字段映射/ });
  const form = page.getByRole('dialog', { name: /新增字段映射|编辑字段映射/ });
  const name = form.getByLabel('映射名称');
  await manage.click();
  await manager.getByRole('button', { name: '编辑映射 默认映射' }).click();
  await expect(name).toHaveValue('默认映射');
  await name.clear();
  await save(form);
  await expect(name).toBeFocused();
  await expect(form.getByText('请输入映射名称')).toBeVisible();
  await form.getByRole('button', { name: '取消' }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(manage).toBeFocused();
  await expect(page.getByText('请输入映射名称', { exact: true })).toHaveCount(0);
  await manage.press('Enter');
  await expect(manager.getByRole('button', { name: '编辑映射 默认映射' })).toBeVisible();
  await manager.getByRole('button', { name: '新增映射' }).click();
  await expect(name).toHaveValue('默认字段映射');
  await expect(form.getByLabel('映射编码')).toHaveValue('default');
  await expect(form.locator('[aria-invalid="true"]')).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(manage).toBeFocused();
});
