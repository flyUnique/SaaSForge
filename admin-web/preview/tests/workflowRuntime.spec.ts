import { expect, type Page } from '@playwright/test';
import { test, openMenu, choose } from './console';

const initial = { startInput: { schemaVersion: 1, mode: 'EMPTY', fields: [] } };
const node = (
  nodeKey: string,
  type: string,
  sortNo: number,
  settings: Record<string, unknown> = {},
  actions: string[] = []
) => ({
  nodeKey,
  nodeType: type,
  nodeName: nodeKey,
  viewCode: nodeKey,
  ownerType: 'PLATFORM',
  sortNo,
  config: settings,
  required: true,
  nextRules: {},
  actionSchema: type === 'FORM' ? { actions } : {},
  extension: {}
});
const edge = (sourceNodeKey: string, targetNodeKey: string, sourcePort: string) => ({
  edgeKey: sourceNodeKey + '-' + sourcePort,
  sourceNodeKey,
  targetNodeKey,
  sourcePort,
  inputMapping: {}
});
async function startWithNode(
  page: Page,
  nodeType: 'WAIT' | 'APPROVAL' | 'FORM',
  config: Record<string, unknown>,
  ports: string[],
  actions: string[] = []
) {
  return startGraph(
    page,
    [
      node('start', 'START', 10, initial),
      node('pending', nodeType, 20, config, actions),
      ...ports.map((port, i) => node('end_' + port, 'END', 30 + i))
    ],
    [edge('start', 'pending', 'success'), ...ports.map((port) => edge('pending', 'end_' + port, port))]
  );
}

async function startGraph(page: Page, nodes: ReturnType<typeof node>[], edges: ReturnType<typeof edge>[]) {
  await openMenu(page, '/platform/workflow-templates');
  const main = page.locator('main');
  const payload = {
    format: 'platform.workflow-template.v2',
    flowCode: 'waiting-step',
    sourceVersion: 1,
    template: {
      metadataScope: 'APP',
      flowName: '待办核对',
      flowMode: 'GRAPH',
      nodes,
      graphDefinition: {
        edges,
        limits: {},
        designerPayload: {}
      }
    }
  };
  await main.getByText('导入模板', { exact: true }).click();
  const dialog = page.getByRole('dialog').last();
  await dialog.getByLabel('模板 JSON').fill(JSON.stringify(payload));
  await dialog.getByText('导入为草稿').click();
  await page.frameLocator('iframe[title="Coze Studio 工作流画布"]').getByText('知道了', { exact: true }).click();
  await main.getByText('发布版本', { exact: true }).click();
  await dialog.getByText('确定发布', { exact: true }).click();
  await expect(main.getByText('保存草稿', { exact: true })).toBeHidden();
  await main.getByRole('button', { name: '返回', exact: true }).click();
  await main
    .locator('tr[data-row-key]')
    .filter({ hasText: 'waiting-step' })
    .getByText('启动工作流', { exact: true })
    .click();
  await dialog.getByText('检查版本', { exact: true }).click();
  await dialog.getByText('确认启动', { exact: true }).click();
  await dialog.getByText('确定启动', { exact: true }).click();
  await dialog.getByText('查看运行详情', { exact: true }).click();
  await expect(page).toHaveURL(/workflow-runs\/27\/runtime/);
  return main;
}

test('全部同意时一票通过仍等待其他审批人，本人不能重复投票', async ({ consolePage: page }) => {
  const main = await startWithNode(
    page,
    'APPROVAL',
    {
      policy: { mode: 'ALL_APPROVE' },
      assigneePolicy: { userIds: ['1001', '1002'] },
      deadline: { mode: 'RELATIVE', seconds: 3600 }
    },
    ['approved', 'rejected']
  );
  await expect(main).toContainText('等待审批人处理');
  await main.getByLabel('审批意见').fill('已核对，等待复审');
  await main.getByText('同意', { exact: true }).click();
  await expect(main).toContainText('当前账号无可执行审批动作');
  await main.getByText('刷新', { exact: true }).click();
  await expect(main.getByLabel('审批意见')).toBeHidden();
  await main.getByText('查看节点详情', { exact: true }).click();
  await expect(main).toContainText('全部同意');
  await expect(main).toContainText('已投票 1/2 · 同意 1/2');
  await expect(main).toContainText('SYS_USER:1002');
  await expect(main).toContainText('APPROVAL_DECISION_RECORDED');
  await expect(main).not.toContainText('RUN_COMPLETED');
});

test('延时等待只在到期后推进，重复刷新不会生成第二次结束事件', async ({ consolePage: page }) => {
  const now = Date.now();
  await page.clock.setFixedTime(now);
  const main = await startWithNode(page, 'WAIT', { wait: { mode: 'DELAY', delaySeconds: 60 } }, ['success']);
  await expect(main).toContainText('等待设定时间到达');
  await expect(main).toContainText('下次自动处理');
  await page.clock.setFixedTime(now + 59000);
  await main.getByText('刷新', { exact: true }).click();
  await expect(main).toContainText('等待设定时间到达');
  await page.clock.setFixedTime(now + 61000);
  await main.getByText('刷新', { exact: true }).click();
  await expect(main).toContainText('流程已完成');
  await main.getByText('刷新', { exact: true }).click();
  await main.getByText('流程进度', { exact: true }).click();
  await main.getByText('执行详情', { exact: true }).nth(1).click();
  await expect(main.getByText(/#\d+ RUN_COMPLETED/)).toHaveCount(1);
});

test('外部回执未到时保持等待，超时仅走已配置的超时端口', async ({ consolePage: page }) => {
  const now = Date.now();
  await page.clock.setFixedTime(now);
  const main = await startWithNode(
    page,
    'WAIT',
    {
      wait: {
        mode: 'SIGNAL',
        signalType: 'document.ready',
        inputSchema: { type: 'object' },
        timeoutSeconds: 60,
        timeoutPort: 'timeout'
      }
    },
    ['success', 'timeout']
  );
  await expect(main).toContainText('等待外部回执或表单提交');
  await expect(main.getByText('提交表单', { exact: true })).toBeHidden();
  await page.clock.setFixedTime(now + 61000);
  await main.getByText('刷新', { exact: true }).click();
  await expect(main).toContainText('流程已完成');
  await main.getByText('流程进度', { exact: true }).click();
  await main.getByText('执行详情', { exact: true }).nth(1).click();
  await expect(main).toContainText('timeout');
  await expect(main).toContainText('TIMED_OUT');
});
test('审批过期后展示超时记录并停用决策，未配置超时出口时保留失败原因', async ({ consolePage: page }) => {
  const now = Date.now();
  await page.clock.setFixedTime(now);
  const main = await startWithNode(
    page,
    'APPROVAL',
    {
      policy: { mode: 'FIRST_DECISION' },
      assigneePolicy: { userIds: ['1001'] },
      deadline: { mode: 'RELATIVE', seconds: 60 }
    },
    ['approved', 'rejected']
  );
  await expect(main.getByLabel('审批意见')).toBeVisible();
  await page.clock.setFixedTime(now + 61000);
  await main.getByText('刷新', { exact: true }).click();
  await expect(main).toContainText('处理失败，请查看异常环节');
  await expect(main.getByLabel('审批意见')).toBeHidden();
  await main.getByText('查看节点详情', { exact: true }).click();
  await expect(main).toContainText('TIMED_OUT');
  await expect(main).toContainText('APPROVAL_TIMED_OUT');
});

const formConfig = {
  form: { schemaVersion: 1, fields: [{ key: 'remark', label: '补充说明', type: 'TEXT', required: true }] }
};

test('仅允许提交的表单不提供草稿，重新加载可继续编辑或确认舍弃', async ({ consolePage: page }) => {
  const main = await startWithNode(page, 'FORM', formConfig, ['success'], ['SUBMIT']);
  const field = main.getByLabel('补充说明');
  await field.fill('未提交的申请');
  await expect(main.getByText('保存草稿', { exact: true })).toBeHidden();
  const reload = main.getByText('重新加载表单', { exact: true });
  const dialog = page.getByRole('dialog').last();
  await reload.click();
  await dialog.getByText('继续编辑', { exact: true }).click();
  await expect(field).toHaveValue('未提交的申请');
  await reload.click();
  await dialog.getByText('重新加载', { exact: true }).click();
  await expect(field).toHaveValue('');
  await field.fill('最终申请');
  await main.getByText('提交表单', { exact: true }).click();
  await expect(main).toContainText('流程已完成');
  await main.getByText('流程进度', { exact: true }).click();
  await main.getByText('执行详情', { exact: true }).nth(2).click();
  await expect(main).toContainText('此结束路径的输出');
  await expect(main).toContainText('最终申请');
  await expect(main).not.toContainText('未提交的申请');
});
test('没有允许动作的表单只读，不能保存、提交或编辑字段', async ({ consolePage: page }) => {
  const main = await startWithNode(page, 'FORM', formConfig, ['success']);
  await expect(main.getByLabel('补充说明')).toBeDisabled();
  await expect(main).toContainText('当前表单只读');
  await expect(main.getByText('保存草稿', { exact: true })).toBeHidden();
  await expect(main.getByText('提交表单', { exact: true })).toBeHidden();
});

for (const mode of ['ALL', 'ANY', 'N_OF'] as const) {
  test('并行分支按 ' + mode + ' 汇聚，分批到达和连续刷新只生成一个后续节点', async ({ consolePage: page }) => {
    const now = Date.now();
    await page.clock.setFixedTime(now);
    const names = mode === 'N_OF' ? ['east', 'west', 'south'] : ['east', 'west'];
    const branches = names.map((portKey) => ({ portKey, label: portKey }));
    const main = await startGraph(
      page,
      [
        node('start', 'START', 10, initial),
        node('split', 'FORK', 20, { branches }),
        ...names.map((name, i) => node(name, 'WAIT', 30 + i, { wait: { mode: 'DELAY', delaySeconds: 60 * (i + 1) } })),
        node('merge', 'JOIN', 40, mode === 'N_OF' ? { joinMode: mode, requiredArrivals: 2 } : { joinMode: mode }),
        node('end', 'END', 50)
      ],
      [
        edge('start', 'split', 'success'),
        ...names.flatMap((name) => [edge('split', name, name), edge(name, 'merge', 'success')]),
        edge('merge', 'end', 'success')
      ]
    );
    const waiting = main.getByRole('region', { name: '等待' }).getByText('查看节点详情', { exact: true });
    await expect(waiting).toHaveCount(names.length);
    const refresh = main.getByText('刷新', { exact: true });
    const progress = main.getByRole('tab', { name: '流程进度' });
    const details = main.getByText('执行详情', { exact: true });
    const required = mode === 'ANY' ? 1 : 2;
    for (let i = 1; i <= names.length; i++) {
      await page.clock.setFixedTime(now + 60000 * i + 1000);
      await refresh.click();
      await expect(waiting).toHaveCount(names.length - i);
      await refresh.click();
      await progress.click();
      await expect(details).toHaveCount(2 + names.length + (i >= required ? 2 : 0));
      await main.getByRole('tab', { name: '办理内容' }).click();
    }
    await expect(main).toContainText('流程已完成');
    await progress.click();
    await details.nth(1).click();
    await expect(main).toContainText('冻结动态分支');
    await expect(main.getByText('split-east', { exact: true })).toBeVisible();
    const selection = main.getByRole('combobox', { name: '选择节点', exact: true });
    await choose(page, selection, 'merge');
    await expect(main).toContainText('冻结 JOIN 分支');
    await expect(main.getByText('required ' + required, { exact: true })).toBeVisible();
    for (const name of names) await expect(main.getByText(name + '-success', { exact: true })).toBeVisible();
    await expect(main.getByText(/#\d+ JOIN_ARRIVED$/)).toHaveCount(names.length);
    await expect(main.getByText(/#\d+ JOIN_SNAPSHOT_FROZEN$/)).toHaveCount(1);
    await expect(main.getByText(/#\d+ RUN_COMPLETED$/)).toHaveCount(1);
    await choose(page, selection, 'end');
    await expect(main).toContainText('此结束路径的输出');
    await expect(main.locator('pre').filter({ hasText: 'arrivedEdges' }).last()).toContainText(
      '"joinMode": "' + mode + '"'
    );
  });
}
