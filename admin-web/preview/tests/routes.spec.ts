import { expect } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { areas, enterPlatform, login, openMenu, test } from './console';

const { entries } = JSON.parse(readFileSync('preview/prototype-manifest.json', 'utf8')) as {
  entries: { previewPath: string; title: string; componentName: string }[];
};
const organization = new Set(['/platform/contracts/instances', '/platform/messages/records']);

// Suspense can still be showing the previous screen after the URL has changed.
// Wait for visible page content rather than accepting any nonempty container.
const landmarks: Record<string, string> = {
  PublicReportSharePage: '只读分享',
  DashboardShareViewerPage: '销售经营分析',
  ReportsPage: '报表资源',
  ReportViewerPage: '经营日报',
  ReportDesignerPage: '经营日报',
  TodosPage: '我的待办',
  ScheduledTasksPage: '定时任务',
  WorkflowTemplatesPage: '工作流模板',
  WorkflowTemplateDesignerPage: '信息核对',
  WorkflowRunsPage: '运行记录',
  WorkflowRunRuntimePage: '申请审批',
  AuditLogsPage: '发生时间',
  ContractsPage: '合同管理',
  ContractInstancesPage: '合同实例',
  CachePoliciesPage: '缓存策略',
  CredentialsPage: '凭据与外部账号',
  PermissionsPage: '权限管理',
  AsyncJobsPage: '异步任务',
  SandboxConfigsPage: '沙箱配置',
  SandboxesPage: '沙箱运行时',
  ManagedFunctionRoutesPage: '受控函数路由',
  DataRetentionPage: '数据保留',
  MessagesPage: '通知管理',
  MessageRecordsPage: '通知投递记录',
  DocumentTemplatesPage: '文档模板',
  FileParsingToolsPage: '文件解析工具目录',
  FileParsingProfilesPage: '文件解析配置',
  FileParseProfileDetailPage: '详情 · 批量文档解析',
  FileParseProfileEditorPage: '编辑 · 批量文档解析',
  FileParsingRequestsPage: '文件解析任务',
  FileParseDeliverySubscriptionsPage: '文件解析完成订阅',
  FileParsingGoldenPage: 'Golden 调试',
  MessagingWorkspacePage: '消息队列',
  MetadataReleasesPage: '跨环境元数据发布',
  MetadataReleaseDetailPage: 'ops-daily',
  IdentitySyncPage: '内部员工同步',
  TenantAppInitializationPage: '租户初始化',
  TenantsPage: '租户管理',
  AgentConsolePage: 'Agent 控制台',
  AgentStudioPage: '资料核对助手',
  AiInvocationsPage: '列表展示调用摘要',
  AiModelsPage: 'AI 模型管理',
  AiUseCasesPage: 'AI 用例与提示词',
  HttpProfilesPage: 'HTTP 端点',
  ImConsolePage: '新建会话',
  ImBindingsPage: '我的外部身份',
  ImOperationsPage: '所选会话运营',
  ImChannelsPage: 'IM 渠道管理',
  McpServersPage: 'MCP Server',
  LoginPage: '欢迎回来',
  ConsoleHomeRedirect: '销售经营分析',
  ExternalCallbackPage: '外部登录回调无效',
  ForbiddenPage: '无权访问',
  AccountSecurityPage: '账号安全',
  BiDashboardsPage: '看板',
  BiDashboardDesignerPage: '返回看板列表',
  BiDatasetsPage: '数据集',
  BiDatasetEditorPage: '数据集编辑',
  BiDataExchangePage: '数据接入',
  ExchangeQueryWorkspacePage: 'sales_daily',
  ExchangeTemplateWorkspacePage: '模板管理',
  ExchangeDataSourceWorkspacePage: 'current',
  BiChartsPage: '图表',
  BiChartEditorPage: '图表编辑',
  BiSemanticsPage: '指标语义',
  BiDimensionEditorPage: '维度编辑',
  BiMetricEditorPage: '指标编辑',
  RbacPage: '组织架构',
  DashboardViewerPage: '销售经营分析',
  DashboardPage: '销售经营分析'
};
const routeContent: Record<string, string> = {
  '/platform/reports/ops-daily/viewer': '运行报表',
  '/platform/reports/snapshots/1/viewer': '本次结果',
  '/platform/reports/1/designer': '保存草稿',
  '/platform/reports/ops-daily/published-designer': '已发布只读',
  '/platform/messaging/connections': '新增连接',
  '/platform/messaging/bindings': '新增发送目标',
  '/platform/messaging/subscriptions': '新增消费订阅'
};

for (const [width, height] of [
  [1440, 930],
  [820, 1024],
  [390, 844],
  [320, 760]
]) {
  test('逐路由打开、检查加载和横向溢出 ' + width, async ({ entryPage: page }) => {
    test.setTimeout(240000);
    await page.setViewportSize({ width, height });
    const failures: string[] = [];
    async function inspect(path: string, componentName: string) {
      const content = page.locator('main').first();
      await expect(content).toBeVisible();
      const marker = routeContent[path] ?? landmarks[componentName];
      expect(marker, componentName).toBeTruthy();
      await expect.soft(content, path).toContainText(marker, { useInnerText: true, timeout: 5000 });
      const result = await content.evaluate((element) => {
        const root = document.documentElement;
        return {
          page: root.scrollWidth - root.clientWidth,
          workspace: element.scrollWidth - element.clientWidth,
          errors: Array.from(element.querySelectorAll('.ant-alert-error,.ant-result-error,.ant-result-404')).map((el) =>
            el.textContent?.slice(0, 90)
          ),
          first: (element as HTMLElement).innerText.slice(0, 60).replace(/\s+/g, ' ')
        };
      });
      if (path.startsWith('/login/external/')) {
        expect(result.errors).toEqual(['外部登录回调无效，请重新登录']);
      } else if (result.errors.length) failures.push(path + ' ' + JSON.stringify(result.errors));
      if (
        result.page > 1 ||
        result.workspace > 1 ||
        /页面不存在|Application Error/.test(result.first) ||
        (path !== '/forbidden' && result.first.includes('无权访问'))
      )
        failures.push(path + ' ' + JSON.stringify(result));
    }
    await inspect('/login', 'LoginPage');
    for (const org of [false, true]) {
      if (org) {
        await page.goto('/preview/prototype-hub.html');
        await page.reload();
      }
      await login(page, org ? '协作组织' : '演示租户');
      await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
      for (const { previewPath: path, title, componentName } of entries) {
        if (path === '/login' || organization.has(path) !== org) continue;
        await test.step(title + ' ' + path, async () => {
          await page.evaluate((target) => {
            location.hash = target;
          }, path);
          const target = path === '/' || path === '/dashboard' ? '/dashboard/SALES' : path;
          await expect.poll(() => new URL(page.url()).hash.slice(1)).toBe(target);
          await inspect(path, componentName);
        });
      }
    }
    expect(failures).toEqual([]);
  });
}

// Exercise the menu tree independently of direct links. In particular the Agent workspace
// combines several destinations under one sidebar entry and RBAC keeps tabs on the same URL.
for (const tenant of ['演示租户', '协作组织']) {
  const org = tenant === '协作组织';
  const title = org ? '从协作组织的运行中心逐项进入菜单' : '从业务首页和平台配置逐项进入菜单及页签';
  for (const compact of [false, true]) {
    test((compact ? '窄屏导航搜索 · ' : '') + title, async ({ entryPage: page }) => {
      test.setTimeout(180000);
      if (compact) await page.setViewportSize({ width: 360, height: 800 });
      await login(page, tenant);
      await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
      const main = page.locator('main').first();
      for (const area of areas) {
        if (area.key === 'business' && org) continue;
        if (area.key === 'platform') await enterPlatform(page, org ? '运行中心' : '平台配置');
        const menus = area.menus.filter((menu) => organization.has(menu.path) === org);
        for (const menu of menus) {
          await test.step(menu.path + ' ' + menu.label, async () => {
            const item = await openMenu(page, menu.path, compact ? 'drawerSearch' : 'tree');
            if (compact) {
              const toggle = page.getByRole('button', { name: '打开导航' });
              await toggle.click();
              const search = page.getByRole('dialog', { name: '导航' }).getByLabel('搜索导航');
              await expect(search).toHaveValue('');
              await expect(item).toHaveClass(/\bant-menu-item-selected\b/);
              await search.press('Escape');
              await expect(toggle).toBeFocused();
            } else await expect(item).toHaveClass(/\bant-menu-item-selected\b/);
            const path = menu.path === '/dashboard' ? '/dashboard/SALES' : menu.path;
            await expect.poll(() => new URL(page.url()).hash.split('?')[0].slice(1)).toBe(path);
            const entry = entries.find((item) => item.previewPath === menu.path)!;
            await expect(main).toContainText(routeContent[menu.path] ?? landmarks[entry.componentName], {
              useInnerText: true
            });
            await expect(main.locator('.ant-alert-error:visible,.ant-result-error:visible')).toHaveCount(0);
            for (const child of menu.children ?? []) {
              const tab = main.getByRole('tab', { name: child.label, exact: true });
              await tab.click();
              await expect(tab).toHaveAttribute('aria-selected', 'true');
              expect(new URL(page.url()).hash.split('?')[0].slice(1)).toBe(child.path);
            }
          });
        }
      }
    });
  }
}

test('窄屏通过键盘展开筛选、提交和重置，查询和刷新按钮读出中文名称，收起后焦点可见', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 320, height: 568 });
  const main = page.locator('main');
  const panel = main.locator('.console-filter-panel:visible');
  const trigger = panel.getByRole('button', { name: /筛选条件/ });
  for (const path of [
    '/platform/scheduled-tasks',
    '/platform/workflow-templates',
    '/platform/workflow-runs',
    '/platform/compliance',
    '/platform/async-jobs',
    '/platform/file-parsing/requests',
    '/platform/ai/invocations'
  ]) {
    await test.step(path, async () => {
      await openMenu(page, path, 'drawerSearch');
      const label = path === '/platform/workflow-templates' ? '筛选条件 · 应用共享' : '筛选条件';
      await expect(trigger).toHaveAccessibleName(label);
      await trigger.press('Space');
      await expect(trigger).toHaveAttribute('aria-expanded', 'true');
      await expect(trigger).toHaveAccessibleName(label);
      const query = panel.locator('button[type="submit"]');
      await expect(query).toBeEnabled();
      await expect.soft(query, path).toHaveAccessibleName('查询', { timeout: 1500 });
      const refresh = panel.locator('button').filter({ hasText: /^刷新$/ });
      if (await refresh.count()) await expect.soft(refresh, path).toHaveAccessibleName('刷新', { timeout: 1500 });
      // Reproduce scrolling down through a filter that is taller than the viewport.
      await query.evaluate((element) => element.scrollIntoView({ block: 'end' }));
      await query.press('Enter');
      await expect(trigger).toHaveAttribute('aria-expanded', 'false');
      await expect(trigger).toBeFocused();
      await expect(trigger).toBeInViewport({ ratio: 1 });
      await trigger.press('Enter');
      const reset = panel.getByRole('button', { name: '重置', exact: true });
      await reset.press('Enter');
      await expect(reset).toBeFocused();
      await expect(reset).toBeInViewport();
      await trigger.click();
    });
  }
});
