import { App } from 'antd';
import { cleanup, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { MessagingEditor } from './MessagingEditor';
import { mutateMessaging } from '../../shared/api/messagingApi';
vi.mock('../credentials/CredentialSelect', () => ({
  CredentialSelect: ({ label, scope, kinds, onChange }: { label: string; scope: string; kinds: string[]; onChange: (id: string) => void }) =>
    <button type="button" onClick={() => onChange(label.includes('管理 API') ? '6002' : '6001')}>{label} · {scope} · {kinds.join(',')}</button>,
}));
vi.mock('./MessagingRevisionPicker', () => ({ MessagingRevisionPicker: () => null }));
vi.mock('../../shared/api/messagingApi', () => ({ mutateMessaging: vi.fn() }));
afterEach(() => { cleanup(); vi.clearAllMocks(); });
it('offers direct delivery only for an eligible channel and restores reliable mode on channel change', async () => {
  const user = userEvent.setup();
  render(<App><MessagingEditor kind="bindings" scope="APP" catalog={{ channels: [{ code: 'async-job', reliableRequired: true }, { code: 'domain-event', reliableRequired: false }], consumers: [], brokers: [] }} onClose={() => {}} onSaved={() => {}} /></App>);
  const dialog = screen.getByRole('dialog', { name: '新增发送目标' });
  await user.click(within(dialog).getByRole('combobox', { name: '逻辑通道' }));
  await user.click(await screen.findByTitle('domain-event'));
  await user.click(within(dialog).getByRole('combobox', { name: '投递模式' }));
  await user.click(await screen.findByTitle('DIRECT'));
  await user.click(within(dialog).getByRole('combobox', { name: '逻辑通道' }));
  await user.click(await screen.findByTitle('async-job'));
  expect(within(dialog).getByText('RELIABLE_OUTBOX')).toBeInTheDocument();
  expect(within(dialog).queryByText('DIRECT')).not.toBeInTheDocument();
});

it('saves a revision of a valid128-character API-created configuration', async () => {
  const user = userEvent.setup(); const saved = vi.fn();
  vi.mocked(mutateMessaging).mockResolvedValue({ id: '301', owner: { scope: 'APP', appId: '11' }, code: 'a'.repeat(128), name: 'Long', status: 'ACTIVE', latestRevisionNo: '1', versionNo: '1' });
  render(<App><MessagingEditor kind="connections" scope="APP" resource={{ id: '301', owner: { scope: 'APP', appId: '11' }, code: 'a'.repeat(128), name: 'Long', brokerType: 'KAFKA', status: 'ACTIVE', latestRevisionNo: '1', versionNo: '1' }}
    revision={{ id: '302', owner: { scope: 'APP', appId: '11' }, revisionNo: '1', changedBy: '1001', createdAt: '2026-11-06T00:00:00Z', settings: { brokerType: 'KAFKA', endpoints: ['host:9092'], timeout: 'PT3S', authentication: 'NONE', securityProtocol: 'PLAINTEXT' } }} onClose={() => {}} onSaved={saved} /></App>);
  await user.click(screen.getByRole('button', { name: /保存草稿/ }));
  await vi.waitFor(() => expect(saved).toHaveBeenCalledOnce());
});
it.each(['A-cluster', 'a', 'a'.repeat(129)])('rejects invalid configuration code %s before submission', async code => {
  const user = userEvent.setup();
  render(<App><MessagingEditor kind="connections" scope="APP" onClose={() => {}} onSaved={() => {}} /></App>);
  await user.type(screen.getByRole('textbox', { name: '配置编码' }), code);
  await user.type(screen.getByRole('textbox', { name: '显示名称' }), 'Cluster');
  await user.type(screen.getByRole('textbox', { name: '连接地址' }), 'host:9092');
  await user.click(screen.getByRole('button', { name: /保存草稿/ }));
  expect(await screen.findByText('请使用2–128位小写字母、数字、点、下划线或连字符')).toBeInTheDocument();
  expect(mutateMessaging).not.toHaveBeenCalled();
});

it.each([['APP', 'app'], ['GLOBAL', 'platform']] as const)('saves an exact %s Kafka credential reference', async (scope, credentialScope) => {
  const user = userEvent.setup(); const saved = vi.fn();
  vi.mocked(mutateMessaging).mockResolvedValue({
    id: '301', owner: { scope }, code: 'kafka-auth', name: 'Kafka', status: 'DISABLED', latestRevisionNo: '1', versionNo: '0',
  });
  render(<App><MessagingEditor kind="connections" scope={scope} onClose={() => {}} onSaved={saved} /></App>);
  await user.type(screen.getByRole('textbox', { name: '配置编码' }), 'kafka-auth');
  await user.type(screen.getByRole('textbox', { name: '显示名称' }), 'Kafka');
  await user.type(screen.getByRole('textbox', { name: '连接地址' }), 'host:9092');
  await user.click(screen.getByRole('combobox', { name: '安全协议' }));
  await user.click(await screen.findByTitle('SASL_SSL'));
  const picker = screen.getByRole('button', { name: `Kafka 认证凭据 · ${credentialScope} · USERNAME_PASSWORD` });
  await user.click(picker);
  expect(screen.queryByLabelText('密码')).not.toBeInTheDocument();
  await user.click(screen.getByRole('button', { name: /保存草稿/ }));
  await vi.waitFor(() => expect(saved).toHaveBeenCalledOnce());
  expect(mutateMessaging).toHaveBeenCalledWith('connections', scope, undefined, 'save', expect.objectContaining({
    credentials: { change: 'BIND', credentialId: '6001' },
  }));
});

it('saves distinct RabbitMQ AMQP and management references without secret fields', async () => {
  const user = userEvent.setup();
  render(<App><MessagingEditor kind="connections" scope="APP" onClose={() => {}} onSaved={() => {}} /></App>);
  await user.click(screen.getByRole('combobox', { name: 'Broker 类型' }));
  await user.click(await screen.findByTitle('RABBITMQ'));
  await user.type(screen.getByRole('textbox', { name: '配置编码' }), 'rabbit-auth');
  await user.type(screen.getByRole('textbox', { name: '显示名称' }), 'Rabbit');
  await user.type(screen.getByRole('textbox', { name: '连接地址' }), 'rabbit:5672');
  await user.type(screen.getByRole('textbox', { name: '管理 API 地址' }), 'http://rabbit:15672');
  await user.click(screen.getByRole('button', { name: 'RabbitMQ AMQP 凭据 · app · USERNAME_PASSWORD' }));
  await user.click(screen.getByRole('button', { name: /保存草稿/ }));
  expect(await screen.findByText('请选择RabbitMQ 管理 API 只读凭据')).toBeInTheDocument();
  expect(mutateMessaging).not.toHaveBeenCalled();
  await user.click(screen.getByRole('button', { name: 'RabbitMQ 管理 API 只读凭据 · app · USERNAME_PASSWORD' }));
  await user.click(screen.getByRole('button', { name: /保存草稿/ }));
  await vi.waitFor(() => expect(mutateMessaging).toHaveBeenCalledWith('connections', 'APP', undefined, 'save', expect.objectContaining({
    credentials: { change: 'BIND', credentialId: '6001', managementCredentialId: '6002' },
  })));
  expect(screen.queryByLabelText('密码')).not.toBeInTheDocument();
});

it('filters platform RocketMQ ACL material by protocol and submits the reference', async () => {
  const user = userEvent.setup();
  render(<App><MessagingEditor kind="connections" scope="GLOBAL" onClose={() => {}} onSaved={() => {}} /></App>);
  await user.click(screen.getByRole('combobox', { name: 'Broker 类型' }));
  await user.click(await screen.findByTitle('ROCKETMQ'));
  await user.type(screen.getByRole('textbox', { name: '配置编码' }), 'rocket-auth');
  await user.type(screen.getByRole('textbox', { name: '显示名称' }), 'Rocket');
  await user.type(screen.getByRole('textbox', { name: '连接地址' }), 'rocket:9876');
  await user.click(screen.getByRole('combobox', { name: '认证方式' }));
  await user.click(await screen.findByTitle('ACCESS_KEY'));
  await user.click(screen.getByRole('button', { name: 'RocketMQ ACL 凭据 · platform · ROCKETMQ_ACL' }));
  await user.click(screen.getByRole('button', { name: /保存草稿/ }));
  await vi.waitFor(() => expect(mutateMessaging).toHaveBeenCalledWith('connections', 'GLOBAL', undefined, 'save', expect.objectContaining({
    credentials: { change: 'BIND', credentialId: '6001' },
  })));
  expect(screen.queryByLabelText('Secret Key')).not.toBeInTheDocument();
});
