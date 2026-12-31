import { expect } from '@playwright/test';
import { choose, login, openMenu, switchTenant, test } from './console';

test('登录校验、搜索租户、返回重选、组织运行中心与退出', async ({ entryPage: page }) => {
  const submit = page.getByRole('button', { name: '登录', exact: true });
  await submit.click();
  await expect(page.locator('.ant-form-item-explain-error').first()).toBeVisible();
  await page.getByLabel('账号', { exact: true }).fill('admin');
  await page.getByLabel('密码', { exact: true }).fill('demo');
  await submit.click();
  const dialog = page.getByRole('dialog', { name: '选择本次登录租户' });
  await expect(dialog.getByRole('button', { name: '进入租户' })).toBeDisabled();
  await dialog.getByRole('combobox').fill('dev');
  await page.locator('.ant-select-item-option').filter({ hasText: '研发租户' }).click();
  await expect(dialog.getByRole('button', { name: '进入租户 · 研发租户' })).toBeEnabled();
  await dialog.getByText('返回登录').click();
  await expect(dialog).toBeHidden();
  await login(page, '协作组织');
  await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
  await page.locator('button[title="常飞"]').click();
  await expect(page.getByRole('menuitem', { name: '平台配置' })).toHaveCount(0);
  await page.getByRole('menuitem', { name: '运行中心' }).click();
  await expect(page).toHaveURL(/\/platform\/scheduled-tasks/);
  await page.getByText('退出', { exact: true }).click();
  await expect(submit).toBeVisible();
  await page.goBack();
  await expect(submit).toBeVisible();
  await expect(page.locator('#console-main')).toHaveCount(0);
});

test('切换租户隔离计划并在切回时恢复，退出后丢弃本次修改', async ({ consolePage: page }) => {
  const first = page.locator('main tr[data-row-key]').first();
  await first.getByRole('button', { name: '停用' }).click();
  await page.getByRole('button', { name: '确认停用' }).click();
  await expect(first.getByRole('button', { name: '启用' })).toBeVisible();
  await switchTenant(page, '研发租户');
  await expect(first.getByRole('button', { name: '停用' })).toBeVisible();
  await switchTenant(page, '演示租户');
  await expect(first.getByRole('button', { name: '启用' })).toBeVisible();
  await page.getByText('退出', { exact: true }).click();
  await login(page);
  await expect(page).toHaveURL(/\/platform\/scheduled-tasks/);
  await expect(first.getByRole('button', { name: '停用' })).toBeVisible();
  expect(await page.evaluate(() => Object.keys(localStorage).filter((key) => /authSession/i.test(key)))).toEqual([]);
});

test('修改密码校验不一致，取消后清空表单，提交返回当前首页', async ({ homePage: page }) => {
  const form = page.getByRole('dialog', { name: '修改密码' });
  const open = async () => {
    await page.locator('button[title="常飞"]').click();
    await page.getByRole('menuitem', { name: '修改密码' }).click();
  };
  const fill = async () => {
    await form.getByLabel('当前密码', { exact: true }).fill('demo');
    await form.getByLabel('新密码', { exact: true }).fill('preview-only');
  };
  const ok = form.getByRole('button', { name: /确\s*定/ });
  await open();
  await fill();
  await form.getByLabel('确认新密码').fill('different');
  await ok.click();
  await expect(form).toContainText('两次输入的新密码不一致');
  await expect(form.getByLabel('确认新密码')).toBeFocused();
  await form.getByRole('button', { name: /取\s*消/ }).click();
  await expect(form).toBeHidden();
  await open();
  await expect(form.getByLabel('当前密码', { exact: true })).toHaveValue('');
  await fill();
  await form.getByLabel('确认新密码').fill('preview-only');
  await ok.click();
  await expect(form).toBeHidden();
  await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
});

test('桌面折叠、键盘搜索与小屏导航抽屉跳转并关闭', async ({ consolePage: page }) => {
  await page.getByLabel('收起导航').click();
  await page.getByLabel('展开导航').click();
  await page.keyboard.press('Control+k');
  const input = page.getByRole('textbox', { name: '搜索导航' });
  await expect(input).toBeFocused();
  await input.fill('不存在的导航目标');
  await expect(page.getByRole('navigation').locator('li[role=menuitem]:visible')).toHaveCount(0);
  await input.fill('数据集');
  await input.press('Enter');
  await expect(page).toHaveURL(/\/bi\/datasets/);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole('button', { name: '打开导航' }).click();
  const drawer = page.getByRole('dialog', { name: '导航' });
  await expect(drawer).toBeVisible();
  const selected = await openMenu(page, '/platform/todos');
  await expect(drawer).toBeHidden();
  await expect(page).toHaveURL(/\/todos/);
  await page.getByRole('button', { name: '打开导航' }).click();
  await expect(selected).toHaveClass(/\bant-menu-item-selected\b/);
  await drawer.getByLabel('搜索导航').press('Escape');
  await expect(drawer).toBeHidden();
});

test('失效的外部登录回调可返回登录，无权页面可回平台可访问页面或退出', async ({ entryPage: page }) => {
  await page.goto('/preview/prototype-hub.html#/login/external/dingtalk/callback');
  await expect(page.locator('main')).toContainText('外部登录回调无效');
  await page.getByRole('button', { name: '返回登录' }).click();
  await login(page);
  await expect(page).toHaveURL(/#\/dashboard\/SALES/);
  await page.goto('/preview/prototype-hub.html#/platform/contracts/instances');
  await expect(page.locator('main')).toContainText('当前租户类型不支持访问该页面');
  await page.getByRole('button', { name: '返回可访问页面' }).click();
  await expect(page).toHaveURL(/#\/platform\/scheduled-tasks/);
  await expect(page.locator('main')).toContainText('定时任务');
  await page.goto('/preview/prototype-hub.html#/forbidden');
  await page.getByRole('button', { name: '退出登录' }).click();
  await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible();
});

test('模拟账号拒绝错误密码，修改后两个工作区共用新值，退出重置演示数据', async ({ entryPage: page }) => {
  await page.getByLabel('账号', { exact: true }).fill('admin');
  await page.getByLabel('密码', { exact: true }).fill('incorrect');
  await page.getByRole('button', { name: '登录', exact: true }).click();
  await expect(page.locator('main')).toContainText('账号或密码不正确');
  await expect(page.getByRole('dialog')).toBeHidden();
  await login(page);
  const form = page.getByRole('dialog', { name: '修改密码' });
  const open = async () => {
    await page.locator('button[title="常飞"]').click();
    await page.getByRole('menuitem', { name: '修改密码' }).click();
  };
  const submit = async (current: string, next: string) => {
    await form.getByLabel('当前密码', { exact: true }).fill(current);
    await form.getByLabel('新密码', { exact: true }).fill(next);
    await form.getByLabel('确认新密码').fill(next);
    await form.getByRole('button', { name: /确\s*定/ }).click();
  };
  await open();
  await submit('demo', 'preview-only');
  await expect(form).toBeHidden();
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '平台配置' }).click();
  await expect(page).toHaveURL(/#\/platform\/scheduled-tasks/);
  await open();
  await form.getByRole('button', { name: /确\s*定/ }).click();
  await expect(form.getByLabel('当前密码', { exact: true })).toBeFocused();
  await submit('demo', 'demo-second');
  await expect(form).toContainText('当前密码不正确');
  await expect(form.getByLabel('新密码', { exact: true })).toHaveValue('demo-second');
  await submit('preview-only', 'demo-second');
  await expect(form).toBeHidden();
  await page.getByText('退出', { exact: true }).click();
  await login(page);
  await expect(page.locator('main')).toContainText('定时任务');
});

test('钉钉登录可取消和重新确认，选择租户后回到原页面，不读写管理后台的登录尝试', async ({ entryPage: page }) => {
  await page.goto('/preview/prototype-hub.html#/platform/todos');
  const scan = page.getByRole('button', { name: '钉钉登录' });
  await expect(scan).toBeVisible();
  const key = 'saasforge.external.login-attempt';
  await page.evaluate((name) => sessionStorage.setItem(name, 'unrelated'), key);
  await scan.click();
  const confirm = page.getByRole('button', { name: '确认登录' });
  await expect(confirm).toBeVisible();
  await page.getByRole('button', { name: '取消登录' }).click();
  await expect(scan).toBeVisible();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await scan.click();
  await confirm.click();
  const dialog = page.getByRole('dialog', { name: '选择本次登录租户' });
  await choose(page, dialog.getByRole('combobox'), '演示租户');
  await dialog.getByRole('button', { name: '进入租户 · 演示租户' }).click();
  await expect(page).toHaveURL(/#\/platform\/todos$/);
  await expect(page.locator('main')).toContainText('审核租户初始化配置');
  await page.getByText('退出', { exact: true }).click();
  await expect(scan).toBeVisible();
  expect(await page.evaluate((name) => sessionStorage.getItem(name), key)).toBe('unrelated');
  expect(await page.evaluate(() => localStorage.getItem('saasforge.admin.authSession'))).toBeNull();
});

test('窄屏外部登录确认页刷新后失效，返回账号登录仍然可用', async ({ entryPage: page }) => {
  await page.setViewportSize({ width: 320, height: 680 });
  await page.getByRole('button', { name: '钉钉登录' }).click();
  await expect(page.getByRole('button', { name: '确认登录' })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);
  await page.reload();
  await expect(page.getByRole('alert')).toContainText('本次登录已失效');
  await page.getByRole('button', { name: '返回登录' }).click();
  await login(page);
  await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
});

test('业务侧栏图标保留且菜单名称与可见文案一致，员工页可用键盘进入并返回', async ({ homePage: page }) => {
  const nav = page.getByRole('navigation');
  const dashboard = nav.getByRole('menuitem', { name: /数据驾驶舱/ });
  const staff = nav.getByRole('menuitem', { name: /员工和角色/ });
  await expect(dashboard).toHaveAccessibleName('数据驾驶舱');
  await expect(staff).toHaveAccessibleName('员工和角色');
  await expect(staff.locator('svg')).toBeVisible();
  await staff.press('Enter');
  await expect(page).toHaveURL(/#\/rbac/);
  await expect(staff).toHaveClass(/\bant-menu-item-selected\b/);
  await dashboard.press('Enter');
  await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
});

test('平台侧栏分组和页面名称不含图标英文，窄屏搜索回车跳转后定位主内容', async ({ consolePage: page }) => {
  const nav = page.getByRole('navigation');
  const group = nav.getByRole('menuitem', { name: /文档与解析/ });
  await expect(group).toHaveAccessibleName('文档与解析');
  await expect(group.locator('svg').first()).toBeVisible();
  if ((await group.getAttribute('aria-expanded')) !== 'true') await group.press('Enter');
  await expect(group).toHaveAttribute('aria-expanded', 'true');
  await expect(nav.getByRole('menuitem', { name: /文件解析任务/ })).toHaveAccessibleName('文件解析任务');
  await page.setViewportSize({ width: 390, height: 844 });
  const toggle = page.getByRole('button', { name: '打开导航' });
  await toggle.click();
  const drawer = page.getByRole('dialog', { name: '导航' });
  const search = drawer.getByLabel('搜索导航');
  await search.fill('文件解析任务');
  const task = drawer.getByRole('menuitem', { name: '文件解析任务', exact: true });
  await expect(task).toBeVisible();
  await search.press('ArrowDown');
  await expect(task).toBeFocused();
  await task.press('Enter');
  await expect(drawer).toBeHidden();
  await expect(page).toHaveURL(/\/file-parsing\/requests/);
  await expect(page.locator('main')).toBeFocused();
  await toggle.click();
  await expect(task).toHaveClass(/\bant-menu-item-selected\b/);
  await search.press('Escape');
  await expect(toggle).toBeFocused();
});

test('窄屏菜单跳转后立即点击首个编辑按钮，导航遮罩不拦截且焦点保留在编辑抽屉', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  const toggle = page.getByRole('button', { name: '打开导航' });
  const navigation = page.getByRole('dialog', { name: '导航' });
  await toggle.click();
  const search = navigation.getByLabel('搜索导航');
  await search.fill('文件解析配置');
  await navigation.getByRole('menuitem', { name: '文件解析配置', exact: true }).click();
  const edit = page
    .getByRole('region', { name: '解析配置列表' })
    .getByRole('listitem')
    .filter({ hasText: '批量文档解析' })
    .getByRole('button', { name: '编辑', exact: true });
  // Playwright's locator.click would silently retry until the old mask disappears.
  const point = await edit.evaluate((button) => {
    const rect = button.getBoundingClientRect();
    const x = rect.x + rect.width / 2;
    const y = rect.y + rect.height / 2;
    return { x, y, reachable: button.contains(document.elementFromPoint(x, y)) };
  });
  expect(point.reachable).toBe(true);
  await page.mouse.click(point.x, point.y);
  const panel = page.getByRole('dialog', { name: /编辑解析配置/ });
  await expect(panel.getByLabel('最大页数')).toHaveValue('20');
  const full = panel.getByRole('button', { name: '打开完整编辑' });
  await full.focus();
  await expect(navigation).toBeHidden();
  await expect(full).toBeFocused();
  await full.press('Escape');
  await expect(panel).toBeHidden();
  await expect(edit).toBeFocused();
  await toggle.click();
  const current = navigation.getByRole('menuitem', { name: '文件解析配置', exact: true });
  await expect(current).toHaveClass(/\bant-menu-item-selected\b/);
  await current.click();
  await expect(navigation).toBeHidden();
  await expect(page.locator('main')).toBeFocused();
  await toggle.click();
  await navigation.getByLabel('搜索导航').press('Escape');
  await expect(navigation).toBeHidden();
  await expect(toggle).toBeFocused();
});

test('窄屏登录后按 Esc 或点遮罩都回到导航按钮，选择员工和角色后焦点交给业务页', async ({ entryPage: page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await login(page);
  await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
  const toggle = page.getByRole('button', { name: '打开导航' });
  const drawer = page.getByRole('dialog', { name: '导航' });
  await toggle.click();
  await drawer.getByLabel('搜索导航').press('Escape');
  await expect(drawer).toBeHidden();
  await expect(toggle).toBeFocused();
  await toggle.click();
  await page.locator('.ant-drawer-mask:visible').click({ position: { x: 360, y: 200 } });
  await expect(drawer).toBeHidden();
  await expect(toggle).toBeFocused();
  await toggle.click();
  await drawer.getByRole('menuitem', { name: '员工和角色', exact: true }).click();
  await expect(page).toHaveURL(/#\/rbac/);
  await expect(drawer).toBeHidden();
  await expect(page.locator('main')).toBeFocused();
});

test('窄屏跳到正文后，返回用户菜单和关闭导航时顶栏焦点完整可见', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 320, height: 568 });
  const skip = page.getByRole('link', { name: '跳到主内容' });
  const toggle = page.getByRole('button', { name: '打开导航' });
  const user = page.getByRole('button', { name: /打开用户菜单/ });
  const drawer = page.getByRole('dialog', { name: '导航' });
  for (const path of ['/platform/reports', '/platform/sandbox-configs']) {
    await openMenu(page, path, 'drawerSearch');
    const original = page.url();
    await skip.press('Enter');
    await expect(page.getByRole('main')).toBeFocused();
    await page.keyboard.press('Shift+Tab');
    await expect(user).toBeFocused();
    await expect(user).toBeInViewport({ ratio: 1 });
    await page.keyboard.press('Shift+Tab');
    await expect(toggle).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(drawer).toBeVisible();
    await drawer.getByLabel('搜索导航').press('Escape');
    await expect(drawer).toBeHidden();
    await expect(toggle).toBeFocused();
    await expect(toggle).toBeInViewport({ ratio: 1 });
    await expect(page).toHaveURL(original);
  }
});

for (const width of [390, 1440]) {
  test('用户菜单刚打开即按 Esc 不会被退场菜单抢回焦点 ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 844 });
    const user = page.locator('button[title="常飞"]');
    if (width === 390) await expect(user).toHaveAccessibleName('打开用户菜单：常飞');
    const url = page.url();
    await user.press('Enter');
    await expect(user).toHaveAttribute('aria-expanded', 'true');
    await page.keyboard.press('Escape');
    await expect(page.locator('.console-user-dropdown')).toHaveCount(0);
    await expect(user).toBeFocused();
    await page.keyboard.press('ArrowUp');
    const items = page.getByRole('menu', { name: '用户操作' }).getByRole('menuitem');
    await expect(items.last()).toBeFocused();
    await page.keyboard.press('Home');
    await expect(items.first()).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(page.locator('.console-user-dropdown')).toHaveCount(0);
    await expect(user).toBeFocused();
    if (width === 390) {
      await user.press('ArrowDown');
      await expect(items.first()).toBeFocused();
      await page.keyboard.press('Shift+Tab');
      await expect(page.getByRole('button', { name: '打开导航' })).toBeFocused();
      await expect(user).toHaveAttribute('aria-expanded', 'false');
    }
    await expect(page).toHaveURL(url);
  });
}

test('更多页签从首尾打开，方向键循环，回车选择后焦点保留在按钮', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/agents');
  await page.setViewportSize({ width: 320, height: 740 });
  const more = page.getByRole('button', { name: '更多页签（Agent 控制台）' });
  const options = page.getByRole('listbox').getByRole('option');
  await more.click();
  await expect(options.last()).toHaveText('策略与用量');
  await page.keyboard.press('ArrowUp');
  await expect(options.last()).toHaveAttribute('aria-selected', 'true');
  await page.keyboard.press('ArrowDown');
  await expect(options.first()).toHaveAttribute('aria-selected', 'true');
  await page.keyboard.press('End');
  await expect(options.last()).toHaveAttribute('aria-selected', 'true');
  await page.keyboard.press('Home');
  await expect(options.first()).toHaveAttribute('aria-selected', 'true');
  await page.keyboard.press('Escape');
  await expect(page.getByRole('listbox')).toBeHidden();
  await expect(more).toBeFocused();
  await more.press('ArrowUp');
  await expect(options.last()).toHaveAttribute('aria-selected', 'true');
  await page.keyboard.press('Enter');
  await expect(page.getByRole('tab', { name: '策略与用量' })).toHaveAttribute('aria-selected', 'true');
  await expect(more).toHaveAttribute('aria-expanded', 'false');
  await expect(more).toBeFocused();
  await more.press('ArrowDown');
  await expect(options.first()).toHaveAttribute('aria-selected', 'true');
  await page.keyboard.press('Shift+Tab');
  await expect(page.getByRole('listbox')).toBeHidden();
  await expect(page.getByRole('tab', { name: '策略与用量' })).toBeFocused();
});

test('更多页签鼠标选中后可继续操作，放宽再缩回时不重开旧菜单', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await page.setViewportSize({ width: 320, height: 740 });
  const more = page.getByRole('button', { name: '更多页签（数据接入）' });
  await more.click();
  await page.getByRole('option', { name: '导入导出任务' }).click();
  const active = page.getByRole('tab', { name: '导入导出任务' });
  await expect(active).toHaveAttribute('aria-selected', 'true');
  await expect(more).toBeFocused();
  await page.keyboard.press('Space');
  await expect(page.getByRole('listbox')).toBeVisible();
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect(more).toBeHidden();
  await expect(active).toBeFocused();
  await page.setViewportSize({ width: 320, height: 740 });
  await expect(more).toBeVisible();
  await expect(more).toHaveAttribute('aria-expanded', 'false');
  await expect(page.getByRole('listbox')).toBeHidden();
  await expect(active).toHaveAttribute('aria-selected', 'true');
});

for (const [path, labels] of [
  ['/platform/ai/invocations', ['AI 调用', '模型管理', '用例与提示词']],
  ['/platform/im', ['会话列表', '会话运营']],
  ['/platform/im/channels', ['IM 渠道', '外部身份']]
] as const) {
  test('工作台页签可连续用方向键切换，页签与内容同步 ' + path, async ({ consolePage: page }) => {
    await openMenu(page, path);
    await page.setViewportSize({ width: 390, height: 844 });
    const main = page.getByRole('main');
    const nav = main.locator('.agent-workspace-subnav');
    const next = labels.length > 2 ? 2 : 0;
    const choice = (index: number) => nav.getByRole('radio', { name: labels[index], exact: true });
    const selected = async (index: number) => {
      await expect(choice(index)).toBeChecked();
      await expect(choice(index)).toBeFocused();
      await expect(nav.locator('.ant-segmented-item-selected')).toHaveText(labels[index]);
      await expect(nav.locator('.ant-segmented-thumb')).toHaveCount(0);
    };
    await choice(0).focus();
    const start = page.url();
    await page.keyboard.press('ArrowRight');
    await selected(1);
    const second = page.url();
    expect(second).not.toBe(start);
    await page.keyboard.press('ArrowRight');
    await selected(next);
    await page.keyboard.press('ArrowLeft');
    await selected(1);
    await expect(page).toHaveURL(second);
    await page.goBack();
    await expect(page).not.toHaveURL(second);
    await expect(choice(next)).toBeChecked();
    await main.press('Tab');
    await selected(next);
    await page.keyboard.press('Tab');
    await expect(nav.locator(':focus')).toHaveCount(0);
  });
}

test('收起侧栏后旧子菜单立即让出点击，进入 AI 调用可以继续切换导航', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 820, height: 1024 });
  await expect(page.getByRole('button', { name: '展开导航' })).toBeVisible();
  const group = page.locator('.ant-menu-submenu-title').filter({ hasText: 'Agent 工作台' });
  await group.click();
  const entry = page.getByRole('menuitem', { name: '模型与提示词', exact: true });
  await expect(entry).toBeVisible();
  // A normal locator click retries behind the old menu, hiding a blocked first click.
  const released = group.evaluate(trigger => new Promise<boolean>(resolve => {
    const menu = document.getElementById(trigger.getAttribute('aria-controls')!);
    if (!menu) throw new Error('导航分组没有关联菜单');
    const observer = new MutationObserver(() => {
      if (trigger.getAttribute('aria-expanded') !== 'false') return;
      observer.disconnect();
      const { left, top, width, height } = menu.getBoundingClientRect();
      resolve(!menu.contains(document.elementFromPoint(left + width / 2, top + height / 2)));
    });
    observer.observe(trigger, { attributes: true, attributeFilter: ['aria-expanded'] });
  }));
  await entry.click();
  expect(await released).toBe(true);
  const nav = page.getByRole('navigation', { name: '模型与提示词导航' });
  await nav.getByText('AI 调用', { exact: true }).click();
  await expect(nav.getByRole('radio', { name: 'AI 调用' })).toBeChecked();
  await expect(page.getByRole('button', { name: '展开导航' })).toBeInViewport({ ratio: 0.99 });
  await group.click();
  await page.getByRole('menuitem', { name: '会话', exact: true }).click();
  await expect(page.getByRole('radio', { name: '会话列表', exact: true })).toBeChecked();
});

for (const section of ['业务首页', '平台配置']) {
  test(section + '在用户菜单和导航切换宽度后仍可从原按钮继续操作', async ({ homePage: page }) => {
    const user = page.locator('button[title="常飞"]');
    if (section === '平台配置') {
      await user.click();
      await page.getByRole('menuitem', { name: '平台配置' }).click();
      await expect(page.getByRole('heading', { name: '定时任务' })).toBeVisible();
    }
    const url = page.url();
    const menu = page.getByRole('menu', { name: '用户操作' });
    const resize = async (width: number) => {
      await page.setViewportSize({ width, height: 844 });
      await expect(user).toHaveAccessibleName(width === 390 ? '打开用户菜单：常飞' : '常飞');
    };
    for (const width of [390, 1440]) {
      await user.press('ArrowDown');
      await expect(menu.getByRole('menuitem').first()).toBeFocused();
      await resize(width);
      await expect(menu).toBeHidden();
      await expect(user).toBeFocused();
      await expect(user).toHaveAttribute('aria-expanded', 'false');
    }

    const actions = section === '平台配置' ? ['返回业务后台', '退出'] : ['退出'];
    for (const name of actions) {
      await page.getByRole('button', { name, exact: true }).focus();
      await resize(390);
      await expect(user).toBeFocused();
      await resize(1440);
      await expect(user).toBeFocused();
    }

    const tenant = page.getByRole('combobox', { name: '当前租户' });
    await tenant.press('ArrowDown');
    await expect(tenant).toHaveAttribute('aria-expanded', 'true');
    await resize(390);
    await expect(user).toBeFocused();
    await page.keyboard.press('Shift+Tab');
    await expect(page.getByRole('button', { name: '打开导航' })).toBeFocused();
    await page.keyboard.press('Enter');
    const drawer = page.getByRole('dialog', { name: '导航' });
    await drawer.getByRole('textbox', { name: '搜索导航' }).fill('a');
    await resize(1440);
    await expect(drawer).toBeHidden();
    await expect(page.getByRole('button', { name: '收起导航' })).toBeFocused();
    await page.getByRole('textbox', { name: '搜索导航' }).focus();
    await resize(820);
    await expect(page.getByRole('button', { name: '展开导航' })).toBeFocused();
    await resize(390);
    await expect(page.getByRole('button', { name: '打开导航' })).toBeFocused();
    await page.keyboard.press('Enter');
    await drawer.getByRole('button', { name: '关闭', exact: true }).focus();
    await resize(1440);
    await expect(drawer).toBeHidden();
    await expect(page.getByRole('button', { name: '收起导航' })).toBeFocused();
    await expect(page).toHaveURL(url);
  });
}
