import { test as base, expect, type Page, type Locator } from '@playwright/test';
import { getAgentWorkspaceSections } from '../../../packages/platform-console/src/features/agent-workspace/agentWorkspaceNavigation';
import { readFileSync } from 'node:fs';

export const { areas } = JSON.parse(readFileSync('preview/prototype-menu-manifest.json', 'utf8')) as {
  areas: Array<{
    key: string;
    menus: Array<{
      path: string;
      group: string;
      key: string;
      label: string;
      description: string;
      children?: Array<{ path: string; label: string }>;
    }>;
  }>;
};

export async function mockClipboard(page: Page, rejectFirst = false) {
  // Confine test writes to the current page, including denied-permission paths.
  await page.evaluate((rejectFirst) => {
    let blocked = rejectFirst;
    let copied = '';
    Object.defineProperty(navigator, 'clipboard', {
      value: {
        async writeText(text: string) {
          if (blocked) {
            blocked = false;
            throw new DOMException('Blocked', 'NotAllowedError');
          }
          copied = text;
        },
        async readText() {
          return copied;
        }
      }
    });
  }, rejectFirst);
  return async (scope: Locator, name: string, value: string) => {
    const button = scope.getByRole('button', { name, exact: true });
    await button.click();
    await expect.poll(() => page.evaluate(() => navigator.clipboard.readText())).toBe(value);
  };
}

async function waitForEntrance(target: Locator, wrapper?: string) {
  await target.evaluate(async (node, selector) => {
    await new Promise<void>((done) => requestAnimationFrame(() => requestAnimationFrame(() => done())));
    const panel = selector ? node.closest(selector) : node;
    await Promise.allSettled((panel?.getAnimations() ?? []).map((animation) => animation.finished));
  }, wrapper);
}

export async function selectMenu(page: Page, field: Locator) {
  const menu = await field.getAttribute('aria-controls');
  const dropdown = page.locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
  // A closing dropdown can remain visible while its successor opens.
  const current = menu ? dropdown.filter({ has: page.locator('[id="' + menu + '"]') }) : dropdown;
  // rc-trigger mounts offscreen for measurement. Scrolling an option into view at that
  // point can move the drawer, dismiss the menu and detach the list before the click.
  await expect(current).toBeInViewport();
  // The first visible frame can still be scaled. A click then scrolls the page
  // behind a fixed drawer and may land above the option it was aimed at.
  await waitForEntrance(current);
  return current;
}

export async function choose(page: Page, field: Locator, value: string, search?: string) {
  await expect(field).toBeEnabled();
  await field.evaluate((node) => node.scrollIntoView({ block: 'center' }));
  await field.press('ArrowDown');
  await expect(field).toHaveAttribute('aria-expanded', 'true');
  if (search) await field.fill(search);
  const dropdown = await selectMenu(page, field);
  await dropdown.getByTitle(value, { exact: true }).click();
  // 扫码接入等选择会直接替换整个表单，此时原来的选择器已卸载。
  await expect(field.and(page.locator('[aria-expanded="true"]'))).toHaveCount(0);
}

// Focusing rc-select also announces the label in a visually hidden live region.
export function currentTenantLabel(page: Page) {
  return page.locator('.console-tenant-select .ant-select-selection-item:visible');
}

export async function switchTenant(page: Page, name: string, search?: string) {
  const field = page.getByRole('combobox', { name: '当前租户' });
  await choose(page, field, name, search);
  // Closing the dropdown precedes validation and remounting the new tenant's page.
  await expect(currentTenantLabel(page)).toHaveText(name);
  await expect(field).toBeEnabled();
}

export async function login(page: Page, tenant = '演示租户') {
  await page.getByLabel('账号', { exact: true }).fill('admin');
  await page.getByLabel('密码', { exact: true }).fill('demo');
  await page.getByRole('button', { name: '登录', exact: true }).click();
  await choose(page, page.getByRole('combobox', { name: '选择租户' }), tenant);
  await page.getByRole('button', { name: '进入租户 · ' + tenant }).click();
}

export async function enterPlatform(page: Page, entry: '平台配置' | '运行中心') {
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: entry }).click();
  await expect(page).toHaveURL(/#\/platform\/scheduled-tasks/);
}

export async function platform(page: Page) {
  await enterPlatform(page, '平台配置');
  await expect(page.locator('main tr[data-row-key]').first()).toBeVisible();
}

export const test = base.extend<{ entryPage: Page; homePage: Page; consolePage: Page }>({
  entryPage: async ({ page }, use) => {
    const unexpected: string[] = [];
    const watch = (tab: Page) => {
      tab.on('pageerror', (error) => unexpected.push(error.message));
      tab.on('console', (msg) => {
        if (msg.type() === 'error') unexpected.push(msg.text());
      });
    };
    watch(page);
    page.context().on('page', watch);
    await page.context().route(
      (url) => url.pathname.startsWith('/api/'),
      (route) => {
        unexpected.push(new URL(route.request().url()).pathname);
        return route.abort();
      }
    );
    await page.goto('/preview/prototype-hub.html');
    // Wait for the initial redirect before a test follows a different hash in this document.
    await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible();
    await use(page);
    expect(unexpected).toEqual([]);
  },
  homePage: async ({ entryPage: page }, use) => {
    await login(page);
    await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
    await use(page);
  },
  consolePage: async ({ homePage: page }, use) => {
    await platform(page);
    await use(page);
  }
});

const sections = getAgentWorkspaceSections(
  areas
    .flatMap((area) => area.menus)
    .map((row) => ({ ...row, children: undefined, consoleArea: 'PLATFORM_CONFIG', icon: null }))
);

export async function openMenu(page: Page, path: string, via: 'tree' | 'drawerSearch' = 'tree') {
  const menu = areas.flatMap((area) => area.menus).find((item) => item.path === path);
  if (!menu) throw new Error('找不到菜单 ' + path);
  const section = sections.find((s) => s.entries.some((e) => e.path === path));
  const route = section?.entries[0].path ?? path;
  // 切回宽屏后 Ant Design 仍会缓存收起导航的弹层，只能点击当前可访问的菜单项。
  const item = page.getByRole('menuitem').and(page.locator('li[data-menu-id$="-' + route + '"]'));
  const drawer = page.getByRole('dialog', { name: '导航' });
  if (via === 'drawerSearch') {
    await page.getByRole('button', { name: '打开导航' }).click();
    await drawer.getByLabel('搜索导航').fill(section?.label ?? menu.label);
  } else if (path.startsWith('/platform/')) {
    // A just-collapsed submenu can still be visible while its parent is already closed.
    const group = page.locator('.ant-menu-submenu-title').filter({ hasText: menu.group });
    if ((await group.getAttribute('aria-expanded')) !== 'true') await group.click();
    await expect(group).toHaveAttribute('aria-expanded', 'true');
  }
  await item.click();
  if (via === 'drawerSearch') await expect(drawer).toBeHidden();
  // The selected section keeps its current child, including on a return to its first entry.
  if (section && section.entries.length > 1) {
    const label = section.entries.find((e) => e.path === path)!.label;
    const subnav = page.locator('.agent-workspace-subnav');
    await subnav.getByText(label, { exact: true }).click();
    await expect(subnav.getByRole('radio', { name: label, exact: true })).toBeChecked();
  }
  return item;
}

export async function expectStackedJsonRow(key: Locator) {
  await expect
    .poll(() =>
      key.evaluate((input) => {
        const card = input.closest('.json-entry-list__card');
        if (!card) return 'no stacked card';
        const { left, right, bottom } = card.getBoundingClientRect();
        if (left < -1 || right > innerWidth + 1) return 'card outside viewport';
        const fields = Array.from(card.querySelectorAll('.ant-form-item-label, .ant-form-item-control-input'));
        if (fields.length < 7) return 'expected a label and control for key, type, value and a remove control';
        let previousBottom = 0;
        for (const [i, field] of fields.entries()) {
          const box = field.getBoundingClientRect();
          if (box.left < left || box.right > right || box.bottom > bottom) return 'outside card: ' + i;
          if (i && box.top < previousBottom) return 'overlap: ' + i;
          previousBottom = box.bottom;
        }
        return 'ok';
      })
    )
    .toBe('ok');
}

/** Close after the entrance finishes. A close during entry can unmount the panel immediately. */
export async function watchDrawerExit(drawer: Locator) {
  await waitForEntrance(drawer, '.ant-drawer-content-wrapper');
  return watchVisibleDialog(drawer);
}

export async function watchVisibleDialog(dialog: Locator) {
  const watch = await dialog.evaluateHandle((node) => {
    const frames = new Set<string>();
    function capture() {
      if (!node.isConnected || !node.getClientRects().length) return;
      const title = node.querySelector('.ant-modal-title, .ant-drawer-title')?.textContent;
      const footer = Array.from(
        node.querySelectorAll('.ant-modal-footer button, .ant-drawer-footer button'),
        (button) => button.textContent
      );
      frames.add([title, ...footer].join('/'));
    }
    capture();
    const observer = new MutationObserver(capture);
    observer.observe(node, { childList: true, subtree: true, characterData: true });
    return () => {
      observer.disconnect();
      return Array.from(frames);
    };
  });
  return async () => {
    const frames = await watch.evaluate((read) => read());
    await watch.dispose();
    expect(frames).toHaveLength(1);
  };
}

/** A touch user must be able to remove a file without hovering over it. */
export async function removeFileOnPhone(dialog: Locator, focusAfterRemoval: Locator) {
  const page = dialog.page();
  const previous = page.viewportSize();
  await page.setViewportSize({ width: 320, height: 568 });
  await page.mouse.move(0, 0);
  const remove = dialog.getByTitle('删除文件', { exact: true });
  await expect(remove).toHaveCSS('opacity', '1');
  await expect.poll(async () => {
    const rect = await remove.boundingBox();
    return rect ? Math.min(rect.width, rect.height) : 0;
  }).toBeGreaterThanOrEqual(44);
  await remove.click();
  await expect(remove).toHaveCount(0);
  await expect(focusAfterRemoval).toBeFocused();
  await expect(focusAfterRemoval).toBeInViewport({ ratio: 0.99 });
  if (previous) await page.setViewportSize(previous);
}

/** Check both keyboard continuity and whether a closing overlay still blocks pointer input. */
export async function expectReadyButton(button: Locator) {
  await expect(button).toBeFocused();
  await expect(button).toBeInViewport();
  await button.click({ trial: true });
}

/** A composite field title must not click Add or change the current object. */
export async function expectObjectTitle(scope: Locator, name: string, target: string) {
  const caption = scope.locator('.ant-form-item-label > label:visible').and(scope.getByText(name, { exact: true }));
  const editor = scope.getByRole('group', { name, exact: true });
  const fields = editor.getByRole('textbox');
  const before = await fields.count();
  await caption.click();
  await expect(
    editor.getByRole(target.startsWith('新增') ? 'button' : 'textbox', { name: target, exact: true })
  ).toBeFocused({ timeout: 2800 });
  await expect(fields).toHaveCount(before);
}

/** A group title should only focus a choice, never change the form value. */
export async function expectChoiceTitle(scope: Locator, name: string, role: 'group' | 'radiogroup') {
  const label = scope.locator('.ant-form-item-label > label:visible').and(scope.getByText(name, { exact: true }));
  const group = scope.getByRole(role, { name, exact: true });
  await expect(label).toHaveCount(1);
  await expect(group).toHaveCount(1);
  const checked = group.locator('input:enabled:checked');
  const target = (await checked.count()) ? checked.first() : group.locator('input:enabled').first();
  const selection = () =>
    group
      .locator('input')
      .evaluateAll((nodes) => nodes.map((node) => node instanceof HTMLInputElement && node.checked));
  const before = await selection();
  await label.click();
  await expect(target).toBeFocused();
  expect(await selection()).toEqual(before);
}

/** A hidden filter or closing dialog with the same input id can capture a label click. */
export async function expectLocalFormLabels(scope: Locator, ...labels: string[]) {
  for (const text of labels) {
    const label = scope.locator('label[for]:visible').filter({ hasText: text });
    await expect(label).toHaveCount(1);
    expect(
      await label.evaluate((node: HTMLLabelElement) => {
        const item = node.closest('.ant-form-item');
        return Boolean(node.control && item?.contains(node.control));
      }),
      text
    ).toBe(true);
  }
}

/** Hidden rc-menu entries can still have text and a bounding box during overflow measurement. */
export async function expectSectionMenu(menu: Locator, labels: string[]) {
  for (const label of labels) {
    const item = menu.getByRole('menuitem', { name: label, exact: true });
    await expect(item).toBeVisible();
    await expect.poll(() => item.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
  }
  await expect.poll(() => menu.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
}
