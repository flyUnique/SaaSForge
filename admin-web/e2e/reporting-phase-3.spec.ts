import { expect, test, type Page, type Route } from '@playwright/test';

import type { ReportDefinitionPayload } from '../../packages/platform-console/src/entities/reporting/definitionTypes';

test('phase 3 custom renderer delivery loop', async ({ page }) => {
  const state = createState();
  await installApiMocks(page, state);
  await seedAuthenticatedSession(page);

  await page.goto('/platform/reports');
  await page.getByRole('button', { name: '新建报表' }).click();
  const create = page.getByRole('dialog', { name: '新建报表' });
  await create.getByLabel('编码', { exact: true }).fill('operation-daily');
  await create.getByLabel('名称', { exact: true }).fill('经营日报');
  await create.getByRole('button', { name: '创建', exact: true }).click();
  await expect(page).toHaveURL(/\/platform\/reports\/101\/designer/);

  await page.getByText('自定义页面', { exact: true }).click();
  await page.getByLabel('保存草稿').click();
  await page.getByLabel('校验').click();
  const publish = page.getByRole('button', { name: '发布', exact: true });
  await expect(publish).toBeEnabled();
  await publish.click();
  await page.getByRole('button', { name: '确认发布' }).click();
  await expect.poll(() => state.publishedDefinition?.presentation).toMatchObject({
    viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v1'
  });

  await page.getByRole('button', { name: '前往运行' }).click();
  await expect(page).toHaveURL(/\/platform\/reports\/operation-daily\/viewer/);
  await page.getByRole('button', { name: '运行报表' }).click();
  const metrics = page.getByRole('group', { name: '汇总指标' });
  await expect(metrics.getByText('title', { exact: true })).toBeVisible();
  await expect(metrics.getByText('经营日报', { exact: true })).toBeVisible();
  await expect(metrics.getByText('1000', { exact: true })).toBeVisible();
  await expect(page.getByText('暂无数据', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: '导出 Excel' }).click();
  await expect.poll(() => state.exportFormats).toEqual(['XLSX']);
  await expect(page.getByRole('button', { name: /^PDF$|^PNG$/ })).toHaveCount(0);
  await page.getByRole('button', { name: '分享' }).click();
  await page.getByRole('button', { name: '创建分享链接' }).click();
  const shareLink = page.getByRole('textbox', { name: '分享链接', exact: true });
  await expect(shareLink).toHaveValue(/\/share\/reports\//);
  await page.goto(await shareLink.inputValue());
  await expect(page.getByRole('heading', { name: '经营日报' })).toBeVisible();
  await expect(page.getByText('revenue')).toBeVisible();
  await expect(page.getByText('1000')).toBeVisible();
  await expect(page.getByRole('button', { name: /PDF|PNG|分享|导出|新建计划|立即运行/ })).toHaveCount(0);
  await expect(page.getByRole('tab', { name: /执行记录|快照记录|定时计划/ })).toHaveCount(0);

  await page.goto('/platform/reports');
  await page.getByRole('tab', { name: '执行记录' }).click();
  await expect(page.getByText('执行成功', { exact: true })).toBeVisible();
  await page.getByRole('tab', { name: '快照记录' }).click();
  await expect(page.getByText('401')).toBeVisible();
  await page.getByRole('tab', { name: '定时计划' }).click();
  const schedules = page.getByRole('tabpanel', { name: '定时计划' });
  await expect(schedules).toBeVisible();
  await schedules.getByRole('combobox', { name: '报表', exact: true }).press('ArrowDown');
  await page.locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden)').getByTitle('经营日报', { exact: true }).click();
  await schedules.getByRole('button', { name: /^筛\s*选$/ }).click();
  await expect(page.getByText('每日经营日报')).toBeVisible();

  await page.getByRole('button', { name: '新建计划' }).click();
  await page.getByLabel('计划名称').fill('工作日经营日报');
  const timezone = page.getByRole('dialog').getByRole('combobox', { name: '执行时区' });
  await timezone.press('ArrowDown');
  await expect(timezone).toHaveAttribute('aria-expanded', 'true');
  await timezone.press('Escape');
  await expect(timezone).toHaveAttribute('aria-expanded', 'false');
  await expect(timezone).toHaveValue('Asia/Shanghai');
  await expect(timezone).toBeFocused();
  await page.getByRole('combobox', { name: '执行频率' }).press('ArrowDown');
  await page.locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden)').getByTitle('周一至周五').click();
  await saveScheduleDrawer(page);
  await expect.poll(() => state.scheduleEvents).toContain('create:工作日经营日报');
  const created = schedules.getByRole('row').filter({ hasText: '工作日经营日报' });
  await expect(created.getByText('周一至周五 09:00', { exact: true })).toBeVisible();
  await created.getByRole('button', { name: '编辑' }).click();
  await page.getByLabel('计划名称').fill('更新后的经营日报');
  await saveScheduleDrawer(page);
  await expect.poll(() => state.scheduleEvents).toContain('update:更新后的经营日报');
  await page.getByRole('button', { name: '停用' }).first().click();
  await expect.poll(() => state.scheduleEvents).toContain('disable:801');
  await page.getByRole('button', { name: '启用' }).first().click();
  await expect.poll(() => state.scheduleEvents).toContain('enable:801');
  await page.getByRole('button', { name: '立即运行' }).first().click();
  expect(state.scheduleEvents).not.toContain('trigger:801');
  await page.getByRole('button', { name: '确认运行' }).click();
  await expect.poll(() => state.scheduleEvents).toContain('trigger:801');
});

test('fits the four report lists on a laptop and keeps wide comparisons available on mobile', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.setViewportSize({ width: 1280, height: 800 });
  await installApiMocks(page, createState());
  const account = authMe();
  account.permissionCodes.push('report:operation:read');
  await page.route('**/api/v1/auth/me', route => json(route, account));
  await page.route('**/api/v1/reports?**', route => json(route, pageResult([reportSummary()])));
  await seedAuthenticatedSession(page);
  await page.goto('/platform/reports');

  const panel = page.getByRole('tabpanel');
  const viewport = panel.locator('.ant-table-content');
  const overflow = () => viewport.evaluate(node => node.scrollWidth - node.clientWidth);
  for (const name of ['报表资源', '执行记录', '快照记录', '定时计划']) {
    await page.getByRole('tab', { name }).click();
    await expect(panel.getByRole('columnheader').first()).toBeVisible();
    await expect(panel.locator('tr.ant-table-row')).toHaveCount(1);
    await expect.poll(overflow).toBeLessThanOrEqual(1);

    await page.setViewportSize({ width: 320, height: 760 });
    await expect(panel.getByRole('article')).toHaveAccessibleName(/.+/);
    if (name === '报表资源') {
      const tabs = page.getByRole('tablist', { name: '报表管理' }).getByRole('tab');
      await expect(tabs).toHaveCount(5);
      for (const tab of await tabs.all()) await expect(tab).toBeInViewport({ ratio: 0.99 });
      const actions = panel.locator('.report-row-actions button');
      await expect.poll(() => actions.evaluateAll(buttons => {
        const rects = buttons.map(button => button.getBoundingClientRect());
        return rects.length > 0 && rects.every(rect => rect.height >= 44 && rect.width >= 44 && rect.top === rects[0].top);
      })).toBe(true);
      const more = panel.getByRole('button', { name: '更多', exact: true });
      await more.press('Enter');
      const secondary = page.getByRole('main').getByRole('group', { name: '更多报表操作' });
      await expect(secondary.getByRole('button').first()).toBeFocused();
      await expect(more).toHaveAttribute('aria-controls', await secondary.evaluate(node => node.id));
      await expect(secondary).toBeInViewport({ ratio: 0.99 });
      expect(await secondary.getByRole('button').evaluateAll(buttons => buttons.every(button =>
        button.getBoundingClientRect().height >= 44))).toBe(true);
      await page.keyboard.press('ArrowDown');
      await expect(secondary.getByRole('button').nth(1)).toBeFocused();
      await page.keyboard.press('Escape');
      await expect(more).toBeFocused();
      await expect(secondary).toBeHidden();
      await more.click();
      await expect(secondary.getByRole('button').first()).toBeFocused();
      await actions.first().focus();
      await expect(secondary).toBeHidden();
      await expect(actions.first()).toBeFocused();
    }
    await expect.poll(overflow).toBeLessThanOrEqual(1);
    await panel.getByRole('button', { name: '切换为表格视图' }).press('Enter');
    const scroll = panel.getByRole('group', { name: '使用左右方向键横向滚动表格' });
    await scroll.press('ArrowRight');
    await expect.poll(() => scroll.evaluate(node => node.scrollLeft)).toBeGreaterThan(0);
    await panel.getByRole('button', { name: '切换为卡片视图' }).press('Enter');
    await expect(panel.getByRole('article')).toBeVisible();
    await page.setViewportSize({ width: 1280, height: 800 });
    await expect.poll(overflow).toBeLessThanOrEqual(1);
  }
});

test('filters and returns to the same records after a mobile workbook search and export', async ({ page }) => {
  const state = createState();
  state.publishedDefinition = mobileWorkbook();
  await page.setViewportSize({ width: 320, height: 760 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await installApiMocks(page, state);
  await seedAuthenticatedSession(page);
  await page.goto('/platform/reports?tab=executions&resourceKeyword=sales');
  await page.getByText('查询条件', { exact: true }).click();
  await page.getByPlaceholder('开始日期').click();
  await expect(page.locator('.ant-picker-dropdown:visible')).toBeInViewport({ ratio: 0.99 });
  await page.keyboard.press('Escape');
  await page.getByRole('combobox', { name: '状态', exact: true }).press('ArrowDown');
  await page.locator('.ant-select-dropdown:visible').getByTitle('执行成功').click();
  await page.getByRole('button', { name: /^筛\s*选$/ }).click();
  await expect(page).toHaveURL(/executionStatus=SUCCEEDED/);
  await expect(page.getByPlaceholder('开始日期')).toBeHidden();
  await page.getByRole('button', { name: '查看结果' }).click();
  const search = page.getByLabel('查找当前页单元格');
  const pin = page.getByRole('button', { name: '固定首列' });
  await pin.click();
  await expect(pin).toHaveAttribute('aria-pressed', 'true');
  const first = page.getByRole('cell', { name: '经营日报' });
  const left = (await first.boundingBox())!.x;
  await search.fill('1000');
  const cell = page.locator('td[data-search-match]');
  await expect(cell).toHaveText('1000');
  await expect(cell).toBeInViewport({ ratio: 0.99 });
  await expect(first).toBeInViewport({ ratio: 0.99 });
  expect((await first.boundingBox())!.x).toBeCloseTo(left, 0);
  expect((await cell.boundingBox())!.x).toBeGreaterThanOrEqual(left + (await first.boundingBox())!.width);
  await pin.click();
  await expect(pin).toHaveAttribute('aria-pressed', 'false');
  await expect(first).not.toBeInViewport();
  await search.press('Escape');
  await expect(search).toHaveValue('');
  await page.getByRole('button', { name: '导出报表' }).click();
  await page.getByRole('menuitem', { name: '导出 Excel' }).click();
  await expect.poll(() => state.exportFormats).toEqual(['XLSX']);
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
  await page.getByRole('button', { name: '返回报表列表' }).click();
  await expect(page.getByRole('tab', { name: '执行记录' })).toHaveAttribute('aria-selected', 'true');
  await expect(page).toHaveURL(/resourceKeyword=sales/);
  await expect(page).toHaveURL(/executionStatus=SUCCEEDED/);
  await expect(page.getByText('查询条件 · 已应用')).toBeVisible();
});

test('keeps the search and pinned keys across public workbook pages without a session', async ({ page }) => {
  const definition = mobileWorkbook();
  const { title, workbook, resultSlots } = definition;
  const sheet = workbook.sheets[0];
  sheet.repeatRegions = [{
    regionKey: 'details', datasetKey: 'sales', rowAlias: 'row', maximumRows: 500,
    itemBand: { startRowIndex: 0, endRowIndex: 0 }, overflowPolicy: 'SHIFT_DOWN'
  }];
  sheet.cells = sheet.cells.map(cell => ({ ...cell, kind: 'BINDING', literal: undefined }));
  const source = snapshot(definition);
  const received: string[] = [];
  await page.setViewportSize({ width: 375, height: 760 });
  await page.route('**/api/v1/**', route => {
    const url = new URL(route.request().url());
    const path = url.pathname;
    if (path === '/api/v1/report-shares/public-token/viewer') return json(route, {
      ...source, workbookProjection: { title, workbook, resultSlots },
      manifest: { ...source.manifest, repeatRegionRowCounts: { details: '101' } },
      regionResults: { details: { regionKey: 'details', rowCount: '101', rows: [], groups: [], regionAggregates: {} } }
    });
    if (path === '/api/v1/report-shares/public-token/regions/details') {
      const pageNo = Number(url.searchParams.get('pageNo'));
      const items = Array.from({ length: pageNo === 1 ? 100 : 1 }, (_, n) => {
        const rowIndex = (pageNo - 1) * 100 + n;
        const rowKey = { type: 'TEXT', value: `编号-${rowIndex + 1}` };
        const revenue = { type: 'TEXT', value: `销售额 ${rowIndex + 1}` };
        return { rowIndex, rowKey, sourceValues: { title: rowKey, revenue }, calculatedCells: {} };
      });
      return json(route, { items, total: '101', pageNo, pageSize: 100, totalPages: '2', hasNext: pageNo === 1 });
    }
    if (path.startsWith('/api/v1/report')) received.push(path);
    return json(route, []);
  });
  await page.goto('/share/reports/public-token');
  await expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible();
  await expect(page.getByText('只读分享')).toBeVisible();
  await expect(page.getByText('执行 ID')).toHaveCount(0);
  const pin = page.getByRole('button', { name: '固定首列' });
  const search = page.getByLabel('查找当前页单元格');
  const match = page.locator('td[data-search-match]');
  await pin.click();
  await search.fill('销售额');
  await expect(match).toHaveText('销售额 1');
  await page.getByRole('button', { name: '下一页' }).click();
  await expect(match).toHaveText('销售额 101');
  await expect(search).toHaveValue('销售额');
  await expect(pin).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByRole('cell', { name: '编号-101' })).toBeInViewport({ ratio: 0.98 });
  await expect(match).toBeInViewport({ ratio: 0.98 });
  await expect(page.getByRole('button', { name: /导出|分享|设计|发布/ })).toHaveCount(0);
  await expect(page.getByText(/请导出/)).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(375);
  expect(received).toEqual([]);
});

test('keeps the row label visible when keyboard users scroll a narrow shared summary', async ({ page }) => {
  const columns = ['区域', '订单数', '实收（元）', '退款（元）', '净收（元）', '同比'];
  const values = Object.fromEntries(columns.map((key, i) => [
    key, { type: 'TEXT', value: ['华北', '1260', '128,342', '7,000', '121,342', '−2.6%'][i] }
  ]));
  const source = snapshot(mobileWorkbook());
  await page.setViewportSize({ width: 320, height: 760 });
  await page.route('**/api/v1/report-shares/public-token/viewer', route => json(route, {
    ...source, cellValues: { 订单数: values.订单数 },
    presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2',
      rendererConfig: { title: '销售汇总', showSlotTitles: false } },
    manifest: { ...source.manifest, slotSchemas: { lines: columns } },
    slotResults: { lines: { slotKey: 'lines', type: 'TABLE', value: {
      rowCount: '1', columns: columns.map(columnKey => ({ columnKey, valueType: 'TEXT' })), rows: []
    } } }
  }));
  await page.route('**/api/v1/report-shares/public-token/slots/lines?**', route => json(route, {
    ...pageResult([{ values }]), pageSize: 20
  }));
  await page.goto('/share/reports/public-token');
  const table = page.getByRole('region', { name: 'lines 表格滚动区域' });
  const label = table.getByRole('cell', { name: '华北' });
  const change = table.getByRole('cell', { name: '−2.6%' });
  await expect(label).toBeInViewport({ ratio: 0.99 });
  const left = (await label.boundingBox())!.x;
  await table.press('ArrowRight');
  await expect.poll(() => table.evaluate(node => node.scrollLeft)).toBeGreaterThan(0);
  for (let step = 0; step < 6; step++) await table.press('ArrowRight');
  await expect(change).toBeInViewport({ ratio: 0.99 });
  await expect(label).toBeInViewport({ ratio: 0.99 });
  expect((await label.boundingBox())!.x).toBeCloseTo(left, 0);
  await expect(page.getByRole('button', { name: '打印' })).toBeVisible();
  await expect(page.getByRole('button', { name: /下一页|导出|分享/ })).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
});

function mobileWorkbook(): ReportDefinitionPayload {
  return {
    schemaVersion: 1, title: '经营日报', parameters: [], datasets: [], resultSlots: [], zoneId: 'Asia/Shanghai', locale: 'zh-CN',
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererConfig: null, rendererContractVersion: null },
    workbook: { sheets: [{
      sheetKey: 'summary', title: '汇总', repeatRegions: [], mergedRanges: [], columnWidths: { 0: 90, 1: 104 },
      cells: [{
        cellKey: 'title', kind: 'VALUE', valueType: 'TEXT', literal: { type: 'TEXT', value: '经营日报' },
        position: { sheetKey: 'summary', rowIndex: 0, columnIndex: 0 },
        style: { visible: true, bold: true, italic: false, horizontalAlignment: 'LEFT', verticalAlignment: 'TOP', fill: 'BLUE', border: 'NONE' }
      }, {
        cellKey: 'revenue', kind: 'VALUE', valueType: 'TEXT', literal: { type: 'TEXT', value: '1000' },
        position: { sheetKey: 'summary', rowIndex: 0, columnIndex: 5 },
        style: { visible: true, bold: false, italic: false, horizontalAlignment: 'RIGHT', verticalAlignment: 'TOP', fill: 'NONE', border: 'NONE' }
      }]
    }] }
  };
}

type State = {
  currentDefinition?: ReportDefinitionPayload;
  publishedDefinition?: ReportDefinitionPayload;
  exportFormats: string[];
  scheduleEvents: string[];
  schedules: ReturnType<typeof schedule>[];
};

function createState(): State {
  return { exportFormats: [], scheduleEvents: [], schedules: [schedule()] };
}

async function saveScheduleDrawer(page: Page) {
  await page.locator('.ant-drawer-footer').getByRole('button', { name: /保\s*存/ })
    .click();
}

async function seedAuthenticatedSession(page: Page) {
  await page.addInitScript((me) => {
    window.localStorage.setItem('saasforge.admin.authSession', JSON.stringify({ accessToken: 'e2e-token', refreshToken: 'e2e-refresh', accessTokenExpiresAt: '2099-08-23T00:00:00Z', version: 'e2e-session', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }));
    window.sessionStorage.setItem('saasforge.admin.authMe', JSON.stringify({ sessionVersion: 'e2e-session', me }));
  }, authMe());
}

async function installApiMocks(page: Page, state: State) {
  await page.route('**/api/v1/**', async (route) => {
    const url = new URL(route.request().url());
    const method = route.request().method();

    if (method === 'GET' && url.pathname === '/api/v1/installed-resources') return json(route, []);
    if (method === 'GET' && url.pathname === '/api/v1/auth/me') return json(route, authMe());
    if (method === 'GET' && url.pathname === '/api/v1/auth/tenants') return json(route, [tenant()]);
    if (method === 'GET' && url.pathname === '/api/v1/reports') {
      return json(route, pageResult(url.searchParams.get('pageSize') === '100' ? [reportSummary()] : []));
    }
    if (method === 'POST' && url.pathname === '/api/v1/reports') {
      const body = requestBody<{ code: string; name: string; definition: ReportDefinitionPayload }>(route);
      expect(body).toMatchObject({ code: 'operation-daily', name: '经营日报' });
      state.currentDefinition = body.definition;
      return json(route, reportSummary());
    }
    if (method === 'GET' && url.pathname === '/api/v1/reports/101') return json(route, reportSummary());
    if (method === 'GET' && url.pathname === '/api/v1/reports/101/versions/202') {
      return json(route, version('202', 'PUBLISHED', requiredPublishedDefinition(state), '2'));
    }
    if (method === 'GET' && url.pathname === '/api/v1/reports/101/versions') {
      return json(route, pageResult([version('202', 'PUBLISHED', requiredPublishedDefinition(state), '2')]));
    }
    if (method === 'GET' && url.pathname === '/api/v1/reports/101/draft') return json(route, draft(state));
    if (method === 'GET' && url.pathname === '/api/v1/reports/catalog/datasets') return json(route, pageResult([]));
    if (method === 'GET' && url.pathname === '/api/v1/reports/catalog/renderers') return json(route, [renderer()]);
    if (method === 'PUT' && url.pathname === '/api/v1/reports/101/draft') {
      const body = requestBody<{ definition: ReportDefinitionPayload }>(route);
      state.currentDefinition = body.definition;
      return json(route, version('201', 'DRAFT', body.definition, '2'));
    }
    if (method === 'POST' && url.pathname === '/api/v1/reports/101/validate') return json(route, draft(state, '2'));
    if (method === 'POST' && url.pathname === '/api/v1/reports/101/publish') {
      expect(requestBody(route)).toEqual({ expectedDraftVersionNo: '2' });
      state.publishedDefinition = requiredDefinition(state);
      return json(route, version('202', 'PUBLISHED', requiredPublishedDefinition(state), '2'));
    }
    if (method === 'GET' && url.pathname === '/api/v1/reports/by-code/operation-daily/runtime-definition') {
      return json(route, { version: version('202', 'PUBLISHED', requiredPublishedDefinition(state), '2'), managed: false });
    }
    if (method === 'POST' && url.pathname === '/api/v1/reports/operation-daily/executions') {
      return json(route, {
        id: '301', reportDefinitionId: '101', reportVersionId: '202', asyncJobId: '901', triggerType: 'API', status: 'SUCCEEDED',
        submittedAt: '2026-08-23T00:00:00Z', startedAt: '2026-08-23T00:00:01Z', finishedAt: '2026-08-23T00:00:02Z',
        snapshotId: '401', snapshotAvailable: true, versionNo: '2'
      });
    }
    if (method === 'GET' && url.pathname === '/api/v1/report-snapshots/401/viewer') return json(route, snapshot(requiredPublishedDefinition(state)));
    if (method === 'GET' && url.pathname === '/api/v1/report-executions/requesters') return json(route, []);
    if (method === 'GET' && url.pathname === '/api/v1/report-executions') return json(route, pageResult([executionListItem()]));
    if (method === 'GET' && url.pathname === '/api/v1/report-snapshots') return json(route, pageResult([snapshotListItem()]));
    if (method === 'POST' && url.pathname === '/api/v1/report-snapshots/401/exports') {
      const body = requestBody<{ format: string }>(route);
      state.exportFormats.push(body.format);
      return json(route, exportView(body.format));
    }
    if (method === 'GET' && url.pathname === '/api/v1/report-snapshots/401/shares') return json(route, pageResult([]));
    if (method === 'POST' && url.pathname === '/api/v1/report-snapshots/401/shares') {
      return json(route, {
        id: '701', snapshotId: '401', shareCode: 'share-701', status: 'ACTIVE', expiresAt: '2099-08-30T00:00:00Z',
        allowedViewType: 'CUSTOM', allowExport: false, versionNo: '1', token: 'public-token'
      });
    }
    if (method === 'GET' && url.pathname === '/api/v1/report-shares/public-token/viewer') {
      return json(route, snapshot(requiredPublishedDefinition(state)));
    }
    if (method === 'GET' && url.pathname === '/api/v1/report-schedules') {
      const reportId = url.searchParams.get('reportDefinitionId');
      return json(route, pageResult(state.schedules.filter(item => reportId === null || item.reportDefinitionId === reportId)));
    }
    if (method === 'POST' && url.pathname === '/api/v1/reports/101/schedules') {
      const body = requestBody<{ scheduleName: string; cronExpression: string }>(route);
      expect(body.cronExpression).toBe('0 0 9 * * MON-FRI');
      const created = { ...schedule({ id: '802', scheduleName: body.scheduleName }), cronExpression: body.cronExpression };
      state.schedules.push(created);
      state.scheduleEvents.push(`create:${body.scheduleName}`);
      return json(route, created);
    }
    if (method === 'PUT' && url.pathname === '/api/v1/reports/101/schedules/802') {
      const body = requestBody<{ scheduleName: string; cronExpression: string }>(route);
      expect(body.cronExpression).toBe('0 0 9 * * MON-FRI');
      const updated = { ...schedule({ id: '802', scheduleName: body.scheduleName }), cronExpression: body.cronExpression };
      state.schedules = state.schedules.map((item) => item.id === updated.id ? updated : item);
      state.scheduleEvents.push(`update:${body.scheduleName}`);
      return json(route, updated);
    }
    if (method === 'POST' && url.pathname === '/api/v1/reports/101/schedules/801/disable') {
      const disabled = schedule({ status: 'DISABLED' });
      state.schedules = state.schedules.map((item) => item.id === disabled.id ? disabled : item);
      state.scheduleEvents.push('disable:801');
      return json(route, disabled);
    }
    if (method === 'POST' && url.pathname === '/api/v1/reports/101/schedules/801/enable') {
      const enabled = schedule({ status: 'ENABLED' });
      state.schedules = state.schedules.map((item) => item.id === enabled.id ? enabled : item);
      state.scheduleEvents.push('enable:801');
      return json(route, enabled);
    }
    if (method === 'POST' && url.pathname === '/api/v1/reports/101/schedules/801/trigger') {
      state.scheduleEvents.push('trigger:801');
      return json(route, execution());
    }
    throw new Error(`Unhandled reporting API request: ${method} ${url.pathname}${url.search}`);
  });
}

function requestBody<T extends Record<string, unknown> = Record<string, unknown>>(route: Route): T {
  return JSON.parse(route.request().postData() ?? '{}') as T;
}

function json(route: Route, data: unknown) {
  return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data }) });
}

function pageResult(items: unknown[]) {
  return { items, total: String(items.length), pageNo: 1, pageSize: 100, totalPages: '1', hasNext: false };
}

function tenant() {
  return { tenantId: '101', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: 'Platform Administration', tenantVersion: '0' };
}

function authMe() {
  return { dataScopes: [], tenant: tenant(), principal: { principalType: 'SYS_USER', principalId: '1001', displayName: '报表管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [
      'report:definition:read', 'report:definition:write', 'report:definition:publish', 'report:renderer:read',
      'report:execution:run', 'report:execution:read', 'report:snapshot:view', 'report:snapshot:export', 'report:snapshot:share',
      'report:schedule:write'
    ], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
}

function reportSummary() {
  return { id: '101', code: 'operation-daily', name: '经营日报', description: null, enabled: true, currentDraftVersionId: '201', currentPublishedVersionId: '202', versionNo: '1', createdAt: '2026-08-23T00:00:00Z', updatedAt: '2026-08-23T00:00:00Z' };
}

function draft(state: State, versionNo = '1') {
  return version('201', 'DRAFT', requiredDefinition(state), versionNo);
}

function version(id: string, status: 'DRAFT' | 'PUBLISHED', definition: ReportDefinitionPayload, versionNo: string) {
  return {
    id, reportDefinitionId: '101', revisionNo: Number(versionNo), versionNo, status, definition,
    definitionContentDigest: 'definition-digest', validation: {
      successful: true, definitionContentDigest: 'definition-digest', compiledPlanDigest: 'compiled-digest', dependencies: [], issues: [], validatedAt: '2026-08-23T00:00:00Z'
    }, dependencies: [], createdAt: '2026-08-23T00:00:00Z', updatedAt: '2026-08-23T00:00:00Z'
  };
}

function renderer() {
  return {
    rendererKey: 'operation_summary', contractVersion: 'v1', displayName: '经营日报', description: null,
    requiredSlots: [], optionalSlots: [], capabilities: ['SCREEN'], configSchema: { type: 'object', properties: { title: { type: 'string' } } }, defaultConfig: { title: '经营日报' }
  };
}

function snapshot(definition: ReportDefinitionPayload) {
  return {
    id: '401', executionId: '301', reportDefinitionId: '101', reportVersionId: '202', presentation: definition.presentation,
    manifest: {
      schemaVersion: 1, executionId: '301', reportDefinitionId: '101', reportVersionId: '202', definitionContentDigest: 'definition-digest',
      compiledPlanDigest: 'compiled-digest', compilerVersion: '1.0', executedAt: '2026-08-23T00:00:02Z', zoneId: 'Asia/Hong_Kong', locale: 'zh-CN',
      datasetExecutionStamps: {}, slotSchemas: {}, repeatRegionRowCounts: {}, encodedPayloadBytes: '128'
    }, cellValues: { title: { type: 'TEXT', value: '经营日报' }, revenue: { type: 'TEXT', value: '1000' } }, regionResults: {}, slotResults: {}, createdAt: '2026-08-23T00:00:02Z'
  };
}

function execution() {
  return {
    id: '301', reportDefinitionId: '101', reportVersionId: '202', asyncJobId: '901', triggerType: 'SCHEDULED', status: 'SUCCEEDED',
    submittedAt: '2026-08-23T00:00:00Z', startedAt: '2026-08-23T00:00:01Z', finishedAt: '2026-08-23T00:00:02Z',
    snapshotId: '401', snapshotAvailable: true, versionNo: '2'
  };
}

function executionListItem() {
  return { ...execution(), requestedBy: '1001' };
}

function snapshotListItem() {
  return {
    id: '401', executionId: '301', reportDefinitionId: '101', reportVersionId: '202', shared: true,
    createdAt: '2026-08-23T00:00:02Z', exports: []
  };
}

function schedule(overrides: Partial<{
  id: string;
  scheduleName: string;
  status: 'ENABLED' | 'DISABLED';
}> = {}) {
  return {
    id: overrides.id ?? '801', reportDefinitionId: '101', reportCode: 'operation-daily', reportVersionId: '202', scheduledTaskScheduleId: '901', selectionMode: 'FIXED', routeBindingId: null,
    scheduleName: overrides.scheduleName ?? '每日经营日报', cronExpression: '0 0 9 * * *', timezone: 'Asia/Shanghai', parameters: {}, notificationPolicy: {}, sharePolicy: {},
    status: overrides.status ?? 'ENABLED', lastExecutionId: null, lastSnapshotId: null, lastTriggerAt: null, nextTriggerAt: '2026-08-24T01:00:00Z',
    createdAt: '2026-08-23T00:00:00Z', updatedAt: '2026-08-23T00:00:00Z', versionNo: '1'
  };
}

function exportView(format: string) {
  return { id: '501', snapshotId: '401', status: 'SUCCEEDED', format, asyncJobId: '902', fileCode: 'xlsx-501', createdAt: '2026-08-23T00:00:03Z' };
}

function requiredDefinition(state: State): ReportDefinitionPayload {
  if (state.currentDefinition === undefined) throw new Error('Report definition was requested before creation');
  return state.currentDefinition;
}

function requiredPublishedDefinition(state: State): ReportDefinitionPayload {
  if (state.publishedDefinition === undefined) throw new Error('Published report definition was requested before publication');
  return state.publishedDefinition;
}
