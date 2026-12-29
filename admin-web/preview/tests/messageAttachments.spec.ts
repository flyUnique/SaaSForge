import { expect, type FileChooser, type Locator, type Page } from '@playwright/test';
import { test, openMenu, choose, switchTenant } from './console';
import { image } from './messageImage';

// Playwright's DOM snapshot script is blocked by the script-free HTML preview frame.
// Keep screenshot traces and assert the frame's restrictions directly.
test.use({ trace: { mode: 'retain-on-failure', snapshots: false, screenshots: true } });

async function chooseMessageFile(trigger: Locator, files: Parameters<FileChooser['setFiles']>[0], key?: 'Enter') {
  const opening = trigger.page().waitForEvent('filechooser');
  if (key) await trigger.press(key);
  else await trigger.click();
  const chooser = await opening;
  expect(chooser.isMultiple()).toBe(false);
  await chooser.setFiles(files);
}

async function mailTemplate(page: Page, scope: 'APP' | 'TENANT' = 'TENANT') {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '消息模板' }).click();
  if (scope === 'APP') await choose(page, main.getByRole('combobox', { name: '消息元数据作用域' }), '当前应用');
  await main.getByText('新增模板', { exact: true }).click();
  const editor = page.getByRole('dialog').last();
  const button = (name: string) => editor.getByRole('button', { name, exact: true });
  const click = (name: string) => editor.getByText(name, { exact: true }).click();
  const field = (name: string) => editor.getByLabel(name);
  const combo = (name: RegExp) => editor.getByRole('combobox', { name });
  await field('模板名称').fill('对账邮件');
  await field('模板编码').fill('report-email');
  const channel = combo(/渠道/);
  await channel.press('ArrowDown');
  const options = page.locator('.ant-select-dropdown:visible');
  await options.getByTitle('邮件', { exact: true }).click();
  await options.getByTitle('站内信', { exact: true }).click();
  await channel.press('Escape');
  await choose(page, combo(/正文格式/), 'HTML');
  await field('标题模板').fill('对账结果');
  await field('正文模板').fill('<p>本月对账结果，请查收。</p>');
  const preview = editor.locator('iframe[title="邮件正文预览"]');
  await expect(preview).toHaveAttribute('sandbox', 'allow-same-origin');
  await expect(preview).toHaveAttribute('srcdoc', /本月对账结果/);
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: 'report-email' });
  const save = () => click('保存');
  const addFile = () => click('新增邮件附件');
  const addImage = () => click('新增签名图片');
  const upload = async (n: number) => {
    await field('上传附件文件选择')
      .nth(n - 1)
      .setInputFiles({ name: 'report.txt', mimeType: 'text/plain', buffer: Buffer.from('monthly-report') });
  };
  const setSignature = async () => {
    await choose(page, combo(/签名模式/), '模板自定义签名');
    await field('自定义签名模板').fill('<p>财务部</p>');
  };
  const attach = (n: number, key: string) => field('邮件附件 ' + n + ' ' + key).and(editor.locator('input'));
  return { editor, button, click, field, combo, row, save, addFile, addImage, upload, setSignature, attach };
}

test('邮件附件和签名图片从可见按钮选文件，增删后焦点留在当前组，保存后能重开', async ({ consolePage: page }) => {
  const { editor, button, field, row, save, addFile, setSignature, addImage, attach } = await mailTemplate(page);
  await page.setViewportSize({ width: 390, height: 820 });
  const source = (i: number) => editor.getByRole('combobox', { name: '邮件附件 ' + i + ' 来源' });
  const logo = button('上传签名图片');
  const file = button('上传附件');
  await addFile();
  await expect(source(1)).toBeFocused();
  const report = { name: 'report.txt', mimeType: 'text/plain', buffer: Buffer.from('monthly-report') };
  await chooseMessageFile(file, []);
  await expect(editor.getByText('保存后上传')).toHaveCount(0);
  await chooseMessageFile(file, report, 'Enter');
  await expect(editor.getByText('保存后上传')).toHaveCount(1);
  await addFile();
  await expect(source(2)).toBeFocused();
  await button('删除邮件附件 2').press('Enter');
  await expect(source(1)).toBeFocused();
  await expect(editor.getByText('保存后上传')).toHaveCount(1);
  await button('删除邮件附件 1').click();
  await expect(editor.getByRole('button', { name: /新增邮件附件/ })).toBeFocused();
  await addFile();
  await chooseMessageFile(file, report);
  await setSignature();
  await addImage();
  await expect(logo).toBeFocused();
  await button('插入签名图片 1 到自定义签名').click();
  await expect(field('签名图片 1 文件编码')).toBeFocused();
  await expect(editor).toContainText('请选择签名图片或输入文件编码');
  await addImage();
  await expect(logo.nth(1)).toBeFocused();
  await chooseMessageFile(logo.nth(1), image, 'Enter');
  await button('删除签名图片 1').click();
  await expect(logo).toBeFocused();
  await expect(field('签名图片 1 CID')).toHaveValue('logo');
  await button('删除签名图片 1').click();
  await expect(editor.getByRole('button', { name: /新增签名图片/ })).toBeFocused();
  await addImage();
  await chooseMessageFile(logo, image);
  await button('插入签名图片 1 到自定义签名').click();
  await expect(field('自定义签名模板')).toHaveValue(/cid:logo/);
  await expect(editor.getByText('保存后上传')).toHaveCount(2);
  await save();
  await expect(editor).toBeHidden();
  await page.setViewportSize({ width: 1320, height: 900 });
  await row.getByText('编辑', { exact: true }).click();
  await expect(attach(1, '文件编码')).toHaveValue(/^demo-/);
  await expect(field('签名图片 1 文件编码')).toHaveValue(/^demo-/);
  await expect(field('自定义签名模板')).toHaveValue(/cid:logo/);
  await expect(editor.getByText('保存后上传')).toHaveCount(0);
});

test('同一封邮件先上传固定附件再绑定上下文文件，保存后两个附件均保留并能删除其中一个', async ({
  consolePage: page
}) => {
  const { editor, button, row, save, addFile, upload, attach } = await mailTemplate(page);
  await addFile();
  await upload(1);
  await expect(editor.getByText('保存后上传')).toBeVisible();
  await attach(1, '显示文件名').fill('当月汇总.txt');
  await addFile();
  await choose(page, editor.getByRole('combobox', { name: /邮件附件 2 来源/ }), '上下文文件变量');
  await save();
  await expect(attach(2, '文件变量名')).toBeFocused();
  for (const [key, v] of [
    ['文件变量名', 'reportFile'],
    ['业务角色', 'document_report'],
    ['业务类型字段', 'bizType'],
    ['业务 ID 字段', 'bizId'],
    ['显示文件名', '明细.txt']
  ])
    await attach(2, key).fill(v);
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('编辑', { exact: true }).click();
  await expect(attach(1, '文件编码')).toHaveValue(/^demo-/);
  await expect(attach(1, '显示文件名')).toHaveValue('当月汇总.txt');
  await expect(attach(2, '文件变量名')).toHaveValue('reportFile');
  await expect(attach(2, '业务角色')).toHaveValue('document_report');
  await expect(attach(2, '显示文件名')).toHaveValue('明细.txt');
  await button('删除邮件附件 1').click();
  await expect(attach(1, '文件变量名')).toHaveValue('reportFile');
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('编辑', { exact: true }).click();
  await expect(attach(1, '业务 ID 字段')).toHaveValue('bizId');
  await expect(attach(2, '显示文件名')).toHaveCount(0);
});

test('附件切换来源仅预览当前配置，切回仍保留文件，保存只提交上下文绑定', async ({ consolePage: page }) => {
  const { editor, row, save, addFile, attach, button } = await mailTemplate(page);
  const preview = editor.getByRole('region', { name: '邮件预览' });
  const source = editor.getByRole('combobox', { name: '邮件附件 1 来源' });
  const summary = preview.getByRole('listitem');
  await addFile();
  await chooseMessageFile(button('上传附件'), {
    name: 'report.txt',
    mimeType: 'text/plain',
    buffer: Buffer.from('monthly-report')
  });
  await expect(summary).toHaveText('report.txt · text/plain');
  await choose(page, source, '上下文文件变量');
  await expect(summary).toHaveText('附件 1');
  const bindContext = async () => {
    for (const [key, value] of [
      ['文件变量名', 'monthlyPdf'],
      ['业务角色', 'document_report'],
      ['业务类型字段', 'bizType'],
      ['业务 ID 字段', 'bizId']
    ]) {
      await attach(1, key).fill(value);
      await attach(1, key).press('Tab');
    }
    await expect(summary).toHaveText('monthlyPdf');
  };
  await bindContext();
  await attach(1, '显示文件名').fill('月报.pdf');
  await expect(summary).toHaveText('月报.pdf');
  await choose(page, source, '固定文件编码');
  await expect(summary).toHaveText('月报.pdf · text/plain');
  await expect(editor.getByText('保存后上传')).toBeVisible();
  await attach(1, '显示文件名').clear();
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('编辑', { exact: true }).click();
  const code = await attach(1, '文件编码').inputValue();
  expect(code).toMatch(/^demo-/);
  await choose(page, source, '上下文文件变量');
  await attach(1, '显示文件名').clear();
  await expect(summary).toHaveText('附件 1');
  await bindContext();
  await choose(page, source, '固定文件编码');
  await expect(attach(1, '文件编码')).toHaveValue(code);
  await choose(page, source, '上下文文件变量');
  await expect(attach(1, '文件变量名')).toHaveValue('monthlyPdf');
  await expect(summary).toHaveText('monthlyPdf');
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('编辑', { exact: true }).click();
  await expect(attach(1, '文件变量名')).toHaveValue('monthlyPdf');
  await expect(summary).toHaveText('monthlyPdf');
  await choose(page, source, '固定文件编码');
  await expect(attach(1, '文件编码')).toHaveValue('');
  await expect(summary).toHaveText('附件 1');
});

test('邮件改为纯文本时预览不列出隐藏的签名图片，切回 HTML 仍可继续编辑', async ({ consolePage: page }) => {
  const { editor, button, combo, addImage, setSignature, save, row, field } = await mailTemplate(page);
  const preview = editor.getByRole('region', { name: '邮件预览' });
  await setSignature();
  await addImage();
  await chooseMessageFile(button('上传签名图片'), image);
  await expect(preview).toContainText('logo.png · cid:logo');
  await choose(page, combo(/正文格式/), '纯文本');
  await expect(button('上传签名图片')).toBeHidden();
  await expect(preview).not.toContainText('cid:logo');
  await choose(page, combo(/正文格式/), 'HTML');
  await expect(preview).toContainText('logo.png · cid:logo');
  await choose(page, combo(/正文格式/), '纯文本');
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('编辑', { exact: true }).click();
  await choose(page, combo(/正文格式/), 'HTML');
  await expect(field('签名图片 1 文件编码')).toHaveCount(0);
  await expect(preview).not.toContainText('cid:logo');
});

test('固定和上下文附件合计到达十个时禁止继续新增，删行后恢复入口和焦点', async ({ consolePage: page }) => {
  const { editor, addFile, button, attach } = await mailTemplate(page);
  const add = editor.getByRole('button', { name: /新增邮件附件/ });
  await addFile();
  await choose(page, editor.getByRole('combobox', { name: '邮件附件 1 来源' }), '上下文文件变量');
  await attach(1, '文件变量名').fill('monthlyPdf');
  for (let i = 1; i < 10; i++) await add.click();
  await expect(add).toBeDisabled();
  await expect(editor).toContainText('最多 10 个');
  await expect(editor.getByRole('combobox', { name: '邮件附件 10 来源' })).toBeFocused();
  await button('删除邮件附件 2').click();
  await expect(editor.getByRole('combobox', { name: '邮件附件 2 来源' })).toBeFocused();
  await expect(add).toBeEnabled();
  await add.press('Enter');
  await expect(add).toBeDisabled();
  await expect(attach(1, '文件变量名')).toHaveValue('monthlyPdf');
});

test('邮件模板空附件阻止保存，上传后更改编码不沿用旧文件，发布详情可以另建下一版', async ({ consolePage: page }) => {
  const { editor, button, field, click, row, save, addFile, upload, attach } = await mailTemplate(page);
  await addFile();
  await save();
  await expect(attach(1, '文件编码')).toBeFocused();
  await upload(1);
  await expect(editor.getByText('保存后上传')).toBeVisible();
  await attach(1, '文件编码').fill('other-attachment');
  await expect(editor.getByText('保存后上传')).toHaveCount(0);
  await attach(1, '文件编码').clear();
  await upload(1);
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('编辑', { exact: true }).click();
  const source = await attach(1, '文件编码').inputValue();
  await expect(attach(1, '文件编码')).toHaveValue(/^demo-/);
  await button('选择已有附件').click();
  await button('选择 report.txt').click();
  await expect(attach(1, '文件编码')).toHaveValue(source);
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('发布', { exact: true }).click();
  await expect(row).toContainText('已发布');
  await row.getByText('详情', { exact: true }).click();
  await expect(attach(1, '文件编码')).toBeDisabled();
  await expect(button('删除邮件附件 1')).toBeDisabled();
  await click('基于此版本新建下一版');
  await expect(editor.getByRole('spinbutton', { name: '版本号' })).toHaveValue('2');
  await expect(attach(1, '文件编码')).toHaveValue(source);
  await field('标题模板').fill('升级后的对账结果');
  await save();
  await expect(editor).toBeHidden();
  await expect(row).toContainText('v2');
  await expect(row).toContainText('草稿');
});

test('模板自定义签名连续添加两张图片，移除未选的一行并插入到签名，保存时仍保留图片与附件', async ({
  consolePage: page
}) => {
  const { editor, button, field, row, save, addFile, upload, setSignature, addImage, attach } =
    await mailTemplate(page);
  await setSignature();
  await addImage();
  await addImage();
  await field('上传签名图片文件选择').last().setInputFiles(image);
  await expect(field('签名图片 2 CID')).toHaveValue('logo');
  await button('删除签名图片 1').click();
  await button('插入签名图片 1 到自定义签名').click();
  const signature = editor.frameLocator('iframe[title="邮件签名预览"]');
  const logo = signature.locator('img');
  await expect(logo).toHaveAttribute('src', /^blob:/);
  await expect(logo).toHaveJSProperty('naturalWidth', 1);
  await expect(field('自定义签名模板')).toHaveValue(/cid:logo/);
  await addFile();
  await upload(1);
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('编辑', { exact: true }).click();
  await expect(field('签名图片 1 文件编码')).toHaveValue(/^demo-/);
  await expect(attach(1, '文件编码')).toHaveValue(/^demo-/);
  await expect(field('自定义签名模板')).toHaveValue(/cid:logo/);
  await expect(field('签名图片 1 文件编码')).not.toHaveValue(await attach(1, '文件编码').inputValue());
  await expect(logo).toHaveAttribute('src', /^blob:/);
  await expect(logo).toHaveJSProperty('naturalWidth', 1);
  await expect(field('自定义签名模板')).not.toHaveValue(/blob:/);
  await button('删除签名图片 1').click();
  await expect(logo).toHaveCount(0);
  await expect(signature.locator('body')).toContainText('logo.png');
});

test('附件上传失败时不提前报成功，保留表单改选文件后仍保存到同一份草稿', async ({ consolePage: page }) => {
  const { editor, field, row, save, addFile, upload, attach } = await mailTemplate(page);
  await addFile();
  await attach(1, '显示文件名').fill('当月数据.txt');
  await field('上传附件文件选择').setInputFiles({ name: 'blank.txt', mimeType: 'text/plain', buffer: Buffer.alloc(0) });
  await save();
  await expect(editor.getByText(/草稿已创建，附件尚未保存/)).toBeVisible();
  await expect(page.getByText('消息模板已新增')).toHaveCount(0);
  await expect(field('模板编码')).toBeDisabled();
  await expect(editor.getByRole('spinbutton', { name: '版本号' })).toBeDisabled();
  await expect(attach(1, '显示文件名')).toHaveValue('当月数据.txt');
  await expect(field('标题模板')).toHaveValue('对账结果');
  await expect(row).toContainText('草稿');
  await field('标题模板').fill('已核对的结果');
  await upload(1);
  await save();
  await expect(editor).toBeHidden();
  await expect(row).toHaveCount(1);
  await expect(row).toContainText('v1');
  await row.getByText('编辑', { exact: true }).click();
  await expect(field('标题模板')).toHaveValue('已核对的结果');
  await expect(attach(1, '显示文件名')).toHaveValue('当月数据.txt');
  await expect(attach(1, '文件编码')).toHaveValue(/^demo-/);
});

test('上传中断后继续编辑保留文件，放弃后重新新增不继承上次草稿或文件', async ({ consolePage: page }) => {
  const { editor, field, row, save, addFile, button } = await mailTemplate(page);
  await field('模板编码').clear();
  await addFile();
  await field('上传附件文件选择').setInputFiles({ name: 'empty.txt', mimeType: 'text/plain', buffer: Buffer.alloc(0) });
  await save();
  await expect(editor.getByText(/草稿已创建，附件尚未保存/)).toBeVisible();
  const code = await field('模板编码').inputValue();
  expect(code.length).toBeGreaterThan(0);
  await button('取消').click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(editor.getByText('保存后上传')).toBeVisible();
  await button('取消').click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(editor).toBeHidden();
  const main = page.locator('main');
  const draft = main.locator('tr[data-row-key]:visible').filter({ hasText: code });
  await expect(draft).toContainText('草稿');
  await main.getByText('新增模板', { exact: true }).click();
  await expect(field('模板编码')).toBeEnabled();
  await expect(field('模板编码')).toHaveValue('');
  await expect(field('模板名称')).toHaveValue('');
  await field('模板名称').fill('全新模板');
  await field('模板编码').fill('report-email');
  await field('正文模板').fill('新模板的内容');
  await save();
  await expect(editor).toBeHidden();
  await expect(draft).toContainText('对账邮件');
  await expect(row).toContainText('全新模板');
});

test('邮件服务端预览解析签名和附件，缺失的上下文文件按必填开关跳过或阻止发送', async ({ consolePage: page }) => {
  const { editor, button, field, row, save, addFile, upload, setSignature, addImage, attach } =
    await mailTemplate(page);
  await setSignature();
  await addImage();
  await field('上传签名图片文件选择').setInputFiles(image);
  await button('插入签名图片 1 到自定义签名').click();
  await addFile();
  await upload(1);
  await attach(1, '显示文件名').fill('对账单.txt');
  await addFile();
  await choose(page, editor.getByRole('combobox', { name: /邮件附件 2 来源/ }), '上下文文件变量');
  for (const [key, value] of [
    ['文件变量名', 'reportFile'],
    ['业务角色', 'document_report'],
    ['业务类型字段', 'bizType'],
    ['业务 ID 字段', 'bizId'],
    ['显示文件名', '明细.txt']
  ])
    await attach(2, key).fill(value);
  const required = editor.getByRole('checkbox', { name: /必填/ }).last();
  await expect(required).toBeChecked();
  await required.uncheck();
  const runPreview = async () => {
    await save();
    await expect(editor).toBeHidden();
    await row.getByText('预览/试发').click();
    await editor.getByText('服务端预览').click();
  };
  await runPreview();
  await expect(editor).toContainText('对账单.txt · text/plain · 已解析');
  await expect(editor).toContainText('明细.txt · 已跳过 · 错误=EMAIL_ATTACHMENT_CONTEXT_MISSING');
  await expect(editor).toContainText('logo.png · cid:logo');
  await expect(editor.frameLocator('iframe[title="邮件正文预览"]').locator('body')).toContainText('财务部');
  await page.keyboard.press('Escape');
  await expect(editor).toBeHidden();
  await row.getByText('编辑', { exact: true }).click();
  await expect(required).not.toBeChecked();
  await required.check();
  await runPreview();
  await expect(editor).toContainText('请补齐必填附件的文件变量和业务引用后重试。');
  await expect(editor.locator('iframe[title="邮件正文预览"]')).toHaveCount(0);
});

test('模板按邮件设置读取签名，HTML 为空时不能套用文本签名，补齐后 Markdown 和账号变量一起渲染', async ({
  consolePage: page
}) => {
  const { editor, combo, row, save, field } = await mailTemplate(page);
  const main = page.locator('main');
  const preview = async () => {
    await row.getByText('预览/试发').click();
    await editor.getByText('服务端预览').click();
  };
  await choose(page, combo(/签名模式/), '使用邮箱账号默认签名');
  await save();
  await expect(editor).toBeHidden();
  await preview();
  await expect(editor).toContainText('请启用邮箱账号并在邮件设置中补齐当前正文格式的默认签名。');
  await page.keyboard.press('Escape');
  await expect(editor).toBeHidden();
  await main.getByRole('tab', { name: '邮件设置' }).click();
  await expect(main.getByLabel('文本签名模板')).toHaveValue('消息中心');
  await main.getByLabel('HTML 签名模板').fill('<p>{{senderName}} · {{senderAddress}} · {{providerCode}}</p>');
  await main.getByText('新增签名图片', { exact: true }).click();
  await main.getByLabel('上传签名图片文件选择').setInputFiles(image);
  await expect(main.getByLabel('签名图片 1 文件编码')).toHaveValue(/^demo-/);
  await main.getByRole('button', { name: '插入签名图片 1 到 HTML 签名', exact: true }).click();
  await main.getByRole('button', { name: '保存邮件设置' }).click();
  await expect(page.getByText('邮件设置已保存')).toBeVisible();
  await main.getByRole('tab', { name: '消息模板' }).click();
  await row.getByText('编辑', { exact: true }).click();
  await choose(page, combo(/正文格式/), 'Markdown');
  await field('正文模板').fill('## 对账完成\n\n**本月对账结果**，请查收。');
  await save();
  await expect(editor).toBeHidden();
  await preview();
  await expect(editor).toContainText('logo.png · cid:logo');
  const frame = editor.frameLocator('iframe[title="邮件正文预览"]');
  await expect(frame.locator('h2')).toHaveText('对账完成');
  await expect(frame.locator('strong')).toHaveText('本月对账结果');
  await expect(frame.locator('body')).toContainText('消息中心 · preview@example.invalid · SMTP');
});

test('签名图片编码不能冒用为附件，改为可选会在预览保留跳过原因', async ({ consolePage: page }) => {
  const { editor, field, button, addImage, setSignature, row, addFile, save, attach } = await mailTemplate(page);
  await setSignature();
  await addImage();
  await field('上传签名图片文件选择').setInputFiles(image);
  await button('插入签名图片 1 到自定义签名').click();
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('编辑', { exact: true }).click();
  const code = field('签名图片 1 文件编码');
  await expect(code).toHaveValue(/^demo-/);
  await addFile();
  await attach(1, '文件编码').fill(await code.inputValue());
  await attach(1, '显示文件名').fill('对账单.png');
  const preview = async () => {
    await save();
    await expect(editor).toBeHidden();
    await row.getByText('预览/试发').click();
    await editor.getByText('服务端预览').click();
  };
  await preview();
  await expect(editor).toContainText('无法解析必填邮件附件');
  await page.keyboard.press('Escape');
  await expect(editor).toBeHidden();
  await row.getByText('编辑', { exact: true }).click();
  await editor.getByRole('checkbox', { name: /必填/ }).last().uncheck();
  await preview();
  await expect(editor).toContainText('对账单.png · 已跳过 · 错误=EMAIL_ATTACHMENT_FORBIDDEN');
  await expect(editor).toContainText('logo.png · cid:logo');
});

test('同一应用的固定附件和签名图片可跨租户预览，租户模板列表不混入应用模板', async ({ consolePage: page }) => {
  const { editor, field, button, addImage, setSignature, row, addFile, save, upload } = await mailTemplate(page, 'APP');
  await setSignature();
  await addImage();
  await field('上传签名图片文件选择').setInputFiles(image);
  await button('插入签名图片 1 到自定义签名').click();
  await addFile();
  await upload(1);
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('发布', { exact: true }).click();
  await expect(row).toContainText('已发布');
  await switchTenant(page, '研发租户');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '消息模板' }).click();
  await expect(main.locator('tr[data-row-key]:visible')).toHaveCount(20);
  const search = main.getByRole('textbox', { name: '模板编码 / 名称' });
  await search.fill('report-email');
  await search.press('Enter');
  await expect(main.locator('tr[data-row-key]:visible')).toHaveCount(0);
  await choose(page, main.getByRole('combobox', { name: '消息元数据作用域' }), '当前应用');
  await row.getByText('预览/试发').click();
  await editor.getByText('服务端预览').click();
  await expect(editor).toContainText('report.txt · text/plain · 已解析');
  await expect(editor).toContainText('logo.png · cid:logo');
  await page.keyboard.press('Escape');
  await expect(editor).toBeHidden();
  await expect(row.getByRole('button', { name: '预览/试发' })).toBeFocused();
});

test('上下文附件自动补齐预览变量，错误业务引用阻止预览，纠正后保留输入并解析文件', async ({ consolePage: page }) => {
  const { editor, row, save, addFile, upload, attach } = await mailTemplate(page);
  await addFile();
  await upload(1);
  await addFile();
  await choose(page, editor.getByRole('combobox', { name: /邮件附件 2 来源/ }), '上下文文件变量');
  for (const [key, value] of [
    ['文件变量名', 'reportFile'],
    ['业务角色', 'email_attachment'],
    ['业务类型字段', 'bizType'],
    ['业务 ID 字段', 'bizId'],
    ['显示文件名', '回执.txt']
  ])
    await attach(2, key).fill(value);
  await save();
  await expect(editor).toBeHidden();
  const id = await row.getAttribute('data-row-key');
  expect(id).toMatch(/^\d+$/);
  await row.getByText('编辑', { exact: true }).click();
  const code = await attach(1, '文件编码').inputValue();
  await page.keyboard.press('Escape');
  await expect(editor).toBeHidden();
  await row.getByText('预览/试发').click();
  const preview = () => editor.getByText('服务端预览').click();
  const input = (name: string) => editor.getByRole('textbox', { name: new RegExp(name + ' · STRING') });
  await expect(input('reportFile')).toBeVisible();
  await preview();
  await expect(editor).toContainText('请填写变量 reportFile');
  await input('reportFile').fill(code);
  await input('bizType').fill('message_template');
  await input('bizId').fill('9900');
  await preview();
  await expect(editor).toContainText('无法解析必填邮件附件');
  await expect(input('reportFile')).toHaveValue(code);
  await input('bizId').fill(id!);
  await preview();
  await expect(editor).toContainText('回执.txt · text/plain · 已解析');
  await expect(editor).not.toContainText('无法解析必填邮件附件');
  await input('bizId').fill('9900');
  await expect(editor).not.toContainText('回执.txt · text/plain · 已解析');
});

test('显示文件名中的控制字符阻止上传和保存，修正后预览、重开与发布保留合法名称', async ({ consolePage: page }) => {
  const { editor, row, addFile, upload, attach, save } = await mailTemplate(page);
  await addFile();
  await upload(1);
  const name = attach(1, '显示文件名');
  await name.fill('对账\u007f单.txt');
  await save();
  await expect(name).toBeFocused();
  await expect(name).toHaveAttribute('aria-invalid', 'true');
  await expect(editor.getByText('显示文件名不能包含控制字符')).toBeVisible();
  await expect(editor.getByText('保存后上传')).toBeVisible();
  await name.fill('结算 · 账单.txt');
  await expect(editor.getByText('显示文件名不能包含控制字符')).toHaveCount(0);
  await expect(editor.getByRole('region', { name: '邮件预览' })).toContainText('结算 · 账单.txt');
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('编辑', { exact: true }).click();
  await expect(name).toHaveValue('结算 · 账单.txt');
  await expect(attach(1, '文件编码')).toHaveValue(/^demo-/);
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('发布', { exact: true }).click();
  await expect(row).toContainText('已发布');
  await row.getByText('详情', { exact: true }).click();
  await expect(name).toHaveValue('结算 · 账单.txt');
  await expect(name).toBeDisabled();
});

test('原文件名含控制字符时可以改用显示名，不影响切换上下文来源', async ({ consolePage: page }) => {
  const { editor, addFile, attach, field, save, row } = await mailTemplate(page);
  await addFile();
  await field('上传附件文件选择').setInputFiles({
    name: 'monthly\u007f-report.txt',
    mimeType: 'text/plain',
    buffer: Buffer.from('report')
  });
  const name = attach(1, '显示文件名');
  const source = editor.getByRole('combobox', { name: '邮件附件 1 来源' });
  const issue = editor.getByText('原文件名包含控制字符，请填写显示文件名');
  await save();
  await expect(name).toBeFocused();
  await expect(issue).toBeVisible();
  await choose(page, source, '上下文文件变量');
  await expect(issue).toBeHidden();
  await choose(page, source, '固定文件编码');
  await name.fill('发布月报.txt');
  await expect(issue).toBeHidden();
  await save();
  await expect(editor).toBeHidden();
  await row.getByText('发布', { exact: true }).click();
  await expect(row).toContainText('已发布');
  await row.getByText('详情', { exact: true }).click();
  await expect(name).toHaveValue('发布月报.txt');
});
