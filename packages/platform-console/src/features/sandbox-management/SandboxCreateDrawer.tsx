import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { Alert, Button, Form, Select, Space } from 'antd';
import { useEffect, useRef, useState } from 'react';
import type {
  SandboxConfigBase,
  SandboxConfigCatalog,
  SandboxProviderDescriptor
} from '../../entities/sandbox-config/types';
import type { SandboxInstance } from '../../entities/sandbox/types';
import {
  listSandboxConfigCatalog,
  listSandboxProviders
} from '../../shared/api/sandboxConfigApi';
import { createSandbox } from '../../shared/api/sandboxApi';

/** APP shadows GLOBAL for an exact code/version, including disabled APP records. */
function effective<T extends SandboxConfigBase>(records: T[]) {
  const selected = new Map<string, T>();
  for (const record of records) {
    const key = `${record.code}@${record.version}`;
    if (!selected.has(key) || record.metadataScope === 'APP') selected.set(key, record);
  }
  return Array.from(selected.values()).filter(
    (record) => !('enabled' in record) || record.enabled
  );
}

function availableRoutes(
  catalog: SandboxConfigCatalog,
  providers: SandboxProviderDescriptor[]
) {
  // Resolve APP shadowing before checking availability: an unusable APP route
  // must not silently select a different GLOBAL execution target.
  return effective(catalog.providerRoutes).filter((route) =>
    providers.some(
      (provider) =>
        provider.providerCode === route.providerCode &&
        provider.protocolVersion === route.protocolVersion
    )
  );
}

function routesFor(catalog: SandboxConfigCatalog, selected: string | undefined) {
  const template = catalog.templates.find(item => identity(item) === selected);
  if (!template) return [];
  return catalog.providerRoutes.filter(route =>
    route.templateScope === template.metadataScope &&
    route.templateAppId === template.appId &&
    route.templateCode === template.code &&
    route.templateVersion === template.version &&
    route.templateDigest === template.digest
  );
}

export function SandboxCreateDrawer({
  onClose,
  onCreated
}: {
  onClose: () => void;
  onCreated: (instance: SandboxInstance) => void;
}) {
  const [form] = Form.useForm();
  const selectedTemplate = Form.useWatch('template', form);
  const [catalog, setCatalog] = useState<SandboxConfigCatalog>();
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const lock = useRef(false);
  const idempotencyKey = useRef(
    `sandbox-console-create-${crypto.randomUUID()}`
  );
  useEffect(() => {
    let alive = true;
    void Promise.all([listSandboxConfigCatalog(), listSandboxProviders()])
      .then(([value, providers]) => {
        if (!alive) return;
        const options = {
          templates: effective(value.templates),
          profiles: effective(value.profiles),
          providerRoutes: availableRoutes(value, providers)
        };
        setCatalog(options);
        setError(undefined);
        const template = options.templates.find(item => routesFor(options, identity(item)).length) ?? options.templates[0];
        form.setFieldsValue({
          template: identity(template),
          profile: identity(options.profiles[0]),
          route: identity(routesFor(options, identity(template))[0])
        });
      })
      .catch((cause) => {
        if (alive) {
          setCatalog(undefined);
          setError(
            `沙箱配置或执行服务目录加载失败${cause instanceof Error ? `：${cause.message}` : ''}`
          );
        }
      });
    return () => {
      alive = false;
    };
  }, [form]);
  const choices = catalog
    ? [catalog.templates, catalog.profiles, routesFor(catalog, selectedTemplate)]
    : [[], [], []];
  const available = choices.every((records) => records.length > 0);
  return (
    <Drawer
      open
      title="新建沙箱"
      width={600}
      onClose={() => {
        if (!busy) onClose();
      }}
      closable={!busy}
      maskClosable={!busy}
      extra={
        <Button
          type="primary"
          disabled={!available}
          loading={busy}
          onClick={() => form.submit()}
        >
          确认创建
        </Button>
      }
    >
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Alert
          type="info"
          showIcon
          message="使用已发布配置创建当前租户、当前应用的沙箱。关闭窗口后，可通过运行时列表继续查看创建进度。"
        />
        {error && <Alert type="error" showIcon message={error} />}
        {catalog && catalog.providerRoutes.length === 0 && (
          <Alert
            type="warning"
            showIcon
            message="没有可用执行路由：需启用路由且 Provider 已装配、协议一致；同版本 APP 路由会覆盖 GLOBAL，请到沙箱配置检查。"
          />
        )}
        {catalog && catalog.providerRoutes.length > 0 && selectedTemplate && !choices[2].length && (
          <Alert type="warning" showIcon message="所选模板版本没有可用的执行路由，请切换模板或先在沙箱配置中绑定并启用路由。" />
        )}
        {catalog && catalog.providerRoutes.length > 0 && (!catalog.templates.length || !catalog.profiles.length) && (
          <Alert
            type="warning"
            showIcon
            message="需要至少一组有效模板、资源配置和执行路由，请先完成沙箱配置。"
          />
        )}
        <Form
          scrollToFirstError={{ focus: true }} form={form}
          layout="vertical"
          disabled={busy}
          onValuesChange={(changed: { template?: string }) => {
            if (catalog && 'template' in changed) {
              form.setFieldValue('route', identity(routesFor(catalog, changed.template)[0]));
            }
            setError(undefined);
            idempotencyKey.current = `sandbox-console-create-${crypto.randomUUID()}`;
          }}
          onFinish={async (values) => {
            if (lock.current) return;
            const [template, profile, route] = choices.map((records, index) =>
              records.find(
                (record) =>
                  identity(record) ===
                  values[['template', 'profile', 'route'][index]]
              )
            );
            if (!template || !profile || !route) return;
            lock.current = true;
            setBusy(true);
            setError(undefined);
            try {
              onCreated(
                await createSandbox({
                  templateCode: template.code,
                  templateVersion: template.version,
                  profileCode: profile.code,
                  profileVersion: profile.version,
                  providerRouteCode: route.code,
                  providerRouteVersion: route.version,
                  idempotencyKey: idempotencyKey.current
                })
              );
            } catch (cause) {
              setError(
                cause instanceof Error
                  ? cause.message
                  : '创建未确认，请查看运行时记录；相同配置再次提交将沿用原请求标识。'
              );
            } finally {
              lock.current = false;
              setBusy(false);
            }
          }}
        >
          {(['template', 'profile', 'route'] as const).map((name, index) => (
            <Form.Item
              key={name}
              name={name}
              label={['模板', '资源配置', '执行路由'][index]}
              rules={[{ required: true, message: '请选择已发布配置' }]}
            >
              <Select
                loading={!catalog && !error}
                disabled={busy || !choices[index].length}
                options={choices[index].map((record) => ({
                  value: identity(record),
                  label: `${record.code}@${record.version} · ${record.metadataScope === 'APP' ? '应用' : '全局'}`
                }))}
              />
            </Form.Item>
          ))}
        </Form>
      </Space>
    </Drawer>
  );
}

function identity(record?: { code: string; version: number }) {
  return record ? `${record.code}@${record.version}` : undefined;
}
