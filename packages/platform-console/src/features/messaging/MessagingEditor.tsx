import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { Card, Col, ConfigProvider, Form, Input, InputNumber, Modal, Row, Select, Space, Switch, Typography } from 'antd';
import { useEffect, useState } from 'react';
import type { BrokerType, MessagingCatalog, MessagingKind, MessagingResource, MessagingRevision, MessagingScope } from '../../entities/messaging/types';
import {
  consumerIdentity, messagingCodePattern, messagingTextError, messagingTimeoutSeconds, type MessagingTextField
} from '../../entities/messaging/settings';
import { mutateMessaging } from '../../shared/api/messagingApi';
import { ConfirmationError } from '../../shared/design/useFeedback';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { CredentialSelect } from '../credentials/CredentialSelect';
import { MessagingRevisionPicker } from './MessagingRevisionPicker';
import type { MessagingReferenceSelection } from './MessagingRevisionPicker';
type Values = { code: string; name: string; brokerType: BrokerType; endpoints: string; securityProtocol: string; authentication: string; producerGroup: string; tls: boolean; credentialKind: string; virtualHost: string; managementEndpoint?: string; timeoutSeconds: number; secretChange: string; credentialId?: string; managementCredentialId?: string; channelCode: string; topic: string; tag: string; delayLevel?: number; exchange: string; routingKey: string; publishMode: string; workerGroup: string; consumerCode: string; groupName: string; queueName: string; bindingKey: string; initialPosition: string; concurrency: number };
const names = { connections: '连接', bindings: '发送目标', subscriptions: '消费订阅' };
const codeRule = {
  required: true, pattern: messagingCodePattern, message: '请使用2–128位小写字母、数字、点、下划线或连字符'
};

function connectionFields(brokerType: BrokerType, revision?: MessagingRevision) {
  const settings = revision?.settings;
  const authenticated = brokerType === 'RABBITMQ'
    || (brokerType === 'ROCKETMQ' && settings?.credentialKind === 'ACCESS_KEY')
    || (brokerType === 'KAFKA' && settings?.securityProtocol?.startsWith('SASL_'));
  return {
    brokerType,
    securityProtocol: settings?.securityProtocol ?? 'PLAINTEXT',
    authentication: settings?.authentication ?? 'NONE',
    producerGroup: settings?.producerGroup ?? 'saasforge-publisher',
    tls: settings?.tls ?? false,
    credentialKind: settings?.credentialKind ?? 'NONE',
    virtualHost: settings?.virtualHost ?? '/',
    managementEndpoint: settings?.managementEndpoint,
    secretChange: authenticated ? (revision?.credentialConfigured ? 'KEEP' : 'BIND') : 'CLEAR',
    credentialId: undefined,
    managementCredentialId: undefined
  };
}

const options = (values: string[]) => values.map(value => ({ value, label: value }));
export function MessagingEditor({ kind, scope, resource, revision, catalog, onClose, onSaved, opener }: { opener?: HTMLElement; kind: MessagingKind; scope: MessagingScope; resource?: MessagingResource; revision?: MessagingRevision; catalog?: MessagingCatalog; onClose: () => void; onSaved: () => void }) {
  useOverlayFocusRestore(true, opener);
  const [dirty, setDirty] = useState(false);
  const [form] = Form.useForm<Values>(); const [reference, setReference] = useState<MessagingReferenceSelection>();
  const editor = useEditorInteraction({ open: true, identity: resource?.id, onClose });
  const navigation = useDraftNavigationGuard(dirty || editor.pending, undefined, { pending: editor.pending });
  const channel = Form.useWatch('channelCode', form);
  const broker = Form.useWatch('brokerType', form) ?? 'KAFKA'; const secretChange = Form.useWatch('secretChange', form); const protocol = Form.useWatch('securityProtocol', form); const rocketAuth = Form.useWatch('credentialKind', form);
  const targetBroker = kind === 'bindings' ? reference?.root.brokerType : reference?.revision.brokerType;
  const capability = catalog?.brokers.find(item => item.brokerType === broker)?.capabilities;
  const authenticated = broker === 'RABBITMQ' || (broker === 'KAFKA' && protocol?.startsWith('SASL_')) || (broker === 'ROCKETMQ' && rocketAuth === 'ACCESS_KEY');
  const managementEndpoint = Form.useWatch('managementEndpoint', form);
  const managementRequired = broker === 'RABBITMQ' && Boolean(managementEndpoint?.trim());
  const credentialLabel = broker === 'KAFKA' ? 'Kafka 认证凭据' : broker === 'ROCKETMQ' ? 'RocketMQ ACL 凭据' : 'RabbitMQ AMQP 凭据';
  const managementLabel = 'RabbitMQ 管理 API 只读凭据';
  const credentialScope = scope === 'APP' ? 'app' : 'platform';
  useEffect(() => {
    const settings = revision?.settings; const destination = revision?.destination; const consumer = revision?.consumerSettings;
    const seconds = settings ? messagingTimeoutSeconds(settings.timeout) : 5;
    form.setFieldsValue({
      code: resource?.code, name: resource?.name,
      ...connectionFields(settings?.brokerType ?? 'KAFKA', revision),
      endpoints: settings?.endpoints.join('\n'), timeoutSeconds: seconds,
      channelCode: resource?.channelCode, topic: destination?.topic, tag: destination?.tag ?? '*', delayLevel: destination?.delayLevel, exchange: destination?.exchange, routingKey: destination?.routingKey, publishMode: revision?.publishMode ?? 'RELIABLE_OUTBOX', workerGroup: revision?.workerGroup ?? resource?.workerGroup ?? '', consumerCode: consumer?.consumerCode, groupName: consumer?.groupName ?? 'workers', queueName: consumer?.queueName, bindingKey: consumer?.bindingKey, initialPosition: consumer?.initialPosition ?? 'EARLIEST', concurrency: consumer?.concurrency ?? 1 });
  }, [resource, revision, form]);
  async function save(values: Values) {
    return editor.submit(async current => {
      const common: Record<string, unknown> = { name: values.name, ...(resource ? { versionNo: resource.versionNo } : { code: values.code }) };
      if (kind === 'connections') {
        const settings = { brokerType: values.brokerType, endpoints: values.endpoints.split(/\r?\n|,/).map(value => value.trim()).filter(Boolean), timeoutSeconds: values.timeoutSeconds,
          ...(broker === 'KAFKA' ? { securityProtocol: values.securityProtocol, authentication: values.authentication } : broker === 'ROCKETMQ' ? { producerGroup: values.producerGroup, tls: values.tls, credentialKind: values.credentialKind } : { virtualHost: values.virtualHost, tls: values.tls, managementEndpoint: values.managementEndpoint?.trim() || undefined }) };
        common.settings = settings;
        common.credentials = values.secretChange === 'BIND'
          ? { change: 'BIND', credentialId: values.credentialId, ...(managementRequired ? { managementCredentialId: values.managementCredentialId } : {}) }
          : { change: values.secretChange };
      } else {
        if (!reference) { editor.setError('请选择被授权的固定修订。'); return; }
        if (kind === 'bindings') Object.assign(common, { ...(resource ? {} : { channelCode: values.channelCode }), connectionScope: reference.scope, connectionRevisionId: reference.revision.id, publishMode: values.publishMode,
          destination: targetBroker === 'RABBITMQ' ? { exchange: values.exchange, routingKey: values.routingKey } : { topic: values.topic, ...(targetBroker === 'ROCKETMQ' ? { tag: values.tag, delayLevel: values.delayLevel } : {}) } });
        else Object.assign(common, { workerGroup: values.workerGroup?.trim() || undefined, bindingScope: reference.scope, bindingRevisionId: reference.revision.id, settings: { consumerCode: values.consumerCode, concurrency: values.concurrency,
          ...(targetBroker === 'RABBITMQ' ? { queueName: values.queueName, bindingKey: values.bindingKey, initialPosition: 'NONE' } : { groupName: values.groupName, initialPosition: values.initialPosition }) } });
      }
      await mutateMessaging(kind, scope, resource?.id, 'save', common);
      if (current()) { editor.markClean(); form.resetFields(['credentialId', 'managementCredentialId']); onSaved(); }
    }, form);
  }
  const field = (name: MessagingTextField | 'managementEndpoint' | 'groupName' | 'queueName', label: string) => {
    return (
      <Form.Item name={name} label={label} rules={[
        { required: name !== 'managementEndpoint', whitespace: true, message: `请填写${label}` },
        {
          validator: async (_, value?: string) => {
            if (!value?.trim() || name === 'managementEndpoint') return;
            if (name === 'groupName' || name === 'queueName') {
              consumerIdentity(value, resource);
              return;
            }
            const error = messagingTextError(name, value, label);
            if (error) throw new Error(error);
          }
        }
      ]}>
        <Input aria-label={label} />
      </Form.Item>
    );
  };
  return <>{navigation.hasRouter && <DraftRouteGuard blocked={dirty || editor.pending} pending={editor.pending} />}<Modal open title={resource ? `新增修订 · ${resource.name}` : `新增${names[kind]}`} aria-label={resource ? `新增修订 · ${resource.name}` : `新增${names[kind]}`} width={736} style={{ maxWidth: 'calc(100vw - 24px)' }} onCancel={() => void editor.close()} onOk={() => form.submit()} okText="保存草稿" cancelText="取消" confirmLoading={editor.pending} maskClosable={!editor.pending} keyboard={!editor.pending} closable={!editor.pending} cancelButtonProps={{ disabled: editor.pending }} destroyOnHidden>
    <ConfigProvider theme={{ components: { Form: { itemMarginBottom: 12 } } }}>
      <Form form={form} layout="vertical" disabled={editor.pending} onValuesChange={() => { editor.markDirty(); setDirty(true); }} onFinish={save} scrollToFirstError={{ focus: true }}>
        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          <Typography.Text type="secondary">保存只生成不可变修订。检查后请在详情中显式激活。</Typography.Text>
          {!editor.pending && editor.error && <ConfirmationError message={editor.error} />}
          <Card title="基本信息" size="small">
            <Row gutter={12}>
              <Col xs={24} sm={12}>
                <Form.Item name="code" label="配置编码" rules={[codeRule]}>
                  <Input aria-label="配置编码" disabled={Boolean(resource) || editor.pending} />
                </Form.Item>
              </Col>
              <Col xs={24} sm={12}>{field('name', '显示名称')}</Col>
            </Row>
          </Card>
          {kind === 'connections' ? <>
            <Card title="Broker 连接" size="small">
              <Row gutter={12}>
                <Col xs={24} sm={12}>
                  <Form.Item name="brokerType" label="Broker 类型"><Select aria-label="Broker 类型" disabled={Boolean(resource) || editor.pending} options={options(['KAFKA', 'ROCKETMQ', 'RABBITMQ'])} onChange={value => form.setFieldsValue(connectionFields(value))} /></Form.Item>
                </Col>
                <Col xs={24} sm={12}>
                  <Form.Item name="timeoutSeconds" label="超时（秒）" extra="新修订使用 1–300 的整数秒。" rules={[{ required: true, type: 'integer', min: 1, max: 300, message: '请选择 1–300 的整数秒' }]}>
                    <InputNumber aria-label="超时（秒）" style={{ width: '100%' }} />
                  </Form.Item>
                </Col>
              </Row>
              <Form.Item name="endpoints" label="连接地址" extra="每行一个 host:port" rules={[{ required: true, message: '请输入连接地址' }]}><Input.TextArea aria-label="连接地址" autoSize={{ minRows: 2, maxRows: 5 }} /></Form.Item>
            </Card>
            <Card title="安全与凭据" size="small">
              <Row gutter={12}>
                {broker === 'KAFKA' ? <>
                  <Col xs={24} sm={12}><Form.Item name="securityProtocol" label="安全协议"><Select aria-label="安全协议" options={options(['PLAINTEXT', 'SSL', 'SASL_PLAINTEXT', 'SASL_SSL'])} onChange={value => { const sasl = value.startsWith('SASL_'); form.setFieldsValue({ authentication: sasl ? 'PLAIN' : 'NONE', secretChange: sasl ? 'BIND' : 'CLEAR', credentialId: undefined }); }} /></Form.Item></Col>
                  <Col xs={24} sm={12}><Form.Item name="authentication" label="认证方式"><Select aria-label="认证方式" options={options(protocol?.startsWith('SASL_') ? (capability?.authenticationModes.filter(value => value !== 'NONE') ?? ['PLAIN', 'SCRAM-SHA-256', 'SCRAM-SHA-512']) : ['NONE'])} onChange={value => form.setFieldsValue({ secretChange: value === 'NONE' ? 'CLEAR' : 'BIND', credentialId: undefined })} /></Form.Item></Col>
                </> : broker === 'ROCKETMQ' ? <>
                  <Col xs={24} sm={12}>
                    <Form.Item name="producerGroup" label="生产者组" rules={[codeRule]}>
                      <Input aria-label="生产者组" />
                    </Form.Item>
                  </Col>
                  <Col xs={24} sm={12}><Form.Item name="credentialKind" label="认证方式"><Select aria-label="认证方式" options={options(['NONE', 'ACCESS_KEY'])} onChange={value => form.setFieldsValue({ secretChange: value === 'ACCESS_KEY' ? 'BIND' : 'CLEAR', credentialId: undefined })} /></Form.Item></Col>
                </> : <>
                  <Col xs={24} sm={12}>{field('virtualHost', 'Virtual Host')}</Col>
                  <Col xs={24} sm={12}>{field('managementEndpoint', '管理 API 地址')}</Col>
                  <Col span={24}><Typography.Paragraph type="secondary">消费订阅需要只读 Binding 校验。请配置管理 API 地址和受授权凭据。</Typography.Paragraph></Col>
                </>}
                {broker !== 'KAFKA' && <Col xs={24} sm={12}><Form.Item name="tls" label="TLS" valuePropName="checked" extra={broker === 'ROCKETMQ' ? 'RocketMQ 客户端暂不支持每连接独立 TLS，服务端会拒绝开启。' : '使用 JVM 信任库并校验主机名。'}><Switch aria-label="TLS" disabled={broker === 'ROCKETMQ' || editor.pending} /></Form.Item></Col>}
                <Col xs={24} sm={12}><Form.Item name="secretChange" label="凭据更新"><Select aria-label="凭据更新" options={[
                  ...(authenticated && resource && revision?.credentialConfigured ? [{ value: 'KEEP', label: '保持现有凭据' }] : []),
                  ...(authenticated ? [{ value: 'BIND', label: '选择通用凭据' }] : [{ value: 'CLEAR', label: '无认证凭据' }]),
                ]} onChange={() => form.setFieldsValue({ credentialId: undefined, managementCredentialId: undefined })} /></Form.Item></Col>
                {secretChange === 'BIND' && <Col xs={24} sm={12}><Form.Item name="credentialId" label={credentialLabel} preserve={false} rules={[{ required: true, message: `请选择${credentialLabel}` }]}><CredentialSelect scope={credentialScope} kinds={[broker === 'ROCKETMQ' ? 'ROCKETMQ_ACL' : 'USERNAME_PASSWORD']} label={credentialLabel} /></Form.Item></Col>}
                {secretChange === 'BIND' && managementRequired && <Col xs={24} sm={12}><Form.Item name="managementCredentialId" label={managementLabel} preserve={false} rules={[{ required: true, message: `请选择${managementLabel}` }]}><CredentialSelect scope={credentialScope} kinds={['USERNAME_PASSWORD']} label={managementLabel} /></Form.Item></Col>}
              </Row>
            </Card>
          </> : <>
            <Card title={kind === 'bindings' ? '连接修订' : '发送目标修订'} size="small">
              {revision && <Typography.Paragraph type="secondary">当前引用修订：{revision.connection?.revisionId ?? revision.binding?.revisionId}。新增修订请重新选择目标。</Typography.Paragraph>}
              <MessagingRevisionPicker kind={kind === 'bindings' ? 'connections' : 'bindings'} owner={scope} onChange={value => { setReference(value); editor.markDirty(); setDirty(true); form.resetFields(['consumerCode']); }} />
            </Card>
            <Card title={kind === 'bindings' ? '投递设置' : '消费设置'} size="small">
              <Row gutter={12}>
                {kind === 'bindings' ? <>
                  <Col xs={24} sm={12}><Form.Item name="channelCode" label="逻辑通道" rules={[{ required: true }]}><Select aria-label="逻辑通道" disabled={Boolean(resource) || editor.pending} onChange={value => { if (catalog?.channels.find(item => item.code === value)?.reliableRequired !== false) form.setFieldValue('publishMode', 'RELIABLE_OUTBOX'); }} placeholder="选择 Java 注册通道" options={catalog?.channels.map(item => ({ value: item.code, label: item.code }))} /></Form.Item></Col>
                  <Col xs={24} sm={12}><Form.Item name="publishMode" label="投递模式"><Select aria-label="投递模式" options={options(['RELIABLE_OUTBOX', ...(catalog?.channels.find(item => item.code === channel)?.reliableRequired === false ? ['DIRECT'] : [])])} /></Form.Item></Col>
                  {targetBroker === 'RABBITMQ' ? <>
                    <Col xs={24} sm={12}>{field('exchange', 'Exchange')}</Col>
                    <Col xs={24} sm={12}>{field('routingKey', 'Routing Key')}</Col>
                  </> : <>
                    <Col xs={24} sm={12}>{field('topic', 'Topic')}</Col>
                    {targetBroker === 'ROCKETMQ' && <>
                      <Col xs={24} sm={12}>{field('tag', 'Tag')}</Col>
                      <Col xs={24} sm={12}>
                        <Form.Item
                          name="delayLevel"
                          label="延迟级别"
                          rules={[{ type: 'integer', min: 0, max: 18, message: '请输入 0–18 的整数' }]}
                        >
                          <InputNumber aria-label="延迟级别" style={{ width: '100%' }} />
                        </Form.Item>
                      </Col>
                    </>}
                  </>}
                </> : <>
                  <Col xs={24} sm={12}>
                    <Form.Item
                      name="workerGroup"
                      label="执行节点组"
                      rules={[{ ...codeRule, required: false, transform: (value?: string) => value?.trim() }]}
                    >
                      <Input aria-label="执行节点组" placeholder={resource ? '留空沿用已有分组' : '留空使用 default'} />
                    </Form.Item>
                  </Col>
                  <Col xs={24} sm={12}><Form.Item name="consumerCode" label="消费者处理器" rules={[{ required: true }]}><Select aria-label="消费者处理器" placeholder="选择已注册处理器" options={catalog?.consumers.filter(item => item.channelCode === reference?.root.channelCode).map(item => ({ value: item.consumerCode, label: item.consumerCode }))} /></Form.Item></Col>
                  {targetBroker === 'RABBITMQ' ? <>
                    <Col xs={24} sm={12}>{field('queueName', 'Queue')}</Col>
                    <Col xs={24} sm={12}>{field('bindingKey', 'Binding Key')}</Col>
                  </> : <>
                    <Col xs={24} sm={12}>{field('groupName', '消费组')}</Col>
                    <Col xs={24} sm={12}><Form.Item name="initialPosition" label="初始位置"><Select aria-label="初始位置" options={options(['EARLIEST', 'LATEST'])} /></Form.Item></Col>
                  </>}
                  <Col xs={24} sm={12}>
                    <Form.Item
                      name="concurrency"
                      label="并发数"
                      rules={[{ required: true, type: 'integer', min: 1, max: 64, message: '请输入 1–64 的整数' }]}
                    >
                      <InputNumber aria-label="并发数" style={{ width: '100%' }} />
                    </Form.Item>
                  </Col>
                </>}
              </Row>
            </Card>
          </>}
        </Space>
      </Form>
    </ConfigProvider>
  </Modal></>;
}
