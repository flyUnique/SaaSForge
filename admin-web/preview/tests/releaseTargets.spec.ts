import { expect, type Locator, type Page } from '@playwright/test';
import { choose, test } from './console';
import { holdRead, interrupt } from './mockTransport';
import { releases } from './releaseFixture';

async function closeDraft(page: Page, form: Locator) {
  await form.getByRole('button', { name: '取消' }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(form).toBeHidden();
}

async function register(page: Page) {
  const form = page.getByRole('dialog', { name: '登记目标环境' });
  await form.getByLabel('目标代码').fill('verification');
  await form.getByLabel('目标环境 ID').fill('qa');
  await form.getByLabel('目标服务地址').fill('https://qa.example.invalid');
  await choose(page, form.getByRole('combobox', { name: '目标 App API Key' }), '验收环境 API Key · API_KEY');
  await interrupt(page, /\/metadata-releases\/targets$/, 'response');
  await form.getByText('验证并登记').click();
  await expect(form).toContainText('暂时无法确认保存结果');
  await expect(form.getByLabel('目标代码')).toHaveValue('verification');
  await closeDraft(page, form);
}

test('目标已经登记但回执丢失，关闭表单后列表能查到新目标', async ({ consolePage: page }) => {
  const { main } = await releases(page);
  const open = main.getByRole('button', { name: '登记目标环境' });
  await open.click();
  await register(page);
  await expect(main.getByRole('row').filter({ hasText: 'verification' })).toContainText('验收环境 API Key · v1');
  await expect(open).toBeFocused();
});

test('向导登记完成但回执丢失，关闭弹窗可在选择器中核对，再关闭向导后列表能查到', async ({ consolePage: page }) => {
  const { main, dialog } = await releases(page);
  await main.getByRole('button', { name: '创建跨环境发布' }).click();
  await choose(page, dialog.getByRole('combobox', { name: '资源', exact: true }), '风险周报 (risk-weekly)');
  await choose(page, dialog.getByRole('combobox', { name: '已发布版本' }), '修订 1 · 2');
  await dialog.getByText('生成发布包并检查依赖').click();
  await dialog.getByRole('button', { name: '登记目标环境' }).click();
  await register(page);
  await expect(dialog.getByRole('button', { name: '登记目标环境' })).toBeFocused();
  await choose(page, dialog.getByRole('combobox', { name: '已登记目标' }), 'verification · demo');
  await dialog.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(main.getByRole('row').filter({ hasText: 'verification' })).toContainText('验收环境 API Key · v1');
});

async function replaceCredential(page: Page, phase: 'send' | 'response') {
  const { main, dialog } = await releases(page);
  const row = main.getByRole('row').filter({ hasText: 'testing.example.invalid' });
  const change = row.getByRole('button', { name: '替换 API Key' });
  await change.click();
  const pick = dialog.getByRole('combobox', { name: '新 App API Key' });
  await choose(page, pick, '验收环境 API Key · API_KEY');
  await interrupt(page, /\/metadata-releases\/targets\/1\/credential$/, phase, 'PUT');
  await dialog.getByText('验证并替换').click();
  await expect(dialog).toContainText('暂时无法确认保存结果');
  return { main, dialog, row, change, pick };
}

test('替换凭据的回执丢失，取消后应读回实际值并允许使用新版本继续修改', async ({ consolePage: page }) => {
  const { dialog, row, change, pick } = await replaceCredential(page, 'response');
  await closeDraft(page, dialog);
  await expect(row).toContainText('验收环境 API Key · v1');
  await expect(change).toBeFocused();
  await change.click();
  await choose(page, pick, '演示 API_KEY · API_KEY');
  await dialog.getByText('验证并替换').click();
  await expect(dialog).toBeHidden();
  await expect(row).toContainText('演示 API_KEY · v1');
});

test('替换请求未发出时仍使用原凭据，回查期间不可重复提交，完成后保留新的焦点', async ({ consolePage: page }) => {
  const { main, dialog, row, change } = await replaceCredential(page, 'send');
  const release = await holdRead(page, /\/metadata-releases\/targets$/);
  await closeDraft(page, dialog);
  await expect(change).toBeFocused();
  await expect(change).toBeDisabled();
  await page.keyboard.press('Enter');
  await expect(dialog).toBeHidden();
  const next = main.getByRole('button', { name: '登记目标环境' });
  await next.focus();
  await release();
  await expect(change).toBeEnabled();
  await expect(row).toContainText('演示 API_KEY · v1');
  await expect(next).toBeFocused();
});

for (const delayed of [false, true]) {
  test(
    '替换凭据后回查失败，重试恢复目标及其版本，焦点留在目标区域 · ' + (delayed ? '延迟' : '即时'),
    async ({ consolePage: page }) => {
      const { main, dialog, row, change } = await replaceCredential(page, 'response');
      await interrupt(page, /\/metadata-releases\/targets$/, 'send', 'GET');
      const release = delayed ? await holdRead(page, /\/metadata-releases\/targets$/) : undefined;
      await closeDraft(page, dialog);
      if (release) {
        await expect(change).toBeFocused();
        await release();
      }
      const retry = main.getByRole('button', { name: '重试加载目标环境' });
      await expect(retry).toBeVisible();
      await expect(retry).toBeFocused();
      await retry.press('Enter');
      await expect(row).toContainText('验收环境 API Key · v1');
      await expect(main.getByRole('region', { name: '目标环境登记' })).toBeFocused();
    }
  );
}

test('安装记录刷新失败可键盘重试，重试后回到原刷新按钮', async ({ consolePage: page }) => {
  const { history } = await releases(page);
  const refresh = history.getByRole('button', { name: '刷新', exact: true });
  await interrupt(page, /\/metadata-releases\/installations$/, 'send', 'GET');
  await refresh.press('Enter');
  const retry = history.getByRole('button', { name: '重试加载安装记录' });
  await expect(retry).toBeVisible();
  await expect(retry).toBeFocused();
  await retry.press('Enter');
  await expect(history).toContainText('已接收');
  await expect(refresh).toBeFocused();
});
