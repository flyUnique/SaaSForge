import { expect, type Page } from '@playwright/test';
import { choose, openMenu, test } from './console';

async function workspace(page: Page) {
  await openMenu(page, '/platform/messaging');
  const main = page.locator('main');
  const drawer = page.getByRole('dialog', { name: /详情$/ });
  const editor = page.getByRole('dialog', { name: /^新增/ });
  const row = (name: string) => main.locator('tr[data-row-key]:visible').filter({ hasText: name });
  const tab = async (name: string) => main.getByText(name, { exact: true }).click();
  const open = async (name: string) => {
    await row(name).getByText('详情', { exact: true }).click();
    await expect(drawer).toBeVisible();
  };
  const close = async () => {
    await drawer.getByText('返回列表').click();
    await expect(drawer).toBeHidden();
  };
  const operate = async (name: string, approve = true) => {
    await drawer.getByRole('button', { name, exact: true }).click();
    const pop = page.locator('.ant-popover:visible');
    await pop.getByText(approve ? (name === '激活' ? '激活' : '确认') : '取消', { exact: true }).click();
    await expect(pop).toBeHidden();
  };
  const pick = (name: string, value: string) =>
    choose(page, editor.getByRole('combobox', { name, exact: true }), value);
  const reference = async (name: string, revision = '修订 1 · 当前激活') => {
    await pick('引用资源', name);
    await pick('固定修订', revision);
  };
  const save = () => editor.getByText('保存草稿', { exact: true }).click();
  return { main, row, tab, drawer, editor, open, close, operate, pick, reference, save };
}

test('消息队列停用连接后，活动引用阻止归档，刷新仍可重新激活', async ({ consolePage: page }) => {
  const { open, drawer, operate, close, row } = await workspace(page);
  await open('应用事件集群');
  await expect(drawer).toContainText('活动订阅：1');
  await operate('停用', false);
  await expect(drawer).toContainText('期望状态启用');
  await operate('停用');
  await expect(drawer).toContainText('期望状态停用');
  await operate('归档');
  await expect(drawer).toContainText('配置操作失败');
  await drawer.getByRole('button', { name: '刷新详情', exact: true }).first().click();
  await expect(drawer).toContainText('期望状态停用');
  await operate('激活');
  await expect(drawer).toContainText('期望状态启用');
  await close();
  await expect(row('应用事件集群')).toContainText('启用');
});

test('新增消费订阅检查范围和初始位置，修订不可改变消费组，修正后按节点组激活', async ({ consolePage: page }) => {
  const { tab, drawer, editor, row, open, close, operate, pick, reference, save } = await workspace(page);
  await tab('消费订阅');
  await tab('新增消费订阅');
  await editor.getByLabel('配置编码').fill('document-consumer');
  await editor.getByLabel('显示名称').fill('资料消费');
  await pick('引用范围', '全局');
  await reference('全局任务投递 (job-target)');
  await pick('消费者处理器', 'job-worker');
  await editor.getByLabel('消费组').fill('docs');
  await save();
  await expect(editor).toContainText('保存失败，输入已保留');
  await expect(editor.getByLabel('消费组')).toHaveValue('docs');
  await pick('引用范围', '当前应用');
  await reference('应用任务投递 (job-target)');
  await pick('消费者处理器', 'job-worker');
  await pick('初始位置', 'LATEST');
  await save();
  await expect(editor).toContainText('保存失败，输入已保留');
  await expect(editor).toContainText('LATEST');
  await pick('初始位置', 'EARLIEST');
  await save();
  await expect(editor).toBeHidden();
  await expect(row('资料消费')).toContainText('尚未激活');
  await open('资料消费');
  await operate('激活');
  await expect(drawer).toContainText('期望状态启用');
  await drawer.getByText('以此新增修订', { exact: true }).click();
  await reference('应用任务投递 (job-target)');
  await pick('消费者处理器', 'job-worker');
  await expect(editor.getByLabel('消费组')).toHaveValue('docs');
  await editor.getByLabel('消费组').fill('docs-new');
  await save();
  await expect(editor).toContainText('保存失败，输入已保留');
  await expect(editor.getByLabel('消费组')).toHaveValue('docs-new');
  await editor.getByLabel('消费组').fill('docs');
  await editor.getByLabel('执行节点组').fill('west');
  await save();
  await expect(editor).toBeHidden();
  await expect(row('资料消费')).toContainText('default');
  await open('资料消费');
  await operate('激活');
  await drawer.getByText('节点观察', { exact: true }).click();
  await expect(drawer).toContainText('west');
  await expect(drawer).toContainText('RUNNING');
  await close();
  await expect(row('资料消费')).toContainText('west');
});

test('发送目标不能激活未启用过的固定修订，启用后重试成功，切换默认只影响当前范围', async ({ consolePage: page }) => {
  const { main, tab, row, drawer, editor, open, close, operate, reference, pick, save } = await workspace(page);
  await row('应用事件集群').getByText('新增修订').click();
  await editor.getByLabel('连接地址').fill('east.example.invalid:9092');
  await save();
  await expect(editor).toBeHidden();
  await tab('发送目标');
  await tab('新增发送目标');
  await editor.getByLabel('配置编码').fill('east-target');
  await editor.getByLabel('显示名称').fill('华东投递');
  await reference('应用事件集群 (events)', '修订 2 · 历史 / 草稿');
  await pick('逻辑通道', 'async-job');
  await editor.getByLabel('Topic').fill('east-jobs');
  await save();
  await expect(editor).toBeHidden();
  await expect(row('华东投递')).toContainText('尚未激活');
  await open('华东投递');
  await operate('激活');
  await expect(drawer).toContainText('配置操作失败');
  await expect(drawer).toContainText('尚未激活');
  await close();
  await tab('消息集群');
  await open('应用事件集群');
  await operate('激活');
  await expect(drawer.getByRole('row').filter({ hasText: 'east.example.invalid' })).toContainText('当前激活');
  await close();
  await tab('发送目标');
  await open('华东投递');
  await operate('激活');
  await operate('设为默认');
  await expect(drawer.getByRole('button', { name: '取消默认' })).toBeVisible();
  await drawer.getByText('动作历史', { exact: true }).click();
  await expect(drawer).toContainText('SET_DEFAULT');
  await close();
  await expect(row('华东投递')).toContainText('默认目标');
  await expect(row('应用任务投递')).not.toContainText('默认目标');
  await choose(page, main.getByRole('combobox', { name: '配置范围' }), '全局（ADMIN）');
  await expect(row('全局任务投递')).toContainText('默认目标');
  await expect(row('华东投递')).toHaveCount(0);
});

async function secureConnection(page: Page) {
  const ui = await workspace(page);
  await ui.tab('新增连接');
  await ui.editor.getByLabel('配置编码').fill('east-secure');
  await ui.editor.getByLabel('显示名称').fill('认证集群');
  await ui.editor.getByLabel('连接地址').fill('east.example.invalid:9092');
  await ui.pick('安全协议', 'SASL_SSL');
  await ui.pick('Kafka 认证凭据', '演示服务账号 · USERNAME_PASSWORD');
  await ui.save();
  await expect(ui.editor).toBeHidden();
  await expect(ui.row('认证集群')).toContainText('尚未激活');
  return ui;
}

test('新增 Kafka 连接停用其 App 凭据后，探测和激活失败，恢复凭据后可重试', async ({ consolePage: page }) => {
  const { row, open, close, drawer, operate } = await secureConnection(page);
  const changeCredential = async (status: '停用' | '启用') => {
    await openMenu(page, '/platform/credentials');
    await page.getByRole('tab', { name: 'App 凭据' }).click();
    const account = row('app-username-password');
    await account.getByText(status, { exact: true }).click();
    await page.getByText(status + '凭据', { exact: true }).click();
    await expect(account).toContainText('已' + status);
    await openMenu(page, '/platform/messaging');
    await open('认证集群');
    await drawer.getByText('测试连接', { exact: true }).click();
  };
  await changeCredential('停用');
  await expect(drawer).toContainText('连接失败（MESSAGING_CONNECTION_PROBE_FAILED）');
  await operate('激活');
  await expect(drawer).toContainText('配置操作失败');
  await expect(drawer).toContainText('尚未激活');
  await close();
  await changeCredential('启用');
  await expect(drawer).toContainText('连接成功');
  await operate('激活');
  await expect(drawer).toContainText('当前激活');
  await close();
  await expect(row('认证集群')).toContainText('启用');
});

test('消息连接修订拒绝不带端口的地址，目标变更必须重选凭据，旧修订仍可回查', async ({ consolePage: page }) => {
  const { row, editor, drawer, open, pick, save } = await secureConnection(page);
  await row('认证集群').getByText('新增修订').click();
  const endpoint = editor.getByLabel('连接地址');
  await expect(endpoint).toHaveValue('east.example.invalid:9092');
  await expect(editor).toContainText('保持现有凭据');
  await endpoint.fill('west.example.invalid');
  await save();
  await expect(editor).toContainText('保存失败，输入已保留');
  await endpoint.fill('west.example.invalid:9092');
  await save();
  await expect(editor).toContainText('保存失败，输入已保留');
  await expect(endpoint).toHaveValue('west.example.invalid:9092');
  await pick('凭据更新', '选择通用凭据');
  await pick('Kafka 认证凭据', '演示服务账号 · USERNAME_PASSWORD');
  await save();
  await expect(editor).toBeHidden();
  await open('认证集群');
  await expect(drawer).toContainText('最新修订2');
  await expect(drawer).toContainText('west.example.invalid:9092');
  await expect(drawer).toContainText('east.example.invalid:9092');
  await drawer.getByText('动作历史', { exact: true }).click();
  await expect(drawer).toContainText('SAVE_REVISION');
});

test('Kafka 凭据轮换后原修订不可继续使用，改选现行凭据创建新修订再验证', async ({ consolePage: page }) => {
  const { row, drawer, open, editor, pick, save } = await secureConnection(page);
  await openMenu(page, '/platform/credentials');
  await page.getByRole('tab', { name: 'App 凭据' }).click();
  await row('app-username-password').getByText('替换材料').click();
  const replace = page.getByRole('dialog', { name: '整体替换材料' });
  await replace.getByLabel('用户名', { exact: true }).fill('demo');
  await replace.getByLabel('密码', { exact: true }).fill('local-only');
  await replace.getByRole('button', { name: /保\s*存/ }).click();
  await expect(replace).toBeHidden();
  await openMenu(page, '/platform/messaging');
  await open('认证集群');
  await expect(drawer).toContainText('凭据：未配置');
  await drawer.getByText('测试连接', { exact: true }).click();
  await expect(drawer).toContainText('连接失败（MESSAGING_CONNECTION_PROBE_FAILED）');
  await drawer.getByText('以此新增修订').click();
  await pick('Kafka 认证凭据', '演示服务账号 · USERNAME_PASSWORD');
  await save();
  await expect(editor).toBeHidden();
  await open('认证集群');
  const latest = drawer.getByRole('row').filter({ hasText: '修订 2' });
  await expect(latest).toContainText('凭据：已配置');
  await latest.getByText('测试连接').click();
  await expect(drawer).toContainText('修订 2：连接成功');
  const old = drawer.getByRole('row').filter({ hasText: '修订 1' });
  await expect(old).toContainText('凭据：未配置');
  await old.getByText('测试连接').click();
  await expect(drawer).toContainText('修订 1：连接失败');
});

test('RabbitMQ 管理地址和 AMQP 凭据分别校验，TLS 开启后拒绝明文管理地址，修正后可回查', async ({
  consolePage: page
}) => {
  const { tab, editor, pick, save, open, drawer } = await workspace(page);
  await tab('新增连接');
  await editor.getByLabel('配置编码').fill('rabbit-test');
  await editor.getByLabel('显示名称').fill('订单队列');
  await pick('Broker 类型', 'RABBITMQ');
  await editor.getByLabel('连接地址').fill('queue.example.invalid:5671');
  await editor.getByLabel('Virtual Host').fill('/orders');
  await pick('RabbitMQ AMQP 凭据', '演示服务账号 · USERNAME_PASSWORD');
  const management = editor.getByLabel('管理 API 地址');
  await management.fill('http://queue.example.invalid:15672');
  await editor.getByRole('switch', { name: 'TLS' }).click();
  await save();
  await expect(editor).toContainText('请选择RabbitMQ 管理 API 只读凭据');
  await pick('RabbitMQ 管理 API 只读凭据', '演示服务账号 · USERNAME_PASSWORD');
  await save();
  await expect(editor).toContainText('保存失败，输入已保留');
  await management.fill('https://queue.example.invalid:15671');
  await save();
  await expect(editor).toBeHidden();
  await open('订单队列');
  await expect(drawer).toContainText('RABBITMQ');
  await drawer.getByText('以此新增修订').click();
  await expect(editor.getByLabel('Virtual Host')).toHaveValue('/orders');
  await expect(editor.getByRole('switch', { name: 'TLS' })).toBeChecked();
  await expect(editor.getByLabel('管理 API 地址')).toHaveValue('https://queue.example.invalid:15671');
  await expect(editor).toContainText('保持现有凭据');
  await editor.getByText('取消', { exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(drawer).toContainText('最新修订1');
});

test('RocketMQ 连接切换认证方式，丢弃修改不留下草稿，使用 ACL 保存并测试', async ({ consolePage: page }) => {
  const { tab, editor, row, pick, save, open, drawer } = await workspace(page);
  const newRocket = async () => {
    await tab('新增连接');
    await editor.getByLabel('配置编码').fill('rocket-test');
    await editor.getByLabel('显示名称').fill('库存队列');
    await pick('Broker 类型', 'ROCKETMQ');
    await editor.getByLabel('连接地址').fill('inventory.example.invalid:9876');
    await expect(editor.getByRole('switch', { name: 'TLS' })).toBeDisabled();
    await pick('认证方式', 'ACCESS_KEY');
    await pick('RocketMQ ACL 凭据', '演示 ROCKETMQ_ACL · ROCKETMQ_ACL');
  };
  await newRocket();
  await pick('认证方式', 'NONE');
  await expect(editor.getByRole('combobox', { name: 'RocketMQ ACL 凭据' })).toHaveCount(0);
  await editor.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(row('库存队列')).toHaveCount(0);
  await newRocket();
  await save();
  await expect(editor).toBeHidden();
  await open('库存队列');
  await expect(drawer).toContainText('ROCKETMQ');
  await expect(drawer).toContainText('凭据：已配置');
  await drawer.getByText('测试连接').click();
  await expect(drawer).toContainText('连接成功');
});

test('RabbitMQ 未配置只读管理地址时可投递，新增消费订阅不能跳过拓扑校验', async ({ consolePage: page }) => {
  const { tab, editor, pick, save, open, close, operate, reference, row } = await workspace(page);
  async function create(code: string, name: string) {
    await editor.getByLabel('配置编码').fill(code);
    await editor.getByLabel('显示名称').fill(name);
  }
  async function activate(name: string) {
    await save();
    await expect(editor).toBeHidden();
    await open(name);
    await operate('激活');
    await close();
    await expect(row(name)).toContainText('启用');
  }
  await tab('新增连接');
  await create('warehouse', '仓储集群');
  await pick('Broker 类型', 'RABBITMQ');
  await editor.getByLabel('连接地址').fill('broker.example.invalid:5672');
  await pick('RabbitMQ AMQP 凭据', '演示服务账号 · USERNAME_PASSWORD');
  await activate('仓储集群');
  await tab('发送目标');
  await tab('新增发送目标');
  await create('warehouse-route', '仓储投递');
  await reference('仓储集群 (warehouse)');
  await pick('逻辑通道', 'async-job');
  await editor.getByLabel('Exchange', { exact: true }).fill('jobs');
  await editor.getByLabel('Routing Key').fill('worker');
  await activate('仓储投递');
  await tab('消费订阅');
  await tab('新增消费订阅');
  await create('warehouse-queue', '仓储订阅');
  await reference('仓储投递 (warehouse-route)');
  await pick('消费者处理器', 'job-worker');
  await editor.getByLabel('Queue', { exact: true }).fill('worker.queue');
  await editor.getByLabel('Binding Key').fill('worker');
  await save();
  await expect(editor).toContainText('保存失败，输入已保留');
  await expect(editor.getByLabel('Queue', { exact: true })).toHaveValue('worker.queue');
  await expect(row('仓储订阅')).toHaveCount(0);
});

test('窄屏从激活历史返回列表，刷新和新增连接恢复可用名称，可继续打开和取消表单', async ({ consolePage: page }) => {
  const { main, row, drawer, editor, open, close, operate, save } = await workspace(page);
  await page.setViewportSize({ width: 450, height: 905 });
  await main.getByRole('button', { name: '切换为表格视图' }).click();
  await open('应用事件集群');
  await drawer.getByText('以此新增修订').click();
  const address = editor.getByLabel('连接地址');
  await expect(address).toHaveValue('events.example.invalid:9092');
  await address.fill('events.example.invalid:65536');
  await save();
  await expect(editor).toContainText('保存失败');
  await expect(address).toHaveValue('events.example.invalid:65536');
  await address.fill('events.example.invalid:9093');
  await save();
  await expect(editor).toBeHidden();
  await open('应用事件集群');
  await expect(drawer).toContainText('events.example.invalid:9093');
  await operate('激活');
  await expect(drawer.getByRole('row', { name: '修订 2 当前激活' })).toBeVisible();
  await drawer.getByRole('tab', { name: '动作历史' }).click();
  await expect(drawer).toContainText('SAVE_REVISION');
  await close();
  const refresh = main.getByRole('button', { name: '刷新', exact: true });
  await refresh.click();
  await expect(refresh).toBeEnabled();
  await expect(row('应用事件集群')).toContainText('启用');
  await main.getByRole('button', { name: '新增连接', exact: true }).click();
  await expect(editor.getByLabel('连接地址')).toHaveValue('');
  await editor.getByRole('button', { name: '取消', exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(main.getByRole('button', { name: '新增连接', exact: true })).toBeEnabled();
});
