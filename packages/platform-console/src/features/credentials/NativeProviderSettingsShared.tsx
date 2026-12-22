import { Alert, Button, Card, Descriptions, Empty, Flex, Form, Modal, Spin } from 'antd';
import type { DescriptionsProps, FormInstance, FormProps } from 'antd';
import { useCallback, useEffect, useId, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { ApiError } from '../../shared/api/httpClient';
import { listIamApps, type IamAppCatalogItem } from '../../shared/api/iamApi';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';

export type Save = (action: () => Promise<void>, onSuccess?: () => void) => Promise<void>;
export type AppOption = { value: string; label: string };

export function useNativeSettings<T>(fetch: () => Promise<T>) {
  const requests = useRequestEpoch();
  const lock = useRef(false);
  const [data, setData] = useState<T>();
  const [available, setAvailable] = useState(true);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string>();
  const [mutationError, setMutationError] = useState<string>();
  const load = useCallback(async () => {
    const current = requests.begin('catalog');
    setLoading(true);
    setError(undefined);
    try {
      const result = await fetch();
      if (current()) {
        setAvailable(true);
        setData(result);
      }
    } catch (failure) {
      if (current()) {
        setData(undefined);
        if (failure instanceof ApiError && failure.status === 404) setAvailable(false);
        else if (failure instanceof ApiError && failure.status === 403) setError('当前身份无权查看此供应商配置');
        else setError('供应商配置加载失败');
      }
    } finally {
      if (current()) setLoading(false);
    }
  }, [fetch, requests]);

  useEffect(() => { void load(); }, [load]);

  async function save(action: () => Promise<void>, onSuccess?: () => void) {
    if (lock.current) return;
    lock.current = true;
    const current = requests.begin('mutation');
    setSaving(true);
    setMutationError(undefined);
    try {
      await action();
      if (current()) {
        onSuccess?.();
        await load();
      }
    } catch (failure) {
      if (current()) {
        if (failure instanceof ApiError && failure.status === 409) setMutationError('配置已变化或仍有原任务，请核对后重试');
        else setMutationError('供应商配置保存失败，请核对材料类型和参数');
      }
    } finally {
      lock.current = false;
      if (current()) setSaving(false);
    }
  }
  return { data, available, loading, saving, error, mutationError, load, save, clearMutationError: () => setMutationError(undefined) };
}

export function useAppOptions(enabled: boolean) {
  const requests = useRequestEpoch();
  const [apps, setApps] = useState<IamAppCatalogItem[]>([]);
  useEffect(() => {
    if (!enabled) return;
    const current = requests.begin('apps');
    void listIamApps().then(result => {
      if (current()) setApps(result.filter(app => app.status === 'ACTIVE'));
    }).catch(() => { if (current()) setApps([]); });
    return () => requests.invalidate('apps');
  }, [enabled, requests]);
  return apps.map(app => ({ value: app.appId, label: app.appName }));
}

export function ProviderStatus({ available, error, loading, reload }: {
  available: boolean; error: string | undefined; loading: boolean; reload: () => Promise<void>;
}) {
  if (error) return <Alert type="error" showIcon message={error}
    action={error !== '当前身份无权查看此供应商配置' && <Button onClick={() => void reload()} disabled={loading}>重新加载</Button>} />;
  if (loading) return <Flex role="status" align="center" gap={8}><Spin size="small" />正在加载供应商配置</Flex>;
  if (!available) return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="当前部署尚未启用此托管供应商" />;
  return null;
}

export function ProviderRevisionCard({ title, detailTitle = title, status, items, settings, busy, isDirty, nestedEditorOpen = false, onOpen, error,
  actionLabel = '配置修订' }: {
  title: string; detailTitle?: string; status?: ReactNode; items: DescriptionsProps['items']; settings?: ReactNode;
  busy: boolean; isDirty?: () => boolean; nestedEditorOpen?: boolean; onOpen?: () => void; error?: ReactNode; actionLabel?: string;
}) {
  const [open, setOpen] = useState(false);
  const opener = useRef<HTMLButtonElement>(null);
  const hasSettings = Boolean(settings);
  const editor = useEditorInteraction({ open: open && hasSettings, busy: busy || nestedEditorOpen, isDirty, onClose: () => setOpen(false) });
  const ownsNavigation = open && hasSettings && !nestedEditorOpen;
  const navigation = useDraftNavigationGuard(ownsNavigation && editor.dirty, undefined, { pending: ownsNavigation && editor.pending });
  useEffect(() => { if (!hasSettings) setOpen(false); }, [hasSettings]);
  return <Card size="small" style={{ width: '100%', minWidth: 0 }}>
    <Flex vertical gap={8}>
      <Flex justify="space-between" align="start" wrap gap={8}>
        <Flex align="center" wrap gap={8} style={{ minWidth: 0 }}>
          <strong style={{ overflowWrap: 'anywhere' }}>{title}</strong>{status}
        </Flex>
        {settings && <Button size="small" ref={opener} aria-label={`${actionLabel} · ${detailTitle}`} disabled={busy} onClick={() => {
          onOpen?.();
          setOpen(true);
        }}>{actionLabel}</Button>}
      </Flex>
      <Descriptions size="small" column={{ xs: 1, sm: 2 }} colon={false} items={items}
        styles={{ content: { overflowWrap: 'anywhere' } }} />
    </Flex>
    {ownsNavigation && navigation.hasRouter && <DraftRouteGuard blocked={editor.dirty} pending={editor.pending} />}
    {settings && <DetailDrawer title={`${actionLabel} · ${detailTitle}`} open={open} width={736} destroyOnHidden
      closable={!editor.pending} onClose={() => void editor.close()} returnFocusTo={() => opener.current}>
      <Flex vertical gap={16}>{error}{settings}</Flex>
    </DetailDrawer>}
  </Card>;
}

export function ProviderFormDialog<Values>({ title, open, saving, loading, error, form, initialValues, onClose, onSave,
  children, submitLabel = '登记' }: {
  title: string; open: boolean; saving: boolean; loading?: boolean; error?: ReactNode; form: FormInstance<Values>;
  initialValues?: FormProps<Values>['initialValues']; onClose: () => void; onSave: (value: Values, onSuccess: () => void) => Promise<void>;
  children: ReactNode; submitLabel?: string;
}) {
  const formId = useId();
  function close() {
    form.resetFields();
    onClose();
  }
  const editor = useEditorInteraction({ open, busy: saving, onClose: close });
  const navigation = useDraftNavigationGuard(open && editor.dirty, undefined, { pending: open && editor.pending });
  return <>
    {open && navigation.hasRouter && <DraftRouteGuard blocked={editor.dirty} pending={editor.pending} />}
    <Modal title={title} open={open} width={520} destroyOnHidden onCancel={() => void editor.close()}
      okText={submitLabel} cancelText="取消" confirmLoading={editor.pending} closable={!editor.pending}
      keyboard={!editor.pending} maskClosable={!editor.pending}
      okButtonProps={{ htmlType: 'submit', form: formId, disabled: loading }} cancelButtonProps={{ disabled: editor.pending }}>
      <Flex vertical gap={12}>
        {error}
        {editor.error && <Alert type="error" showIcon message={editor.error} />}
        <Form<Values> id={formId} layout="vertical" form={form} initialValues={initialValues} clearOnDestroy
          disabled={editor.pending || loading} scrollToFirstError={{ focus: true }} onValuesChange={editor.markDirty}
          onFinish={value => void editor.submit(async current => {
            await onSave(value, () => {
              if (!current()) return;
              editor.markClean();
              close();
            });
          })}>{children}</Form>
      </Flex>
    </Modal>
  </>;
}
