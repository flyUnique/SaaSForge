import { expect, type Page } from '@playwright/test';
import { openMenu, switchTenant, test } from './console';
import { workspace } from './messagingWorkspace';
import { createCredentialCatalog } from '../mocks/credentials';
import { createMessagingCatalog } from '../mocks/messaging';
import { createNotificationMqTargets } from '../mocks/notificationTargets';
import type { Fields } from '../mocks/runtime';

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
  await page.setViewportSize({ width: 820, height: 390 });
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
  const result = drawer.getByRole('status').filter({ hasText: '修订 1' });
  await expect(result).toContainText('连接失败（MESSAGING_CONNECTION_PROBE_FAILED）');
  await expect(result).toBeInViewport({ ratio: 0.99 });
  const listPosition = await page.evaluate(() => window.scrollY);
  expect(listPosition).toBeGreaterThan(0);
  const activate = drawer.getByRole('button', { name: '激活', exact: true });
  await activate.click();
  const confirmation = page.locator('.ant-popover:visible');
  const cancel = confirmation.getByRole('button', { name: '取消' });
  await expect(cancel).toBeFocused();
  expect(await page.evaluate(() => window.scrollY)).toBe(listPosition);
  await page.keyboard.press('Escape');
  await expect(confirmation).toBeHidden();
  await expect(activate).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(cancel).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(confirmation.getByRole('button', { name: '激活' })).toBeFocused();
  await page.keyboard.press('Enter');
  const failure = drawer.getByRole('alert').filter({ hasText: '配置操作失败' });
  await expect(failure).toBeInViewport({ ratio: 0.99 });
  await expect(failure).toBeFocused();
  expect(await page.evaluate(() => window.scrollY)).toBe(listPosition);
  await page.keyboard.press('Tab');
  await expect(failure.getByRole('button', { name: '刷新详情' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(failure).toBeHidden();
  await expect(drawer).toContainText('尚未激活');
  await close();
  await expect(row('认证集群').getByRole('button', { name: '详情' })).toBeFocused();
  expect(await page.evaluate(() => window.scrollY)).toBe(listPosition);
  await changeCredential('启用');
  await expect(result).toContainText('连接成功');
  await expect(result).toBeInViewport({ ratio: 0.99 });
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

test('Kafka 修订阻止原地轮换，停用后原修订失败，换绑另一凭据只恢复新修订', async ({ consolePage: page }) => {
  const { row, drawer, open, editor, pick, save } = await secureConnection(page);
  await openMenu(page, '/platform/credentials');
  await page.getByRole('tab', { name: 'App 凭据' }).click();
  await row('app-username-password').getByText('替换材料').click();
  const replace = page.getByRole('dialog', { name: '整体替换材料' });
  await replace.getByLabel('用户名', { exact: true }).fill('demo');
  await replace.getByLabel('密码', { exact: true }).fill('local-only');
  await replace.getByRole('button', { name: /保\s*存/ }).click();
  await expect(replace).toContainText('当前材料版本仍被资源固定引用');
  await replace.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(replace).toBeHidden();
  await row('app-username-password').getByText('停用', { exact: true }).click();
  await page.getByText('停用凭据', { exact: true }).click();
  await expect(row('app-username-password')).toContainText('已停用');
  await page.getByText('创建凭据', { exact: true }).click();
  const create = page.getByRole('dialog', { name: '创建凭据' });
  await create.getByLabel('凭据编码').fill('broker-revision-next');
  await create.getByLabel('名称', { exact: true }).fill('集群备用账号');
  await create.getByLabel('用户名', { exact: true }).fill('demo');
  await create.getByLabel('密码', { exact: true }).fill('preview-only');
  await create.getByText('保存', { exact: true }).click();
  await expect(create).toBeHidden();
  await openMenu(page, '/platform/messaging');
  await open('认证集群');
  await expect(drawer).toContainText('凭据：未配置');
  await drawer.getByText('测试连接', { exact: true }).click();
  await expect(drawer).toContainText('连接失败（MESSAGING_CONNECTION_PROBE_FAILED）');
  await drawer.getByText('以此新增修订').click();
  await pick('Kafka 认证凭据', '集群备用账号 · USERNAME_PASSWORD');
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

test('切换连接类型重置旧 TLS、认证和管理字段，保留通用输入并按 RocketMQ 组名规则校验', async ({
  consolePage: page
}) => {
  const { tab, editor, pick, save, row } = await workspace(page);
  await tab('新增连接');
  await editor.getByLabel('配置编码').fill('broker-switch');
  await editor.getByLabel('显示名称').fill('切换连接验收');
  await editor.getByLabel('连接地址').fill('queue.example.invalid:9876');
  await pick('安全协议', 'SASL_SSL');
  await pick('认证方式', 'SCRAM-SHA-256');
  await pick('Kafka 认证凭据', '演示服务账号 · USERNAME_PASSWORD');
  await pick('Broker 类型', 'RABBITMQ');
  await expect(editor).not.toContainText('演示服务账号');
  await editor.getByLabel('Virtual Host').fill('/audit');
  await editor.getByLabel('管理 API 地址').fill('https://management.example.invalid');
  const tls = editor.getByRole('switch', { name: 'TLS' });
  await tls.click();
  await expect(tls).toBeChecked();
  await pick('Broker 类型', 'ROCKETMQ');
  await expect(tls).toBeDisabled();
  await expect(tls).not.toBeChecked();
  await pick('认证方式', 'ACCESS_KEY');
  await pick('RocketMQ ACL 凭据', '演示 ROCKETMQ_ACL · ROCKETMQ_ACL');
  await pick('Broker 类型', 'KAFKA');
  await expect(editor).toContainText('PLAINTEXT');
  await expect(editor).not.toContainText('SCRAM');
  await expect(editor).not.toContainText('ROCKETMQ_ACL');
  await pick('Broker 类型', 'RABBITMQ');
  await expect(editor.getByLabel('管理 API 地址')).toHaveValue('');
  await expect(editor.getByLabel('Virtual Host')).toHaveValue('/');
  await pick('Broker 类型', 'ROCKETMQ');
  await expect(editor).toContainText('无认证凭据');
  await expect(editor.getByLabel('连接地址')).toHaveValue('queue.example.invalid:9876');
  const group = editor.getByLabel('生产者组');
  await group.fill('bad group');
  await save();
  await expect(group).toBeFocused();
  await expect(editor).toContainText('请使用2–128位小写字母');
  await group.fill('queue-qa');
  await save();
  await expect(editor).toBeHidden();
  await row('切换连接验收').getByText('新增修订', { exact: true }).click();
  await expect(group).toHaveValue('queue-qa');
  await expect(tls).not.toBeChecked();
});

test('Kafka 超时不静默取整，切换认证模式需重选凭据，改用 SSL 保存的修订不带认证', async ({ consolePage: page }) => {
  const { tab, editor, drawer, open, pick, save } = await workspace(page);
  await tab('新增连接');
  await editor.getByLabel('配置编码').fill('protocol-revision');
  await editor.getByLabel('显示名称').fill('协议切换');
  await editor.getByLabel('连接地址').fill('protocol.example.invalid:9093');
  const timeout = editor.getByLabel('超时（秒）');
  for (const value of ['0', '1.5', '301']) {
    await timeout.fill(value);
    await save();
    await expect(editor).toContainText('请选择 1–300 的整数秒');
    await expect(timeout).toBeFocused();
    await expect(timeout).toHaveValue(value);
  }
  await timeout.fill('300');
  await pick('安全协议', 'SASL_SSL');
  await pick('Kafka 认证凭据', '演示服务账号 · USERNAME_PASSWORD');
  await pick('认证方式', 'SCRAM-SHA-512');
  await save();
  await expect(editor).toContainText('请选择Kafka 认证凭据');
  await pick('Kafka 认证凭据', '演示服务账号 · USERNAME_PASSWORD');
  await save();
  await expect(editor).toBeHidden();
  await open('协议切换');
  await drawer.getByText('以此新增修订').click();
  await expect(timeout).toHaveValue('300');
  await expect(editor).toContainText('保持现有凭据');
  await expect(editor).toContainText('SCRAM-SHA-512');
  await pick('安全协议', 'SSL');
  await expect(editor).toContainText('无认证凭据');
  await expect(editor).not.toContainText('SCRAM');
  await timeout.fill('1');
  await save();
  await expect(editor).toBeHidden();
  await open('协议切换');
  await expect(drawer).toContainText('最新修订2');
  await expect(drawer).toContainText('凭据：未配置');
  await expect(drawer).toContainText('凭据：已配置');
});

test('同一 App 的消息集群修订、激活与停用跨租户可回查，引用的版本仍能探测', async ({ consolePage: page }) => {
  const { row, open, drawer, operate, close } = await secureConnection(page);
  await open('认证集群');
  await operate('激活');
  await expect(drawer).toContainText('当前激活');
  await close();
  await switchTenant(page, '研发租户');
  await expect(row('认证集群')).toContainText('启用');
  await open('认证集群');
  await drawer.getByText('测试连接', { exact: true }).click();
  await expect(drawer).toContainText('连接成功');
  await operate('停用');
  await expect(row('认证集群')).toContainText('停用');
  await close();
  await switchTenant(page, '演示租户');
  await expect(row('认证集群')).toContainText('停用');
  await open('认证集群');
  await expect(drawer).toContainText('凭据：已配置');
  await drawer.getByText('测试连接', { exact: true }).click();
  await expect(drawer).toContainText('连接成功');
});

test('两应用可使用同一集群编码，凭据与修订隔离，全局配置只有一份，管理凭据失败不遗留固定引用', () => {
  const credentials = createCredentialCatalog(['71', '72']);
  const catalog = createMessagingCatalog();
  function access(appId: string) {
    const app = credentials.forApp(appId);
    const service = catalog.forApp(app);
    const account = app.app.entries.find((entry) => entry.kind === 'USERNAME_PASSWORD')!;
    const request = (path: string, body?: Fields, scope = 'APP') =>
      service.handle({
        path: '/messaging/connections' + path,
        method: body ? 'POST' : 'GET',
        body: body ?? {},
        signal: new AbortController().signal,
        headers: new Headers(),
        params: new URLSearchParams({ scope })
      });
    const create = (managementCredentialId: string) =>
      request('', {
        code: 'broker-east',
        name: '东区集群',
        credentials: { change: 'BIND', credentialId: account.id, managementCredentialId },
        settings: {
          brokerType: 'RABBITMQ',
          endpoints: ['broker.example.invalid:5671'],
          timeoutSeconds: 10,
          virtualHost: '/',
          tls: true,
          managementEndpoint: 'https://admin.example.invalid'
        }
      }) as { id: string };
    return { app, account, request, create };
  }
  const a = access('71'),
    b = access('72');
  expect(() => a.create(b.account.id)).toThrow('记录不存在');
  expect(() => a.app.app.pins.assertUnpinned(a.account)).not.toThrow();
  const one = a.create(a.account.id),
    two = b.create(b.account.id);
  expect(one).toMatchObject({ owner: { scope: 'APP', appId: '71' } });
  expect(two).toMatchObject({ owner: { scope: 'APP', appId: '72' } });
  expect(one.id).not.toBe(two.id);
  expect(() => a.app.app.pins.assertUnpinned(a.account)).toThrow('固定引用');
  expect(() => b.request('/' + one.id + '/revisions')).toThrow('记录不存在');
  expect(() => a.request('/' + two.id + '/disable', { versionNo: '1' })).toThrow('记录不存在');
  expect(access('71').request('/' + one.id + '/revisions')).toMatchObject({ items: [{ credentialConfigured: true }] });
  expect(a.request('', undefined, 'GLOBAL')).toEqual(b.request('', undefined, 'GLOBAL'));
  expect(a.request('', undefined, 'GLOBAL')).toMatchObject({ items: [{ owner: { scope: 'GLOBAL' } }] });
});

test('MQ 指定目标跟随会话权限，自动投递按应用区分默认目标和后台线程', () => {
  const credentials = createCredentialCatalog(['71', '72']);
  const catalog = createMessagingCatalog();
  const one = catalog.forApp(credentials.forApp('71'));
  const two = catalog.forApp(credentials.forApp('72'));
  const grants = new Set(['notification:message:manage']);
  const restricted = createNotificationMqTargets(one, (permission) => grants.has(permission));
  const permitted = createNotificationMqTargets(one, () => true);
  const other = createNotificationMqTargets(two, () => true);
  const params = new URLSearchParams({ selectedCode: 'job-target', pageNo: '1', pageSize: '10' });
  const target = { code: 'job-target', name: '应用任务投递', destinationLabel: 'jobs' };
  expect(restricted.options(params)).toMatchObject({
    defaultState: 'AVAILABLE',
    defaultTarget: target,
    canSelectTarget: false,
    selectedTarget: null,
    items: [],
    total: '0'
  });
  expect(restricted.planDelivery().mode).toBe('MQ');
  expect(() => restricted.planDelivery('job-target')).toThrow('没有指定 MQ 目标的使用权限');
  const expected = { canSelectTarget: true, selectedTarget: target, items: [target], total: '1' };
  expect(permitted.options(params)).toMatchObject(expected);
  grants.add('messaging:binding:use');
  expect(restricted.options(params)).toMatchObject(expected);
  expect(restricted.planDelivery('job-target').mode).toBe('MQ');
  grants.delete('notification:message:manage');
  expect(() => restricted.options(params)).toThrow('没有管理通知的权限');
  expect(() => restricted.planDelivery('job-target')).toThrow('没有管理通知的权限');

  function bindings(path = '', body?: Fields) {
    return one.handle({
      path: '/messaging/bindings' + path,
      method: body ? 'POST' : 'GET',
      body: body ?? {},
      signal: new AbortController().signal,
      headers: new Headers(),
      params: new URLSearchParams({ scope: 'APP', keyword: 'job-target' })
    });
  }
  const page = bindings() as { items: { id: string; versionNo: string }[] };
  const binding = page.items[0];
  bindings('/' + binding.id + '/clear-default', { versionNo: binding.versionNo });
  expect(permitted.options(new URLSearchParams())).toMatchObject({
    mode: 'THREAD',
    defaultTarget: null,
    defaultState: 'UNCONFIGURED'
  });
  expect(permitted.planDelivery().mode).toBe('THREAD');
  expect(permitted.planDelivery('job-target').mode).toBe('MQ');
  expect(other.options(params)).toMatchObject({ ...expected, defaultState: 'AVAILABLE' });
  expect(other.planDelivery().mode).toBe('MQ');
});

test('窄屏消息连接从底部保存时能看到失败原因，重复提交后可修正并保存', async ({ consolePage: page }) => {
  const { tab, editor, pick, save, main } = await workspace(page);
  await page.setViewportSize({ width: 320, height: 568 });
  await tab('新增连接');
  await editor.getByLabel('配置编码').fill('east-local');
  await editor.getByLabel('显示名称').fill('演示消息连接');
  const address = editor.getByLabel('连接地址');
  await address.fill('east.example.invalid');
  await pick('安全协议', 'SASL_SSL');
  await pick('Kafka 认证凭据', '演示服务账号 · USERNAME_PASSWORD');
  const error = editor.getByRole('alert').filter({ hasText: '保存失败，输入已保留' });
  for (const size of [{ width: 320, height: 568 }, { width: 568, height: 320 }]) {
    await page.setViewportSize(size);
    await editor.getByRole('combobox', { name: 'Kafka 认证凭据' }).focus();
    await save();
    await expect(error).toBeInViewport({ ratio: 0.99 });
    await expect(error).toBeFocused();
    await expect(address).toHaveValue('east.example.invalid');
  }
  await address.fill('east.example.invalid:9092');
  await save();
  await expect(editor).toBeHidden();
  await expect(main).toContainText('演示消息连接');
});
