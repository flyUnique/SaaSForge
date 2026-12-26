import { expect, type Page } from '@playwright/test';
import { workbook } from '../mocks/workbook';
import { test, openMenu, choose, login, platform } from './console';
import { interrupt } from './mockTransport';

async function desk(page: Page) {
  await openMenu(page, '/platform/bi/data-exchange');
  const main = page.locator('main');
  const tab = (name: string) => main.getByRole('tab', { name, exact: true }).click();
  const jobs = main.getByRole('region', { name: '导入导出任务' });
  const rows = jobs.locator('tr[data-row-key]');
  const dialog = page.getByRole('dialog').last();
  const button = (name: string) => dialog.getByRole('button', { name, exact: true });
  const act = (name: string) => jobs.getByRole('button', { name, exact: true });
  const pick = async (use: '导出' | '导入') => {
    await act('新增' + use + '任务').click();
    await choose(
      page,
      dialog.getByRole('combobox', { name: '已发布模板' }),
      use === '导出' ? 'sales_export' : 'orders_import'
    );
  };
  await tab('导入导出任务');
  await expect(rows.first()).toBeVisible();
  return { jobs, rows, dialog, button, act, pick, tab, main };
}

test('创建导出任务响应丢失，收起核对后恢复原 CSV 和地区，重试打开同一任务', async ({ consolePage: page }) => {
  const { jobs, rows, dialog, button, act, pick } = await desk(page);
  await pick('导出');
  const format = dialog.getByRole('combobox', { name: '输出格式' });
  await choose(page, format, 'CSV');
  await button('新增参数').click();
  await dialog.getByLabel('导出参数键 1').fill('region');
  const region = dialog.getByLabel('导出参数值 1');
  await region.fill('华南');
  await interrupt(page, /\/data-exchange\/export-jobs$/, 'response');
  await button('创建交换任务').click();
  await expect(dialog).toContainText('尚未确认任务受理结果');
  await expect(region).not.toBeEditable();
  await expect(format).toBeDisabled();
  await button('收起并核对任务').click();
  await expect(dialog).toBeHidden();
  await expect(rows).toHaveCount(3);
  await expect(rows.first()).toContainText('9104');
  await expect(act('新增导入任务')).toBeDisabled();
  await act('已核对任务').click();
  await button('保留请求').click();
  await act('返回待核对请求').click();
  await expect(dialog).toContainText('CSV');
  await expect(region).toHaveValue('华南');
  await button('重试同一请求').click();
  await expect(dialog).toHaveAccessibleName('交换任务 9104');
  await expect(dialog).toContainText('已导出');
  const download = page.waitForEvent('download');
  await button('下载导出结果').click();
  expect((await download).suggestedFilename()).toMatch(/\.csv$/);
  await button('关闭任务详情').click();
  await expect(dialog).toBeHidden();
  await expect(jobs).not.toContainText('尚未确认任务受理结果');
  await expect(act('查看交换任务 9104')).toBeFocused();
  await expect(rows).toHaveCount(3);
  await jobs.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(4);
  await expect(rows.filter({ hasText: '9104' })).toHaveCount(1);
});

test('未送达的导入请求可收起，核对后清除待处理记录再正常创建', async ({ consolePage: page }) => {
  const { jobs, rows, dialog, button, act, pick } = await desk(page);
  await pick('导入');
  await interrupt(page, /\/data-exchange\/import-jobs$/, 'send');
  await button('创建交换任务').click();
  await button('收起并核对任务').click();
  await expect(dialog).toBeHidden();
  await expect(rows).toHaveCount(1);
  await expect(rows.first()).toContainText('9101');
  await act('已核对任务').click();
  await button('已核对，清除记录').click();
  await expect(dialog).toBeHidden();
  await expect(jobs).not.toContainText('尚未确认任务受理结果');
  await pick('导入');
  await button('创建交换任务').click();
  await expect(dialog).toHaveAccessibleName('交换任务 9104');
  await expect(button('选择导入源文件')).toBeEnabled();
  await button('关闭任务详情').click();
  await expect(rows).toHaveCount(2);
});

test('交换任务第二页刷新失败可按页重试，详情读取失败可重载，关闭回到原行', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  const { jobs, rows, dialog, button, act } = await desk(page);
  await expect(rows).toHaveCount(20);
  await jobs.locator('.ant-pagination-item-2').click();
  await expect(rows).toHaveCount(2);
  await interrupt(page, /\/data-exchange\/jobs$/, 'send', 'GET');
  await act('刷新任务列表').click();
  await expect(rows).toHaveCount(0);
  await act('重试加载').click();
  await expect(rows).toHaveCount(2);
  await interrupt(page, /\/data-exchange\/jobs\/9102$/, 'send', 'GET');
  await act('查看交换任务 9102').click();
  await button('重试加载').click();
  await expect(dialog).toContainText('已导出');
  await button('关闭任务详情').click();
  await expect(dialog).toBeHidden();
  await expect(act('查看交换任务 9102')).toBeFocused();
  await expect(rows).toHaveCount(2);
  await choose(page, jobs.getByRole('combobox', { name: '交换任务状态' }), '执行失败');
  await expect(rows).toHaveCount(1);
  await expect(rows.first()).toContainText('9103');
});

test('选择文件错误只提示修正，重新选择后清除，上传中断保留原文件可重试', async ({ consolePage: page }) => {
  const { act, button, dialog } = await desk(page);
  await act('查看交换任务 9101').click();
  const pick = async (name: string) => {
    const chooser = page.waitForEvent('filechooser');
    await button('选择导入源文件').click();
    await (
      await chooser
    ).setFiles({
      name,
      mimeType: 'application/octet-stream',
      buffer: Buffer.from(
        await workbook([
          {
            title: '订单',
            rows: [
              ['订单号', '数量'],
              ['A-101', 2]
            ]
          }
        ]).arrayBuffer()
      )
    });
  };
  await pick('应拒绝.csv');
  await expect(dialog).toContainText('请选择 .xlsx 工作簿');
  await expect(button('重试加载')).toHaveCount(0);
  await expect(button('上传导入源文件')).toBeDisabled();
  await pick('订单.xlsx');
  await expect(dialog).toContainText('订单.xlsx');
  await expect(dialog).not.toContainText('请选择 .xlsx 工作簿');
  await interrupt(page, /\/data-exchange\/import-jobs\/9101\/source$/, 'send');
  await button('上传导入源文件').click();
  await expect(dialog).toContainText('网络异常');
  await expect(dialog).toContainText('订单.xlsx');
  await expect(button('重试加载')).toHaveCount(0);
  await button('上传导入源文件').click();
  await expect(dialog).toContainText('源文件已上传');
  await expect(dialog).not.toContainText('网络异常');
  await expect(button('开始校验')).toBeEnabled();
});

test('下载导出结果中断后重试成功，原失败信息消失', async ({ consolePage: page }) => {
  const { act, button, dialog } = await desk(page);
  await act('查看交换任务 9102').click();
  await interrupt(page, /\/files\/[^/]+\/access-urls$/, 'send');
  await button('下载导出结果').click();
  await expect(dialog).toContainText('网络异常');
  const download = page.waitForEvent('download');
  await button('下载导出结果').click();
  expect((await download).suggestedFilename()).toMatch(/\.xlsx$/);
  await expect(dialog).not.toContainText('网络异常');
  await expect(button('重试加载')).toHaveCount(0);
});

test('移除未上传工作簿后恢复无改动状态，再次关闭不用放弃修改', async ({ consolePage: page }) => {
  const { act, button, dialog } = await desk(page);
  const open = act('查看交换任务 9101');
  await open.click();
  const file = dialog.locator('input[type=file]');
  await file.setInputFiles({
    name: '应移除.xlsx',
    mimeType: 'application/octet-stream',
    buffer: Buffer.from(await workbook([{ title: '订单', rows: [['订单号', '数量']] }]).arrayBuffer())
  });
  await expect(button('开始校验')).toBeDisabled();
  await button('关闭任务详情').click();
  await button('继续编辑').click();
  await dialog.getByTitle('删除文件', { exact: true }).click();
  await expect(button('上传导入源文件')).toBeDisabled();
  await expect(button('开始校验')).toBeEnabled();
  await button('关闭任务详情').click();
  await expect(dialog).toBeHidden();
  await expect(open).toBeFocused();
});
