import { expect, type Locator, type Page } from '@playwright/test';
import { PDFDocument } from 'pdf-lib';
import { demoDocumentSource } from '../mocks/documentSource';
import { openMenu } from './console';

export async function library(page: Page) {
  await openMenu(page, '/platform/document-templates');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const original = rows.filter({ hasText: 'SERVICE_DOC' });
  const editor = page.getByRole('dialog', { name: /新增文档模板|编辑文档模板/ });
  const upload = editor.locator('input[type=file]');
  const confirm = page.locator('.ant-popconfirm:visible');
  const revisions = page.getByRole('dialog', { name: /文档模板版本/ });
  async function save(scope: Locator = editor) {
    await scope.getByRole('button', { name: '确定', exact: true }).click();
  }
  async function create(code = 'NDA', name = '保密协议') {
    await main.getByText('新增模板', { exact: true }).click();
    await editor.getByLabel('模板编码').fill(code);
    await editor.getByLabel('模板名称').fill(name);
    await expect(editor.getByLabel('模板版本')).toHaveValue('v1');
  }
  async function publish(row: Locator) {
    await row.getByText('版本与发布').click();
    await revisions.getByRole('button', { name: '发布', exact: true }).click();
    const publication = page.getByRole('dialog', { name: '确认发布' });
    await publication.locator('#metadata-publication-reason').fill('复核文档和映射');
    await publication.getByRole('button', { name: '确认发布' }).click();
    await expect(publication).toBeHidden();
    await expect(revisions.getByRole('button', { name: '发布', exact: true })).toBeDisabled();
    await revisions.getByRole('button', { name: '关闭', exact: true }).click();
    await expect(row).not.toContainText('有待发布修改');
  }
  async function rejectPublication(reasonText: string) {
    await original.getByText('版本与发布').click();
    await revisions.getByRole('button', { name: '发布', exact: true }).click();
    const publication = page.getByRole('dialog', { name: '确认发布' });
    const reason = publication.getByLabel('操作原因');
    await reason.fill('核对文档');
    await publication.getByRole('button', { name: '确认发布' }).click();
    await expect(publication).toContainText(reasonText);
    await expect(reason).toHaveValue('核对文档');
    await publication.getByText('取消', { exact: true }).click();
    const discard = page.getByRole('dialog').filter({ hasText: '放弃未提交的操作原因' });
    await discard.getByText('继续编辑', { exact: true }).click();
    await expect(reason).toHaveValue('核对文档');
    await publication.getByText('取消', { exact: true }).click();
    await discard.getByText('放弃', { exact: true }).click();
    await expect(publication).toBeHidden();
    await revisions.getByRole('button', { name: '关闭', exact: true }).click();
    await expect(original).toContainText('有待发布修改');
  }
  async function replace(row: Locator, file: { name: string; mimeType: string; buffer: Buffer }) {
    const selection = page.waitForEvent('filechooser');
    await row.getByText('替换文件', { exact: true }).click();
    await (await selection).setFiles(file);
  }
  await expect(original).toBeVisible();
  return {
    main,
    rows,
    original,
    editor,
    upload,
    confirm,
    revisions,
    create,
    save,
    publish,
    rejectPublication,
    replace
  };
}

export async function docxFile() {
  const file = demoDocumentSource();
  return { name: '保密协议.docx', mimeType: file.type, buffer: Buffer.from(await file.arrayBuffer()) };
}

export async function pdfFile() {
  const document = await PDFDocument.create();
  const page = document.addPage([490, 620]);
  page.drawText('Agreement', { x: 40, y: 575, size: 18 });
  document.getForm().createTextField('customerName').addToPage(page, { x: 40, y: 500, width: 300, height: 32 });
  return { name: '签约单位.pdf', mimeType: 'application/pdf', buffer: Buffer.from(await document.save()) };
}
