import { expect, type Page } from '@playwright/test';
import { expectObjectTitle, test, openMenu, choose, selectMenu } from './console';
import { holdRead, interrupt } from './mockTransport';
import { initial, node, edge, importGraph } from './workflowGraph';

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
  const { main, dialog } = await importGraph(page, nodes, edges);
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
  await main.getByRole('button', { name: '执行详情：pending', exact: true }).click();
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
  await main.getByRole('button', { name: '执行详情：pending', exact: true }).click();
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
  await main.getByRole('button', { name: '执行详情：end_success', exact: true }).click();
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

async function startParallel(page: Page, names: string[], mode: 'ALL' | 'ANY' | 'N_OF') {
  const branches = names.map((portKey) => ({ portKey, label: portKey }));
  return startGraph(
    page,
    [
      node('start', 'START', 10, initial),
      node('split', 'FORK', 20, { branches }),
      ...names.map((name, i) => node(name, 'WAIT', 30 + i, { wait: { mode: 'DELAY', delaySeconds: 60 * (i + 1) } })),
      node(
        'merge',
        'JOIN',
        30 + names.length,
        mode === 'N_OF' ? { joinMode: mode, requiredArrivals: 2 } : { joinMode: mode }
      ),
      node('end', 'END', 31 + names.length)
    ],
    [
      edge('start', 'split', 'success'),
      ...names.flatMap((name) => [edge('split', name, name), edge(name, 'merge', 'success')]),
      edge('merge', 'end', 'success')
    ]
  );
}

for (const mode of ['ALL', 'ANY', 'N_OF'] as const) {
  test('并行分支按 ' + mode + ' 汇聚，分批到达和连续刷新只生成一个后续节点', async ({ consolePage: page }) => {
    const now = Date.now();
    await page.clock.setFixedTime(now);
    const names = mode === 'N_OF' ? ['east', 'west', 'south'] : ['east', 'west'];
    const main = await startParallel(page, names, mode);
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
    await main.getByRole('button', { name: '执行详情：split', exact: true }).click();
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

async function runRecords(page: Page) {
  await openMenu(page, '/platform/workflow-runs');
  const main = page.locator('main');
  const row = main
    .locator('tr[data-row-key]')
    .filter({ has: page.getByRole('button', { name: '更多操作：运行 2', exact: true }) });
  await row.getByText('查看 / 办理', { exact: true }).click();
  const tab = main.getByRole('tab', { name: '执行记录' });
  await expect(tab).toBeVisible();
  return { main, tab };
}

test('运行事件首次失败不预填记录，成功后继续核对失败保留旧事件，重试不重复', async ({ consolePage: page }) => {
  const { main, tab } = await runRecords(page);
  const events = /\/workflows\/runs\/2\/runtime\/events$/;
  const started = main.getByText(/#1 RUN_STARTED/);
  const retry = main.getByRole('button', { name: '重试加载事件' });
  await interrupt(page, events, 'send', 'GET');
  await tab.click();
  await expect(retry).toBeVisible();
  await expect(started).toHaveCount(0);
  await expect(main).toContainText('事件加载失败，请重试');
  await retry.press('Enter');
  await expect(started).toHaveCount(1);
  await expect(started).toBeFocused();
  await expect(started).toBeInViewport();
  await interrupt(page, events, 'send', 'GET');
  await main.getByRole('button', { name: '检查新事件' }).click();
  await expect(main).toContainText('事件加载失败，已有记录已保留');
  await expect(started).toHaveCount(1);
  await retry.click();
  await expect(main).not.toContainText('事件加载失败');
  const check = main.getByRole('button', { name: '检查新事件' });
  await expect(check).toBeFocused();
  await expect(check).toBeInViewport();
  await expect(started).toHaveCount(1);
});

test('运行节点明细失败只在当前节点重试，切换未执行节点时隐藏失效操作，重选后展示对应记录', async ({
  consolePage: page
}) => {
  const { main, tab } = await runRecords(page);
  await tab.click();
  const node = main.getByRole('combobox', { name: '选择节点', exact: true });
  const record = main.getByRole('combobox', { name: '选择节点运行记录' });
  const retry = main.getByRole('button', { name: '重试详情' });
  const detail = /\/workflows\/runs\/2\/runtime\/nodes\/2003$/;
  await interrupt(page, detail, 'send', 'GET');
  await choose(page, node, '审核申请');
  await expect(retry).toBeVisible();
  await choose(page, node, '审批拒绝');
  await expect(main).toContainText('该节点暂无运行记录');
  await expect(retry).toHaveCount(0);
  await expect(record).toBeDisabled();
  await interrupt(page, detail, 'send', 'GET');
  await choose(page, node, '审核申请');
  const release = await holdRead(page, detail);
  try {
    await retry.press('Enter');
    await expect(main.getByRole('status').filter({ hasText: '正在读取节点记录 2003' })).toBeVisible();
    await expect(retry).toHaveCount(0);
  } finally {
    await release();
  }
  const heading = main.getByRole('heading', { name: '节点运行详情' });
  await expect(heading).toBeFocused();
  await expect(heading).toBeInViewport();
  await expect(main).not.toContainText('正在读取节点记录 2003');
  await choose(page, record, '第 1 次 · root · 等待审批');
  await expect(main).toContainText('已投票 0/1');
  await choose(page, node, '填写申请');
  await choose(page, record, '第 1 次 · root · 已完成');
  await expect(main).toContainText('2002');
  await expect(main).not.toContainText('已投票 0/1');
});

async function openStartedHistory(page: Page) {
  const main = page.locator('main');
  await main.getByText('返回运行查询', { exact: true }).click();
  await openMenu(page, '/platform/workflow-templates');
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'waiting-step' });
  await row.getByRole('link', { name: '查看模板' }).click();
  await main.getByRole('button', { name: '检查历史运行' }).click();
  const history = page.getByRole('complementary', { name: '历史运行检查' });
  const run = history.getByRole('combobox', { name: '历史运行' });
  await run.press('ArrowDown');
  await (await selectMenu(page, run)).getByTitle(/^27 · v1 · /).click();
  await expect(history).toContainText('当前展示：运行 27 · 历史版本 v1');
  return history;
}

test('历史检查刷新运行时同步新增事件，重试和再次刷新都保留已展开的记录', async ({ consolePage: page }) => {
  const now = Date.now();
  await page.clock.setFixedTime(now);
  const main = await startWithNode(page, 'WAIT', { wait: { mode: 'DELAY', delaySeconds: 60 } }, ['success']);
  await expect(main).toContainText('等待设定时间到达');
  const history = await openStartedHistory(page);
  const first = history.getByText(/^#1 RUN_STARTED/);
  const completed = history.getByText(/^#\d+ RUN_COMPLETED/);
  const refresh = history.getByText('刷新运行', { exact: true });
  await first.click();
  await expect(history.locator('details[open]')).toHaveCount(1);
  await expect(completed).toHaveCount(0);
  await page.clock.setFixedTime(now + 61000);
  await refresh.click();
  await expect(history.getByText('COMPLETED', { exact: true })).toBeVisible();
  await expect(completed).toHaveCount(1);
  await expect(history.locator('details[open]')).toHaveCount(1);
  await interrupt(page, /\/workflows\/runs\/27\/runtime\/events$/, 'send', 'GET');
  await refresh.click();
  const retry = history.getByRole('button', { name: '重试事件' });
  await expect(retry).toBeEnabled();
  await expect(history).toContainText('已有事件已保留');
  await expect(completed).toHaveCount(1);
  await retry.click();
  await expect(retry).toHaveCount(0);
  await expect(first).toHaveCount(1);
  await expect(history.locator('details[open]')).toHaveCount(1);
  await expect(completed).toHaveCount(1);
});

test('超过五十条运行事件时，执行记录和历史检查均从上次游标重试，不重复也不漏掉最后一页', async ({
  consolePage: page
}) => {
  const now = Date.now();
  await page.clock.setFixedTime(now);
  const names = Array.from({ length: 18 }, (_, i) => 'path_' + i);
  const main = await startParallel(page, names, 'ALL');
  await expect(main).toContainText('等待设定时间到达');
  await page.clock.setFixedTime(now + 60_000 * (names.length + 1));
  await main.getByText('刷新', { exact: true }).click();
  await expect(main).toContainText('流程已完成');
  await main.getByRole('tab', { name: '执行记录' }).click();
  const events = /\/workflows\/runs\/27\/runtime\/events$/;
  for (const view of ['执行记录', '历史检查']) {
    const area = view === '执行记录' ? main : await openStartedHistory(page);
    const rows = area.getByText(/^#\d+ [A-Z_]+/);
    const more = area.getByRole('button', { name: '加载更多事件' });
    await expect(more).toBeEnabled();
    await expect(rows).toHaveCount(50);
    await interrupt(page, events, 'send', 'GET');
    await more.click();
    const retry = area.getByRole('button', { name: view === '执行记录' ? '重试加载事件' : '重试事件' });
    await expect(retry).toBeEnabled();
    await expect(rows).toHaveCount(50);
    await expect(retry).toBeFocused();
    await retry.press('Enter');
    await expect(area.getByText(/^#\d+ RUN_COMPLETED/)).toHaveCount(1);
    const firstNew = area.getByText(/^#51 /);
    await expect(firstNew).toBeFocused();
    await expect(firstNew).toBeInViewport();
    if (view === '历史检查') {
      await firstNew.press('Enter');
      await expect(area.locator('details[open] summary')).toContainText('#51 ');
    }
    await expect(more).toHaveCount(0);
    const sequence = (await rows.allTextContents()).map((text) => Number(text.match(/^#(\d+)/)?.[1]));
    expect(sequence.length).toBeGreaterThan(50);
    expect(sequence).toEqual(sequence.map((_, index) => index + 1));
  }
});

test('窄屏表单就地提示必填、长度和小数精度，保存重载后按条件显示并提交', async ({ consolePage: page }) => {
  const main = await startWithNode(
    page,
    'FORM',
    {
      form: {
        schemaVersion: 1,
        fields: [
          { key: 'reason', label: '申请说明', type: 'TEXTAREA', required: true, minLength: 3 },
          { key: 'checked', label: '已核对信息', type: 'BOOLEAN' },
          {
            key: 'amount',
            label: '金额',
            type: 'DECIMAL',
            minimum: 1,
            maximum: 500,
            decimalScale: 2,
            visibleWhen: [{ field: 'checked', operator: 'EQUALS', value: true }],
            requiredWhen: [{ field: 'checked', operator: 'EQUALS', value: true }]
          }
        ]
      }
    },
    ['success'],
    ['SAVE_DRAFT', 'SUBMIT']
  );
  await page.setViewportSize({ width: 657, height: 989 });
  const submit = main.getByRole('button', { name: '提交表单' });
  const save = main.getByRole('button', { name: '保存草稿' });
  const reason = main.getByLabel('申请说明');
  const checked = main.getByLabel('已核对信息');
  const amount = main.getByLabel('金额');
  await expect(amount).toBeHidden();
  await submit.click();
  await expect(reason).toBeFocused();
  await expect(reason).toHaveAccessibleDescription('请填写申请说明');
  await expect(reason).toHaveAttribute('aria-invalid', 'true');
  await reason.fill('补');
  await expect(reason).not.toHaveAttribute('aria-invalid', 'true');
  await expect(main.getByText('请填写申请说明')).toBeHidden();
  await save.click();
  await expect(reason).toBeFocused();
  await expect(reason).toHaveAccessibleDescription('申请说明至少填写 3 个字符');
  await reason.fill('窄屏申请说明');
  await checked.check();
  await expect(amount).toBeVisible();
  await submit.click();
  await expect(amount).toBeFocused();
  await expect(amount).toHaveAccessibleDescription('请填写金额');
  await amount.fill('100.000000000000001');
  await save.click();
  await expect(amount).toHaveAccessibleDescription('金额超出可保证的数值精度');
  await expect(amount).toHaveValue('100.000000000000001');
  await amount.fill('42.106');
  await save.click();
  await expect(amount).toHaveAccessibleDescription('金额最多保留 2 位小数');
  await expect(amount).toBeFocused();
  await expect(amount).toHaveValue('42.106');
  await checked.uncheck();
  await expect(amount).toBeHidden();
  await checked.check();
  await expect(amount).not.toHaveAttribute('aria-invalid', 'true');
  await expect(amount).toHaveValue('42.106');
  await amount.fill('42.10');
  await save.click();
  await expect(page.getByText('表单草稿已保存', { exact: true })).toBeVisible();
  await expect(save).toBeFocused();
  await reason.fill('不应保存的修改');
  const reload = main.getByRole('button', { name: '重新加载表单' });
  await reload.click();
  await page.getByRole('dialog').getByRole('button', { name: '重新加载', exact: true }).click();
  await expect(reason).toHaveValue('窄屏申请说明');
  await expect(amount).toHaveValue('42.1');
  await expect(checked).toBeChecked();
  await expect(reload).toBeFocused();
  await submit.click();
  await expect(main).toContainText('流程已完成');
});

test('下拉、复选框和对象逐项纠错，未保存时的其它选择不会被清空', async ({ consolePage: page }) => {
  const main = await startWithNode(
    page,
    'FORM',
    {
      form: {
        schemaVersion: 1,
        fields: [
          { key: 'choice', type: 'SELECT', label: '选择方式', options: ['线上', '线下'], required: true },
          { key: 'checked', type: 'BOOLEAN', label: '已核对', required: true },
          { key: 'details', type: 'JSON_OBJECT', label: '补充资料', required: true }
        ]
      }
    },
    ['success'],
    ['SUBMIT']
  );
  const submit = main.getByRole('button', { name: '提交表单' });
  await submit.click();
  const choice = main.getByRole('combobox', { name: '选择方式' });
  await expect(choice).toBeFocused();
  await expect(choice).toHaveAccessibleDescription('请填写选择方式');
  await choose(page, choice, '线上');
  await expect(choice).not.toHaveAttribute('aria-invalid', 'true');
  await submit.click();
  const checked = main.getByRole('checkbox', { name: '已核对' });
  await expect(checked).toBeFocused();
  await expect(checked).toHaveAccessibleDescription('请填写已核对');
  await page.keyboard.press('Space');
  await expect(checked).toBeChecked();
  await submit.click();
  const details = main.getByRole('group', { name: '补充资料' });
  await expect(details).toBeFocused();
  await expect(details).toHaveAccessibleDescription('请填写补充资料');
  await page.keyboard.press('Tab');
  await expect(details.getByRole('button', { name: '新增参数' })).toBeFocused();
  await expectObjectTitle(main, '补充资料', '新增参数');
  await page.keyboard.press('Enter');
  const key = details.getByLabel('补充资料键 1');
  await details.getByLabel('补充资料值 1').fill('线上核对验收');
  await expectObjectTitle(main, '补充资料', '补充资料键 1');
  await submit.click();
  await expect(key).toBeFocused();
  await expect(key).toHaveAttribute('aria-invalid', 'true');
  await key.fill('note');
  await expect(checked).toBeChecked();
  await expect(main.getByText('线上', { exact: true })).toBeVisible();
  await submit.click();
  await expect(main).toContainText('流程已完成');
  await main.getByRole('tab', { name: '流程进度' }).click();
  await main.getByRole('button', { name: '执行详情：end_success' }).click();
  await expect(main).toContainText('线上核对验收');
});

test('补充资料混合数组可逐项切换类型，保存草稿再加载仍保留布尔、数字、空值和嵌套对象', async ({
  consolePage: page
}) => {
  const main = await startWithNode(
    page,
    'FORM',
    {
      form: {
        schemaVersion: 1,
        fields: [
          {
            key: 'details',
            type: 'JSON_OBJECT',
            label: '补充资料',
            required: true,
            defaultValue: { note: '待核对', items: [7, '09', true, null, { zone: '南区', limits: [2, 4] }] }
          }
        ]
      }
    },
    ['success'],
    ['SAVE_DRAFT', 'SUBMIT']
  );
  await page.setViewportSize({ width: 657, height: 989 });
  const group = main.getByRole('group', { name: '补充资料' });
  const field = (row: string) => group.getByLabel('补充资料值 ' + row, { exact: true });
  const type = (row: string) => group.getByRole('combobox', { name: '补充资料类型 ' + row, exact: true });
  const remove = (row: string) => group.getByRole('button', { name: '删除补充资料 ' + row, exact: true });
  const save = main.getByRole('button', { name: '保存草稿' });
  await expect(field('2.1')).toHaveValue('7');
  await expect(field('2.2')).toHaveValue('09');
  await expect(field('2.4')).toHaveValue('null');
  await expect(field('2.4')).toBeDisabled();
  await expect(field('2.5.1')).toHaveValue('南区');
  const note = '已核对类型' + '，逐项检查结束路径输出'.repeat(66);
  await field('1').fill(note);
  await save.click();
  await expect(page.getByText('表单草稿已保存', { exact: true })).toBeVisible();
  await expect(save).toBeFocused();
  await choose(page, type('2.2'), '数字');
  await field('2.2').fill('数值错误');
  await save.press('Enter');
  await expect(field('2.2')).toBeFocused();
  await expect(group).toContainText('请输入数字');
  await field('2.2').fill('11');
  await choose(page, group.getByRole('combobox', { name: '补充资料值 2.3', exact: true }), 'false');
  await remove('2.5.2.1').click();
  await expect(field('2.5.2.1')).toHaveValue('4');
  await expect(field('2.5.2.1')).toBeFocused();
  await save.click();
  await expect(save).toBeFocused();
  await field('2.5.1').fill('临时修改');
  await main.getByRole('button', { name: '重新加载表单' }).click();
  await page.getByRole('dialog').getByRole('button', { name: '重新加载', exact: true }).click();
  await expect(field('2.5.1')).toHaveValue('南区');
  await expect(field('1')).toHaveValue(note);
  await expect(field('2.2')).toHaveValue('11');
  await expect(field('2.2')).toHaveAttribute('placeholder', '数字');
  await expect(group.getByRole('combobox', { name: '补充资料值 2.3', exact: true })).toBeEnabled();
  await expect(group.getByText('false', { exact: true })).toBeVisible();
  await expect(field('2.4')).toBeDisabled();
  await expect(field('2.5.2.1')).toHaveValue('4');
  await expect(field('2.5.2.2')).toHaveCount(0);
  await main.getByRole('button', { name: '提交表单' }).click();
  await expect(main).toContainText('流程已完成');
  await main.getByRole('tab', { name: '流程进度' }).click();
  await main.getByRole('button', { name: '执行详情：end_success' }).click();
  const output = main.getByRole('group', { name: '结束路径输出' });
  const expand = main.getByRole('button', { name: '展开全部结束路径输出' });
  const collapse = main.getByRole('button', { name: '收起结束路径输出' });
  await expect(output).toContainText(note);
  await expand.click();
  await expect(collapse).toBeFocused();
  await expect(output).not.toHaveAttribute('tabindex', '0');
  expect(await output.evaluate((el) => [el.scrollHeight - el.clientHeight, el.scrollWidth - el.clientWidth])).toEqual([
    0, 0
  ]);
  await collapse.press('Enter');
  await expect(expand).toBeFocused();
  await expect(output).toHaveAttribute('tabindex', '0');
  await expect(main).toContainText('已核对类型');
  await expect(main).toContainText('南区');
  await expect(main).not.toContainText('临时修改');
});

test('补充资料逐层增删、重名校验与类型切换后保存，回读不包含已删除项', async ({ consolePage: page }) => {
  const main = await startWithNode(
    page,
    'FORM',
    {
      form: {
        schemaVersion: 1,
        fields: [
          {
            key: 'details',
            type: 'JSON_OBJECT',
            label: '补充资料',
            required: true,
            defaultValue: {
              first: '待删除字段',
              region: { location: '南区', lines: [{ code: '旧编号', stock: 10, detail: { owner: '测试员' } }] }
            }
          }
        ]
      }
    },
    ['success'],
    ['SAVE_DRAFT', 'SUBMIT']
  );
  await page.setViewportSize({ width: 390, height: 844 });
  const group = main.getByRole('group', { name: '补充资料' });
  const key = (i: string) => group.getByLabel('补充资料键 ' + i, { exact: true });
  const value = (i: string) => group.getByLabel('补充资料值 ' + i, { exact: true });
  const type = (i: string) => group.getByRole('combobox', { name: '补充资料类型 ' + i, exact: true });
  const button = (name: string) => group.getByRole('button', { name, exact: true });
  const remove = async (i: string) => button('删除补充资料 ' + i).click();
  const save = main.getByRole('button', { name: '保存草稿' });
  await remove('1');
  await expect(key('1')).toHaveValue('region');
  await expect(key('1')).toBeFocused();
  await remove('1.1');
  await expect(key('1.1')).toHaveValue('lines');
  await expect(key('1.1')).toBeFocused();
  await remove('1.1.1.1');
  const child = '1.1.1.1';
  await expect(key(child)).toHaveValue('stock');
  await expect(key(child)).toBeFocused();
  await expect(key(child)).toBeInViewport();
  await key('1.1.1.2').fill('stock');
  await save.click();
  await expect(key('1.1.1.2')).toBeFocused();
  await expect(group.getByText('配置 key 不能重复', { exact: true })).toBeInViewport({ ratio: 0.99 });
  await expect(key('1.1.1.2')).toHaveAccessibleDescription('配置 key 不能重复');
  await key('1.1.1.2').fill('detail');
  await expect(key('1.1.1.2')).not.toHaveAttribute('aria-describedby', /.+/);
  await choose(page, type('1.1.1.2'), '布尔');
  await save.click();
  const choice = group.getByRole('combobox', { name: '补充资料值 1.1.1.2', exact: true });
  await expect(choice).toBeFocused();
  await expect(choice).toHaveAccessibleDescription('请选择布尔值');
  await expect(group.getByText('请选择布尔值', { exact: true })).toBeInViewport({ ratio: 0.99 });
  await choose(page, choice, 'true');
  await value(child).fill('25');
  await button('新增子参数 1.1.1').click();
  const newName = key('1.1.1.3');
  await expect(newName).toBeFocused();
  await newName.fill('zone');
  await value('1.1.1.3').fill('东区');
  await choose(page, type('1.1.1.3'), '空值');
  await expect(value('1.1.1.3')).toBeDisabled();
  await button('新增参数').click();
  await expect(key('2')).toBeFocused();
  await key('2').fill('tags');
  await choose(page, type('2'), '数组');
  await button('新增数组项 2').click();
  await expect(value('2.1')).toBeFocused();
  await value('2.1').fill('核对');
  await save.click();
  await expect(page.getByText('表单草稿已保存', { exact: true })).toBeVisible();
  await main.getByRole('button', { name: '重新加载表单' }).click();
  await expect(value(child)).toHaveValue('25');
  await expect(value('2.1')).toHaveValue('核对');
  await expect(value('1.1.1.3')).toHaveValue('null');
  await expect(key('1.1.1.2.1')).toHaveCount(0);
  await remove('1.1.1');
  await expect(button('新增数组项 1.1')).toBeFocused();
  await remove('1.1');
  await expect(button('新增子参数 1')).toBeFocused();
  await remove('1');
  await remove('1');
  await expect(button('新增参数')).toBeFocused();
  await expect(button('新增参数')).toBeInViewport();
  await expect(group).toContainText('暂无配置参数');
  await main.getByRole('button', { name: '重新加载表单' }).click();
  await page.getByRole('dialog').getByRole('button', { name: '重新加载', exact: true }).click();
  await expect(value(child)).toHaveValue('25');
  await main.getByRole('button', { name: '提交表单' }).click();
  await main.getByRole('tab', { name: '流程进度' }).click();
  await main.getByRole('button', { name: '执行详情：end_success' }).click();
  const output = main.getByRole('group', { name: '结束路径输出' });
  await expect(output).toContainText('核对');
  expect(JSON.parse(await output.innerText())).toEqual({
    details: { region: { lines: [{ stock: 25, detail: true, zone: null }] }, tags: ['核对'] }
  });
});

test('执行记录在节点重试中改选其他节点，检查事件时切走，迟到的结果不改内容或抢焦点', async ({ consolePage: page }) => {
  const { main, tab } = await runRecords(page);
  await tab.click();
  const node = main.getByRole('combobox', { name: '选择节点', exact: true });
  const detail = /\/workflows\/runs\/2\/runtime\/nodes\/2003$/;
  await interrupt(page, detail, 'send', 'GET');
  await choose(page, node, '审核申请');
  const retry = main.getByRole('button', { name: '重试详情' });
  await expect(retry).toBeVisible();
  const finishDetail = await holdRead(page, detail);
  try {
    await retry.press('Enter');
    await expect(main).toContainText('正在读取节点记录 2003');
    await choose(page, node, '填写申请');
    await expect(main).toContainText('2002');
    await expect(main).not.toContainText('正在读取节点记录');
  } finally {
    await finishDetail();
  }
  await expect(node).toBeFocused();
  const check = main.getByRole('button', { name: '检查新事件' });
  const work = main.getByRole('tab', { name: '办理内容' });
  const finishEvents = await holdRead(page, /\/workflows\/runs\/2\/runtime\/events$/);
  try {
    await check.press('Enter');
    await expect(main.getByRole('button', { name: '正在加载事件' })).toHaveAttribute('aria-busy', 'true');
    await work.click();
    await expect(work).toHaveAttribute('aria-selected', 'true');
  } finally {
    await finishEvents();
  }
  await expect(main.locator('[aria-label="检查新事件"]')).toHaveCount(1);
  await expect(work).toBeFocused();
  await tab.click();
  await expect(main).toContainText('2002');
  await expect(main).not.toContainText('已投票 0/1');
  await expect(check).toBeEnabled();
});

test('按申请审批筛选到第二页，办理返回和浏览器后退回到原行，等待期间手动切换焦点优先', async ({
  consolePage: page
}) => {
  await openMenu(page, '/platform/workflow-runs');
  const main = page.locator('main');
  const template = main.getByRole('combobox', { name: /工作流模板/ });
  await choose(page, template, '申请审批 · request-review');
  await main.getByRole('button', { name: /查询/ }).click();
  await expect(main.getByText('共 21 条', { exact: true })).toBeVisible();
  await main.getByRole('listitem', { name: '2', exact: true }).click();
  const row = main
    .getByRole('row')
    .filter({ has: page.getByRole('button', { name: '更多操作：运行 26', exact: true }) });
  const link = row.getByRole('link', { name: '查看 / 办理' });
  const back = main.getByRole('link', { name: '返回运行查询' });
  await expect(link).toBeVisible();
  const list = page.url();
  expect(list).toContain('flowCode=request-review');
  expect(list).toContain('pageNo=2');
  for (const action of ['返回链接', '浏览器后退']) {
    await link.press('Enter');
    await expect(back).toBeVisible();
    if (action === '返回链接') await back.press('Enter');
    else await page.goBack();
    await expect(page).toHaveURL(list);
    await expect(link).toBeFocused();
    await expect(link).toBeInViewport();
    await expect(main.getByText('共 21 条', { exact: true })).toBeVisible();
    await expect(main).toContainText('申请审批 · request-review');
  }
  await link.click();
  await expect(back).toBeVisible();
  const resume = await holdRead(page, /\/workflows\/runs$/);
  const id = main.getByRole('textbox', { name: /运行 ID/ });
  try {
    await back.click();
    await id.click();
    await expect(link).toHaveCount(0);
  } finally {
    await resume();
  }
  await expect(link).toBeVisible();
  await expect(id).toBeFocused();
});
