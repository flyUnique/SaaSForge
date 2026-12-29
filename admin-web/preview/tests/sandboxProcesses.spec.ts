import { expect, type Page } from '@playwright/test';
import { openMenu, test } from './console';
import { holdRequest } from './mockTransport';

async function processes(page: Page) {
  await openMenu(page, '/platform/sandboxes');
  await page.locator('main tr[data-row-key]').first().getByText('查看').click();
  const panel = page.getByRole('dialog', { name: '沙箱详情' });
  const tab = (name: string) => panel.getByRole('tab', { name, exact: true });
  await tab('交互').click();
  const button = (name: string) => panel.getByRole('button', { name, exact: true });
  const field = (name: string) => panel.getByLabel(name, { exact: true });
  const process = field('进程 ID');
  const offset = field('输入字节偏移');
  const input = field('标准输入');
  const output = field('标准输出');
  const operation = panel.getByRole('button', { name: /^查看操作 \d+$/ });
  const start = async (name: string) => {
    await panel.locator('#executable').fill(name);
    await button('启动进程').click();
    await expect(button('检查进程')).toBeEnabled();
    return process.inputValue();
  };
  async function showOperation(kind: string) {
    const id = (await operation.innerText()).trim().split(/\s+/).at(-1)!;
    await operation.click();
    const table = panel.getByRole('tabpanel', { name: '操作记录' });
    await expect(table).toBeVisible();
    await expect(tab('操作记录')).toBeFocused();
    await expect(tab('操作记录')).toBeInViewport();
    await expect(table.locator('tr[data-row-key]')).toHaveCount(1);
    await expect(table).toContainText(kind);
    await expect(table).toContainText(id);
    await table.getByText('返回全部操作', { exact: true }).click();
    await expect(table.getByLabel('操作 ID')).toBeFocused();
    await expect(table.getByLabel('操作 ID')).toBeInViewport();
    await expect(table.locator('tr[data-row-key]').nth(1)).toBeVisible();
    await tab('交互').click();
    await expect(tab('命令与输出')).toHaveAttribute('aria-selected', 'true');
  }
  return { panel, tab, button, field, process, offset, input, output, operation, start, showOperation };
}

test('进程检查与终端尺寸调整可定位操作，切换 ID 清除上次操作和输出提示，非法编号禁用进程动作', async ({
  consolePage: page
}) => {
  const { panel, button, field, tab, process, input, offset, output, operation, start, showOperation } =
    await processes(page);
  const pty = panel.getByRole('switch', { name: '交互终端' });
  await pty.click();
  const first = await start('demo-terminal');
  await field('终端列数').fill('118');
  await field('终端行数').fill('41');
  await button('调整终端').click();
  await expect(button('检查进程')).toBeEnabled();
  await showOperation('PROCESS_RESIZE');
  await expect(process).toHaveValue(first);
  await button('检查进程').click();
  await expect(button('读取输出')).toBeEnabled();
  await showOperation('PROCESS_INSPECT');
  await button('读取输出').click();
  await expect(output).toContainText('demo-terminal');
  await expect(panel).toContainText('进程尚未结束');
  await input.fill('草稿');
  await offset.fill('99');
  await process.fill('invalid');
  await expect(output).toContainText('暂无输出');
  await expect(panel).not.toContainText('进程尚未结束');
  await expect(operation).toHaveCount(0);
  await expect(input).toHaveValue('');
  await expect(offset).toHaveValue('0');
  for (const id of ['invalid', '0', '9223372036854775808']) {
    await process.fill(id);
    await expect(process).toHaveAttribute('aria-invalid', 'true');
    for (const command of ['检查进程', '读取输出', '关闭输入', '中断进程', '终止进程', '调整终端', '发送输入'])
      await expect(button(command)).toBeDisabled();
  }
  await process.fill(first);
  await expect(button('检查进程')).toBeEnabled();
  await expect(process).not.toHaveAttribute('aria-invalid', 'true');
  await button('关闭输入').click();
  await expect(button('读取输出')).toBeEnabled();
  await button('读取输出').click();
  await expect(panel).toContainText('输出已结束');
  await tab('进程').click();
  await expect(panel.getByRole('tabpanel', { name: '进程' })).toContainText('已退出');
});

test('进程输入按 UTF-8 字节推进，超限或偏移无效时保留草稿，分段读取不截断中文且不重复', async ({
  consolePage: page
}) => {
  const { panel, button, input, offset, output, start } = await processes(page);
  await start('preview');
  const send = button('发送输入');
  const read = button('读取输出');
  const long = '字'.repeat(21845);
  await input.fill(long + '字');
  await expect(send).toBeDisabled();
  await expect(panel).toContainText('标准输入不能超过 65536 字节');
  await input.fill(long);
  await offset.fill('9223372036854775808');
  await expect(send).toBeDisabled();
  await expect(offset).toHaveAttribute('aria-invalid', 'true');
  await expect(input).toHaveValue(long);
  await offset.fill('0');
  await send.click();
  await expect(offset).toHaveValue('65535');
  await expect(input).toHaveValue('');
  await input.fill('再见');
  await send.click();
  await expect(offset).toHaveValue('65541');
  await read.click();
  await expect(output).toContainText('模拟进程已启动 · preview');
  const first = await output.innerText();
  expect(first).not.toContain('再见');
  expect(first).not.toContain('�');
  await read.click();
  await expect(output).toContainText('再见');
  const content = await output.innerText();
  expect(content).toBe('模拟进程已启动 · preview\n' + long + '再见');
  await read.click();
  await expect(read).toBeEnabled();
  expect(await output.innerText()).toBe(content);
});

test('达到输出上限后仍可读取保留的内容，异常的终端调整和退出后的输入可定位失败记录并保留输入', async ({
  consolePage: page
}) => {
  const { panel, button, offset, input, output, operation, start, showOperation } = await processes(page);
  await panel.locator('#outputBytes').fill('1024');
  await start('bounded');
  await panel.getByRole('switch', { name: '交互终端' }).click();
  await button('调整终端').click();
  await expect(panel).toContainText('sandbox process does not have a PTY');
  await showOperation('PROCESS_RESIZE');
  await input.fill('A'.repeat(1100));
  await button('发送输入').click();
  await expect(offset).toHaveValue('1100');
  await expect(panel.getByRole('tabpanel', { name: '命令与输出' })).not.toContainText(
    'sandbox process does not have a PTY'
  );
  const read = button('读取输出');
  await read.click();
  await expect(panel).toContainText('输出已达到上限并永久截断');
  const text = await output.innerText();
  expect(new TextEncoder().encode(text).length).toBe(1024);
  const last = await operation.innerText();
  await read.click();
  await expect(operation).not.toHaveText(last);
  await expect(read).toBeEnabled();
  expect(await output.innerText()).toBe(text);
  await button('终止进程').click();
  await expect(read).toBeEnabled();
  await input.fill('退出后保留的草稿');
  await button('发送输入').click();
  await expect(panel).toContainText('sandbox process is not running');
  await expect(input).toHaveValue('退出后保留的草稿');
  await expect(offset).toHaveValue('1100');
  await showOperation('PROCESS_INPUT');
});

test('进程限额越界保留原数值，不生成操作，纠正后按填写的限制启动', async ({ consolePage: page }) => {
  const { panel, button, process, operation } = await processes(page);
  const names = ['timeoutSeconds', 'memoryMib', 'cpuCount', 'outputBytes'];
  const fields = names.map((name) => panel.locator('#' + name));
  const invalid = ['2592001', '15', '1.5', '1048577'];
  const valid = ['2592000', '16', '2', '1024'];
  await panel.locator('#executable').fill('demo-terminal');
  for (const [i, control] of fields.entries()) await control.fill(invalid[i]);
  await button('启动进程').click();
  await expect(fields[0]).toBeFocused({ timeout: 2300 });
  for (const [i, control] of fields.entries()) {
    await expect(control).toHaveValue(invalid[i]);
    await expect(control).toHaveAttribute('aria-invalid', 'true');
  }
  await expect(process).toHaveValue('');
  await expect(operation).toHaveCount(0);
  for (const [i, control] of fields.entries()) await control.fill(valid[i]);
  await button('启动进程').click();
  await expect(operation).toBeEnabled();
  await expect(process).toHaveValue(/^\d+$/);
  for (const [i, control] of fields.entries()) await expect(control).toHaveValue(valid[i]);
});

test('终端行列可清空重填，越界和小数不覆盖已有操作，调整只作用于当前进程', async ({ consolePage: page }) => {
  const { panel, button, field, operation, start, process, showOperation } = await processes(page);
  await panel.getByRole('switch', { name: '交互终端' }).click();
  const first = await start('demo-pty');
  await expect(operation).toBeFocused();
  await expect(operation).toBeInViewport();
  const before = await operation.innerText();
  const width = field('终端列数');
  const height = field('终端行数');
  await width.fill('501');
  await height.fill('');
  await button('调整终端').click();
  await expect(width).toBeFocused({ timeout: 2300 });
  await expect(width).toHaveValue('501');
  await expect(height).toHaveValue('');
  await expect(height).toHaveAttribute('aria-invalid', 'true');
  await expect(operation).toHaveText(before);
  await width.fill('500');
  await height.fill('38.5');
  await button('调整终端').click();
  await expect(height).toBeFocused();
  await expect(height).toHaveValue('38.5');
  await expect(operation).toHaveText(before);
  await height.fill('200');
  await button('调整终端').click();
  await expect(operation).not.toHaveText(before);
  await expect(process).toHaveValue(first);
  await expect(operation).toBeFocused();
  await expect(operation).toBeInViewport();
  await showOperation('PROCESS_RESIZE');
  await expect(width).toHaveValue('500');
  await expect(height).toHaveValue('200');
});

test('终端尺寸标签和字段在手机、窄屏和桌面左对齐，按钮和错误都留在抽屉内', async ({ consolePage: page }) => {
  const { panel, button, field, start } = await processes(page);
  await panel.getByRole('switch', { name: '交互终端' }).click();
  await start('resize-layout');
  await field('终端列数').fill('501');
  await field('终端行数').fill('');
  await button('调整终端').click();
  await expect(field('终端列数')).toBeFocused();
  for (const width of [657, 390, 1366, 390]) {
    await page.setViewportSize({ width, height: 800 });
    for (const label of ['终端列数', '终端行数']) {
      await expect(field(label)).toHaveAttribute('aria-invalid', 'true');
      await expect
        .poll(
          () =>
            field(label).evaluate((input) => {
              const item = input.closest('.ant-form-item')!;
              const label = item.querySelector('label')!.getBoundingClientRect();
              const control = item.querySelector('.ant-input-number')!.getBoundingClientRect();
              return label.bottom <= control.top && Math.abs(label.left - control.left) < 4;
            }),
          { message: label + ' ' + width }
        )
        .toBe(true);
    }
    await button('调整终端').click();
    await expect(field('终端列数')).toBeFocused();
    await expect(button('调整终端')).toBeInViewport({ ratio: 1 });
    await expect(panel.getByText('请输入 1 至 200 的整数')).toBeInViewport({ ratio: 1 });
    await expect(panel.getByText('请输入 1 至 500 的整数')).toBeInViewport({ ratio: 1 });
  }
});

test('启动进程后等待期间移到其他控件，回执不抢焦点', async ({ consolePage: page }) => {
  const { panel, button, operation } = await processes(page);
  const resume = await holdRequest(page, /\/processes$/, 'POST');
  await panel.locator('#executable').fill('pause-start');
  await button('启动进程').click();
  await expect(panel.locator('#executable')).toBeDisabled();
  await button('刷新详情').focus();
  await resume();
  await expect(operation).toBeVisible();
  await expect(button('检查进程')).toBeEnabled();
  await expect(button('刷新详情')).toBeFocused();
});
