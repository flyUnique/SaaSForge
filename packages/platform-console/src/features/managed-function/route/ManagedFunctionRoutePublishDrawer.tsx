import { choiceGroupLabel } from '../../../shared/design/choiceGroupLabel';
import { useConfirmAction } from '../../../shared/design/useFeedback';
import { usePageFeedback } from '../../../shared/design/usePageFeedback';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { MinusCircleOutlined, PlusOutlined } from '@ant-design/icons';
import { Alert, Button, Card, Col, ConfigProvider, Descriptions, Form, Input, InputNumber, Row, Segmented, Select, Space, Switch, Typography } from 'antd';
import { useCallback, useEffect, useState } from 'react';

import type {
  ManagedFunctionRoute,
  ManagedFunctionPlatform,
  ManagedFunctionRouteScope,
  ManagedFunctionSessionRoutingType,
  ManagedFunctionRouteTargetPayload,
  ManagedFunctionTransport,
  PublishManagedFunctionRoutePayload
} from '../../../entities/managed-function/types';
import { ApiError } from '../../../shared/api/httpClient';
import { getManagedFunctionRoute } from '../../../shared/api/managedFunctionApi';
import {
  defaultTargetDraft,
  invocationModeOptions,
  isProviderPlatform,
  platformOptions,
  requiresEndpoint,
  routeScopeOptions,
  sessionRoutingOptions,
  transportOptions
} from './managedFunctionRouteOptions';
import { sessionKeyError, validateDirectHttpEndpoint } from './routeFieldValidation';
import { validateTimeout } from './timeoutDuration';
import { TimeoutDurationInput } from './TimeoutDurationInput';

type DrawerMode = 'create' | 'edit';

type FormValues = {
  functionCode?: string;
  metadataScope: ManagedFunctionRouteScope;
  routeConfigVersion: string;
  targets: ManagedFunctionRouteTargetPayload[];
};

type ManagedFunctionRoutePublishDrawerProps = {
  open: boolean;
  mode: DrawerMode;
  functionCode: string | null;
  canPublish: boolean;
  onClose: () => void;
  onAfterClose?: () => void;
  onRefresh: () => void | Promise<void>;
  onPublish: (
    functionCode: string,
    payload: PublishManagedFunctionRoutePayload
  ) => Promise<void>;
};

export function ManagedFunctionRoutePublishDrawer({
  open,
  mode,
  functionCode,
  canPublish,
  onClose,
  onAfterClose,
  onRefresh,
  onPublish
}: ManagedFunctionRoutePublishDrawerProps) {
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const confirmAction = useConfirmAction();
  const [form] = Form.useForm<FormValues>();
  const [loading, setLoading] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [loadError, setLoadError] = useState<string>();
  const [route, setRoute] = useState<ManagedFunctionRoute | null>(null);
  const isCreate = mode === 'create';
  const formReady = isCreate || route != null;

  const loadRoute = useCallback(async (code: string) => {
    const isCurrent = requests.begin('loadRoute');
    setLoading(true);
    setLoadError(undefined);
    try {
      const detail = await getManagedFunctionRoute(code);
      if (!isCurrent()) return;
      if (detail.functionCode !== code) throw new Error('路由 functionCode 与当前请求不一致');
      setRoute(detail);
      if (canPublish) form.setFieldsValue({
        functionCode: detail.functionCode,
        metadataScope: detail.metadataScope,
        routeConfigVersion: suggestNextVersion(detail.routeConfigVersion),
        targets: detail.targets.map((target) => ({
          code: target.code,
          platform: target.platform,
          transport: target.transport,
          invocationMode: target.invocationMode,
          weight: target.weight,
          enabled: target.enabled,
          controlPlaneProfileCode: target.controlPlaneProfileCode,
          region: target.region,
          functionName: target.functionName,
          qualifier: target.qualifier,
          endpoint: target.endpoint,
          sessionRouting: target.sessionRouting,
          timeout: target.timeout
        }))
      });
      return true;
    } catch (error) {
      if (!isCurrent()) return;
      setRoute(null);
      setLoadError(resolveErrorMessage(error, '路由详情加载失败'));
    } finally {
      if (isCurrent()) {
      setLoading(false);

      }
    }
  }, [requests, form, canPublish]);

  useEffect(() => {
    requests.invalidate('loadRoute');
    requests.invalidate('publishRoute');
    setSubmitting(false);
    if (!open) {
      return;
    }
    form.resetFields();
    setRoute(null);
    setLoadError(undefined);
    if (isCreate) {
      setLoading(false);
      form.setFieldsValue({
        functionCode: '',
        metadataScope: 'GLOBAL',
        routeConfigVersion: 'v1',
        targets: [defaultTargetDraft()]
      });
      return;
    }
    if (!functionCode) {
      return;
    }
    void loadRoute(functionCode);
    return () => { requests.invalidate('loadRoute'); requests.invalidate('publishRoute'); };
  }, [open, mode, functionCode, isCreate, form, loadRoute, requests]);

  async function confirmAndPublish() {
    if (!canPublish || !formReady) {
      return;
    }
    const isCurrent = requests.begin('publishRoute');
    const values = await form.validateFields();
    if (!isCurrent()) return;
    const nextCode = values.functionCode?.trim();
    const currentCode = (isCreate ? nextCode : functionCode)?.trim();
    if (!currentCode || !nextCode) {
      modalEditor1.reportFieldError(form, 'functionCode', '请填写 functionCode');
      return;
    }
    if (!values.targets.some(target => target.enabled && target.weight > 0)) {
      const index = Math.max(0, values.targets.findIndex(target => target.enabled));
      modalEditor1.reportFieldError(form, ['targets', index, 'weight'], '请至少启用一个权重大于 0 的目标');
      return;
    }
    const renaming = !isCreate && nextCode !== currentCode;
    await confirmAction({
      title: isCreate ? '确认新建路由？' : renaming ? '确认重命名并发布？' : '确认发布路由？',
      content: isCreate
        ? '将创建新的 functionCode 路由并写入数据库，发布后各节点约 15 秒内生效。'
        : renaming
          ? `将把 ${currentCode} 重命名为 ${nextCode}，并整单替换 targets；业务调用方需同步改用新 functionCode。`
          : '将整单替换该函数的全部 targets，发布后各节点约 15 秒内生效。',
      okText: isCreate ? '新建' : '发布',
      cancelText: '取消',
      canRetry: error => !(error instanceof ApiError && error.status === 409),
      getErrorMessage: error => {
        if (error instanceof ApiError && error.status === 409) {
          return isCreate || renaming
            ? '函数编码已存在或路由已变更，请取消确认并核对函数编码和列表。'
            : '路由已被他人更新或本次发布已生效，请取消确认并核对最新配置。';
        }
        return resolveErrorMessage(error, isCreate ? '路由创建失败' : '路由发布失败');
      },
      onConfirm: async () => {
        if (!isCurrent()) return;
        setSubmitting(true);
        try {
          await onPublish(currentCode, {
            functionCode: nextCode,
            metadataScope: values.metadataScope,
            routeConfigVersion: values.routeConfigVersion.trim(),
            expectedVersionNo: isCreate ? '0' : (route?.versionNo ?? '0'),
            targets: values.targets.map(normalizeTargetPayload)
          });
          if (!isCurrent()) return;
          message.success(isCreate ? '路由已创建' : renaming ? '路由已重命名并发布' : '路由已发布');
          // A rename can remove the opener. Let the table settle before both overlays close.
          try {
            await onRefresh();
          } catch {
            if (isCurrent()) message.warning('路由已发布，列表刷新失败，请刷新列表。');
          }
          if (isCurrent()) onClose();
        } catch (error) {
          if (!isCurrent()) return;
          if (error instanceof ApiError && error.status === 409) {
            void onRefresh();
            if (!isCreate && !renaming && functionCode && await loadRoute(functionCode)) {
              modalEditor1.markClean();
            }
          }
          throw error;
        } finally {
          if (isCurrent()) setSubmitting(false);
        }
      }
    });
  }

  const modalEditor1 = useEditorInteraction({ open: Boolean(open), identity: `${mode}:${functionCode ?? ''}`, busy: submitting, onClose });

  const navigation = useDraftNavigationGuard(Boolean(open && modalEditor1.dirty), undefined, { pending: open && modalEditor1.pending });

  return <>{feedbackError}{navigation.hasRouter && open && <DraftRouteGuard blocked={Boolean(modalEditor1.dirty)} pending={modalEditor1.pending} />}{(
    <Drawer maskClosable={!modalEditor1.pending} keyboard={!modalEditor1.pending} closable={!modalEditor1.pending}
      title={
        isCreate
          ? '新建受控函数路由'
          : functionCode
            ? `${canPublish ? '编辑' : '查看'}受控函数路由 · ${functionCode}`
            : `${canPublish ? '编辑' : '查看'}受控函数路由`
      }
      width={736}
      open={open}
      onClose={() => void modalEditor1.close()}
      afterOpenChange={visible => { if (!visible) onAfterClose?.(); }}
      destroyOnHidden
      footer={<Space wrap>
        <Button aria-label={canPublish ? '取消发布' : '关闭路由详情'} disabled={submitting || modalEditor1.pending} onClick={() => void modalEditor1.close()}>{canPublish ? '取消' : '关闭'}</Button>
        {canPublish && <Button type="primary" loading={submitting} disabled={loading || !formReady} onClick={() => void modalEditor1.submit(confirmAndPublish, form)}>{isCreate ? '新建' : '发布'}</Button>}
      </Space>}
    >
      {modalEditor1.error && <Alert type="error" showIcon message={modalEditor1.error} />}
      {loadError && functionCode ? (
        <Alert
          type="error"
          showIcon
          message={loadError}
          style={{ marginBottom: 16 }}
          action={<Button onClick={() => void loadRoute(functionCode)}>重试加载</Button>}
        />
      ) : null}
      {canPublish && !isCreate && route ? (
        <Descriptions bordered size="small" column={{ xs: 1, sm: 2 }} style={{ marginBottom: 16 }} styles={{ content: { overflowWrap: 'anywhere' } }}>
          <Descriptions.Item label="当前版本">{route.routeConfigVersion}</Descriptions.Item>
          <Descriptions.Item label="作用域">{routeScopeLabel(route.metadataScope)}</Descriptions.Item>
          <Descriptions.Item label="乐观锁 versionNo">{route.versionNo}</Descriptions.Item>
          <Descriptions.Item label="更新时间">{route.updatedAt}</Descriptions.Item>
        </Descriptions>
      ) : null}

      {!canPublish ? (
        <Alert
          type="info"
          showIcon
          message="当前账号仅可查看；发布需要 managed-function:route:publish 权限"
          style={{ marginBottom: 16 }}
        />
      ) : null}

      {!canPublish ? route && <ReadonlyManagedFunctionRoute route={route} /> : <ConfigProvider theme={{ components: { Form: { itemMarginBottom: 12 } } }}>
        <Form name="function-route-editor" scrollToFirstError={{ focus: true }} onValuesChange={modalEditor1.markDirty} form={form} layout="vertical" disabled={!canPublish || loading || !formReady || submitting || modalEditor1.pending}>
          <Form.Item
            name="functionCode"
            label="functionCode"
            rules={[
              { required: true, message: '请输入 functionCode' },
              {
                pattern: /^[a-zA-Z][a-zA-Z0-9._-]*$/,
                message: '需以字母开头，仅含字母、数字、点、下划线或中划线'
              }
            ]}
            extra={
              isCreate
                ? '例如 external.site-operation；需与业务调用使用的函数码一致'
                : '可修改；重命名后业务调用方需同步改用新 functionCode'
            }
          >
            <Input placeholder="external.site-operation" disabled={!canPublish || submitting || modalEditor1.pending} />
          </Form.Item>

          <Form.Item
            {...choiceGroupLabel}
            name="metadataScope"
            label="作用域"
            rules={[{ required: true, message: '请选择作用域' }]}
            extra="站点路由请选择全局共享；只有确实需要按业务 App 分流时才用 App 共享"
          >
            <Segmented aria-label="作用域" options={routeScopeOptions} />
          </Form.Item>

          <Form.Item
            name="routeConfigVersion"
            label={isCreate ? 'routeConfigVersion' : '新 routeConfigVersion'}
            rules={[
              { required: true, whitespace: true, message: '请输入配置版本' },
              {
                validator: async (_, value?: string) => {
                  if (!isCreate && route && value?.trim() === route.routeConfigVersion) {
                    throw new Error('routeConfigVersion 必须与当前版本不同');
                  }
                }
              }
            ]}
            extra={
              isCreate
                ? '建议使用 v1，后续发布再递增'
                : '必须与当前版本不同，建议递增，例如 v2、v20260725-02'
            }
          >
            <Input placeholder="v1" />
          </Form.Item>

          <Typography.Title level={3} className="console-section-heading">
            {isCreate ? 'Targets' : 'Targets（整单替换）'}
          </Typography.Title>
          <Form.List
            name="targets"
            rules={[
              {
                validator: async (_, targets) => {
                  if (!targets || targets.length === 0) {
                    throw new Error('至少配置一个 target');
                  }
                }
              }
            ]}
          >
            {(fields, { add, remove }, { errors }) => (
              <Space direction="vertical" size={12} style={{ width: '100%' }}>
                {fields.map((field) => (
                  <TargetCard
                    key={field.key}
                    fieldName={field.name}
                    onRemove={fields.length > 1 ? () => remove(field.name) : undefined}
                  />
                ))}
                {canPublish ? (
                  <Button type="dashed" icon={<PlusOutlined aria-hidden />} onClick={() => add(defaultTargetDraft())} block>
                    添加 Target
                  </Button>
                ) : null}
                <Form.ErrorList errors={errors} />
              </Space>
            )}
          </Form.List>
        </Form>
      </ConfigProvider>}
    </Drawer>
  )}</>;
}

function ReadonlyManagedFunctionRoute({ route }: { route: ManagedFunctionRoute }) {
  return <Space direction="vertical" size={16} style={{ width: '100%' }}>
    <Descriptions bordered column={{ xs: 1, sm: 2 }} size="small" styles={{ content: { overflowWrap: 'anywhere' } }}>
      <Descriptions.Item label="functionCode">{route.functionCode}</Descriptions.Item>
      <Descriptions.Item label="当前版本">{route.routeConfigVersion}</Descriptions.Item>
      <Descriptions.Item label="作用域">{routeScopeLabel(route.metadataScope)}</Descriptions.Item>
      <Descriptions.Item label="乐观锁 versionNo">{route.versionNo}</Descriptions.Item>
      <Descriptions.Item label="更新时间">{route.updatedAt}</Descriptions.Item>
    </Descriptions>
    {route.targets.map((target, index) => <Card key={`${target.code}:${index}`} size="small" title={`Target #${index + 1}`}>
      <Descriptions bordered column={{ xs: 1, sm: 2 }} size="small" styles={{ content: { overflowWrap: 'anywhere' } }}>
        <Descriptions.Item label="code">{target.code}</Descriptions.Item>
        <Descriptions.Item label="platform">{target.platform}</Descriptions.Item>
        <Descriptions.Item label="transport">{target.transport}</Descriptions.Item>
        <Descriptions.Item label="invocationMode">{target.invocationMode}</Descriptions.Item>
        <Descriptions.Item label="weight">{target.weight}</Descriptions.Item>
        <Descriptions.Item label="enabled">{target.enabled ? '启用' : '禁用'}</Descriptions.Item>
        <Descriptions.Item label="controlPlaneProfileCode">{target.controlPlaneProfileCode ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="region">{target.region ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="functionName">{target.functionName ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="qualifier">{target.qualifier ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="endpoint" span="filled">{target.endpoint ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="sessionRouting.type">{target.sessionRouting.type}</Descriptions.Item>
        <Descriptions.Item label="sessionRouting.keyName">{target.sessionRouting.keyName ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="超时">{target.timeout}</Descriptions.Item>
      </Descriptions>
    </Card>)}
  </Space>;
}

function TargetCard({
  fieldName,
  onRemove
}: {
  fieldName: number;
  onRemove?: () => void;
}) {
  const transport = Form.useWatch(['targets', fieldName, 'transport']) as ManagedFunctionTransport | undefined;
  const platform = Form.useWatch(['targets', fieldName, 'platform']) as ManagedFunctionPlatform | undefined;
  const sessionRoutingType = Form.useWatch(
    ['targets', fieldName, 'sessionRouting', 'type']
  ) as ManagedFunctionSessionRoutingType | undefined;

  return (
    <Card
      size="small"
      title={`Target #${fieldName + 1}`}
      extra={
        onRemove ? (
          <Button
            type="text"
            danger
            aria-label="删除 Target"
            icon={<MinusCircleOutlined />}
            onClick={onRemove}
          />
        ) : null
      }
    >
      <Space direction="vertical" style={{ width: '100%' }} size={0}>
        <Form.Item
          name={[fieldName, 'code']}
          label="code"
          rules={[{ required: true, whitespace: true, message: '请输入 target code' }]}
        >
          <Input placeholder="direct-http" />
        </Form.Item>
        <Row gutter={12}>
          <Col xs={24} sm={12} lg={8}>
            <Form.Item
              name={[fieldName, 'platform']}
              label="platform"
              rules={[{ required: true, message: '请选择平台' }]}
            >
              <Select options={platformOptions} />
            </Form.Item>
          </Col>
          <Col xs={24} sm={12} lg={8}>
            <Form.Item
              name={[fieldName, 'transport']}
              label="transport"
              rules={[{ required: true }]}
            >
              <Select options={transportOptions} />
            </Form.Item>
          </Col>
          <Col xs={24} sm={12} lg={8}>
            <Form.Item
              name={[fieldName, 'invocationMode']}
              label="invocationMode"
              rules={[{ required: true }]}
            >
              <Select options={invocationModeOptions} />
            </Form.Item>
          </Col>
          <Col xs={24} sm={12} lg={8}>
            <Form.Item
              name={[fieldName, 'weight']}
              label="weight"
              rules={[
                { required: true, message: '请输入 weight' },
                { type: 'integer', min: 0, max: 2147483647, message: '权重必须为 0 至 2147483647 的整数' }
              ]}
            >
              <InputNumber style={{ width: '100%' }} />
            </Form.Item>
          </Col>
          <Col xs={24} sm={12} lg={8}>
            <Form.Item
              name={[fieldName, 'enabled']}
              label="enabled"
              valuePropName="checked"
            >
              <Switch />
            </Form.Item>
          </Col>
          <Col xs={24} sm={12} lg={8}>
            <Form.Item
              name={[fieldName, 'timeout']}
              label="超时"
              rules={[{ required: true, message: '请设置超时时间' }, { validator: validateTimeout }]}
            >
              <TimeoutDurationInput />
            </Form.Item>
          </Col>
        </Row>
        {requiresEndpoint(transport) ? (
          <Form.Item
            name={[fieldName, 'endpoint']}
            label="endpoint"
            validateTrigger={['onChange', 'onBlur']}
            rules={[
              { required: true, message: 'DIRECT_HTTP 需要填写 endpoint' },
              {
                validator: async (_, value: string | undefined) => validateDirectHttpEndpoint(value)
              }
            ]}
            extra="绝对 http/https URI，不能含账号密码、query 或 #fragment"
          >
            <Input placeholder="https://example.com/invoke" />
          </Form.Item>
        ) : null}
        {isProviderPlatform(platform) ? (
          <Row gutter={12}>
            <Col xs={24} sm={12}>
              <Form.Item
                name={[fieldName, 'controlPlaneProfileCode']}
                label="controlPlaneProfileCode"
                rules={sessionRoutingType === 'HEADER'
                  ? [{ required: true, whitespace: true, message: '实例 Session 路由需要控制面凭据配置' }]
                  : undefined}
              >
                <Input placeholder="aliyun-sandbox" />
              </Form.Item>
            </Col>
            <Col xs={24} sm={12}>
              <Form.Item
                name={[fieldName, 'region']}
                label="region"
                rules={[{ required: true, whitespace: true, message: '云厂商目标需要 region' }]}
              >
                <Input placeholder="ap-hongkong" />
              </Form.Item>
            </Col>
            <Col xs={24} sm={12}>
              <Form.Item
                name={[fieldName, 'functionName']}
                label="functionName"
                rules={[{ required: true, whitespace: true, message: '云厂商目标需要 functionName' }]}
              >
                <Input />
              </Form.Item>
            </Col>
            <Col xs={24} sm={12}>
              <Form.Item name={[fieldName, 'qualifier']} label="qualifier">
                <Input placeholder="可选" />
              </Form.Item>
            </Col>
          </Row>
        ) : null}
        <Row gutter={12}>
          <Col xs={24} sm={12}>
            <Form.Item
              name={[fieldName, 'sessionRouting', 'type']}
              label="sessionRouting.type"
              rules={[{ required: true, message: '请选择 Session 路由类型' }]}
              extra="云函数实例会话使用 HEADER 或 COOKIE；普通无状态函数使用 NONE"
            >
              <Select options={sessionRoutingOptions} />
            </Form.Item>
          </Col>
          {sessionRoutingType === 'HEADER' || sessionRoutingType === 'COOKIE' ? (
            <Col xs={24} sm={12}>
              <Form.Item
                name={[fieldName, 'sessionRouting', 'keyName']}
                label="sessionRouting.keyName"
                dependencies={[['targets', fieldName, 'sessionRouting', 'type']]}
                rules={[
                  { required: true, message: '请输入实例 Session 路由键名' },
                  {
                    validator: async (_, value?: string) => {
                      const error = value && sessionKeyError(sessionRoutingType, value);
                      if (error) throw new Error(error);
                    }
                  }
                ]}
              >
                <Input placeholder={sessionRoutingType === 'COOKIE'
                  ? 'scf-session'
                  : platform === 'TENCENT_SCF' ? 'X-SCF-Instance-Key' : 'X-FC-Instance-Key'} />
              </Form.Item>
            </Col>
          ) : null}
        </Row>
      </Space>
    </Card>
  );
}

function normalizeTargetPayload(target: ManagedFunctionRouteTargetPayload): ManagedFunctionRouteTargetPayload {
  const provider = isProviderPlatform(target.platform);
  return {
    code: target.code.trim(),
    platform: target.platform,
    transport: target.transport,
    invocationMode: target.invocationMode,
    weight: target.weight,
    enabled: Boolean(target.enabled),
    controlPlaneProfileCode: provider ? optionalTrim(target.controlPlaneProfileCode) : undefined,
    region: provider ? optionalTrim(target.region) : undefined,
    functionName: provider ? optionalTrim(target.functionName) : undefined,
    qualifier: provider ? optionalTrim(target.qualifier) : undefined,
    endpoint: requiresEndpoint(target.transport) ? optionalTrim(target.endpoint) : undefined,
    sessionRouting: {
      type: target.sessionRouting.type,
      keyName: target.sessionRouting.type === 'HEADER' || target.sessionRouting.type === 'COOKIE'
        ? optionalTrim(target.sessionRouting.keyName)
        : undefined
    },
    timeout: target.timeout.trim()
  };
}

function optionalTrim(value?: string) {
  const normalized = value?.trim();
  return normalized || undefined;
}

function suggestNextVersion(current: string) {
  const match = /^(.*?)(\d+)$/.exec(current);
  if (!match) {
    return `${current}-next`;
  }
  return `${match[1]}${String(BigInt(match[2]) + 1n).padStart(match[2].length, '0')}`;
}

function routeScopeLabel(metadataScope: ManagedFunctionRouteScope): string {
  return metadataScope === 'GLOBAL' ? '全局共享' : 'App 共享';
}

function resolveErrorMessage(error: unknown, fallback: string) {
  if (error instanceof ApiError && error.message) {
    return error.message;
  }
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return fallback;
}
