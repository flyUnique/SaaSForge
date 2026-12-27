import { Alert, App, Button, Empty, Input, Modal, Space, Spin, Typography } from 'antd';
import { type ComponentRef, useEffect, useRef, useState } from 'react';
import type { MetadataIdentity } from '../../entities/metadata-change/types';
import { confirmCancelProps } from '../../shared/design/confirmCancelProps';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { ApiError } from '../../shared/api/httpClient';
import { getMetadataPublication, publishMetadata } from '../../shared/api/metadataPublicationApi';
import type { MetadataPublicationCapability, MetadataPublicationState } from '../../shared/api/metadataPublicationApi';

type Props = { identity: MetadataIdentity; revisionId: string; targetLabel: string; disabledReason?: string; onPublished: (revisionId: string) => void };

type PendingCheck = { revisionId: string; completed: boolean };

function checkAfterFailure(error: unknown, revisionId: string): PendingCheck | undefined {
  if (error instanceof ApiError) {
    const completed = error.code === 'METADATA_PUBLICATION_RESULT_STATE_UNAVAILABLE';
    const details = error.details;
    if (completed && details && typeof details === 'object' && 'resultRevisionId' in details
      && typeof details.resultRevisionId === 'string' && /^[1-9]\d{0,18}$/.test(details.resultRevisionId)) {
      return { completed, revisionId: details.resultRevisionId };
    }
    if (!completed && error.status && error.status >= 400 && error.status < 500 && error.status !== 408) return;
  }
  return { revisionId, completed: false };
}

export function MetadataPublicationPanel(props: Props) {
  return <PublicationPanel key={JSON.stringify([props.identity, props.revisionId])} {...props} />;
}

function PublicationPanel({ identity, revisionId, targetLabel, disabledReason, onPublished }: Props) {
  const { message, modal } = App.useApp();
  const [state, setState] = useState<MetadataPublicationState>();
  const [selected, setSelected] = useState<MetadataPublicationCapability>();
  // A successful publication refreshes the parent drawer and can remove both dialog and opener.
  useOverlayFocusRestore(Boolean(selected));
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string>();
  const [actionError, setActionError] = useState<string>();
  const [pending, setPending] = useState<PendingCheck & { label: string }>();
  const [checked, setChecked] = useState(false);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [refresh, setRefresh] = useState(0);
  const active = useRef(true);
  const submitting = useRef(false);
  const reasonInput = useRef<ComponentRef<typeof Input.TextArea>>(null);

  useEffect(() => {
    if (selected && actionError && !busy) reasonInput.current?.focus();
  }, [selected, actionError, busy]);
  const { scope, resourceType, resourceKey, appId, tenantId } = identity;
  useEffect(() => {
    active.current = true;
    return () => { active.current = false; };
  }, []);
  useEffect(() => {
    let current = true;
    setLoading(true); setError(undefined);
    void getMetadataPublication({ scope, resourceType, resourceKey, appId, tenantId }, revisionId)
      .then(value => { if (current) setState(value); })
      .catch(failure => { if (current) { setState(undefined); setError(failure instanceof Error ? failure.message : '发布能力加载失败'); } })
      .finally(() => { if (current) setLoading(false); });
    return () => { current = false; };
  }, [scope, resourceType, resourceKey, appId, tenantId, revisionId, refresh]);

  async function execute() {
    if (disabledReason || pending || !selected || !state || !reason.trim() || submitting.current) return;
    submitting.current = true; setBusy(true); setActionError(undefined);
    let updated: MetadataPublicationState;
    try {
      updated = await publishMetadata(identity, revisionId, {
        action: selected.action, expectedContentRevision: state.contentRevision, reason: reason.trim()
      });
    } catch (failure) {
      if (!active.current) return;
      const check = checkAfterFailure(failure, revisionId);
      if (check) {
        setSelected(undefined); setReason(''); setPending({ ...check, label: selected.label }); setChecked(false);
      } else setActionError(failure instanceof Error ? failure.message : '操作失败');
      return;
    } finally {
      submitting.current = false;
      if (active.current) setBusy(false);
    }
    if (!active.current) return;
    setSelected(undefined); setReason(''); setState(updated);
    void message.success(`${selected.label}成功`);
    onPublished(updated.revisionId);
  }

  async function verify() {
    if (!pending || submitting.current) return;
    submitting.current = true; setBusy(true); setActionError(undefined);
    try {
      const updated = await getMetadataPublication(identity, pending.revisionId);
      if (!active.current) return;
      setState(updated); setChecked(true);
    } catch (failure) {
      if (active.current) setActionError(failure instanceof Error ? failure.message : '状态读取失败，请稍后再查。');
      return;
    } finally {
      submitting.current = false;
      if (active.current) setBusy(false);
    }
    if (pending.completed) {
      setPending(undefined);
      onPublished(pending.revisionId);
    }
  }

  function close() {
    if (submitting.current || !selected) return;
    if (!reason.trim()) { setSelected(undefined); setActionError(undefined); return; }
    modal.confirm({ title: '放弃未提交的操作原因？', content: `尚未执行“${selected.label}”。`, okText: '放弃', ...confirmCancelProps('继续编辑'),
      onOk: () => { if (active.current) { setSelected(undefined); setReason(''); setActionError(undefined); } } });
  }

  return <section aria-label="版本发布" style={{ marginBlock: 16 }}>
    <Typography.Title level={5}>版本发布</Typography.Title>
    {disabledReason && <Alert type="info" showIcon message={disabledReason} />}
    {loading ? <Spin aria-label="正在加载发布能力" /> : error ? <Alert type="error" showIcon message={error}
      action={<Button size="small" onClick={() => setRefresh(value => value + 1)}>重试</Button>} />
      : pending ? <Alert type="warning" showIcon
        message={pending.completed ? `${pending.label}操作已执行，状态刷新失败` : `${pending.label}结果尚未确认`}
        description={<>
          <p>版本 ID {pending.revisionId}。请先核对版本和操作记录，避免重复提交。</p>
          {checked && <p>已刷新该版本。当前可用操作为{state?.actions.filter(item => item.available)
            .map(item => item.label).join('、') || '无'}。这无法确认上次请求的结果。</p>}
          {actionError && <p role="alert">{actionError}</p>}
          <Button loading={busy} onClick={() => void verify()}>核对版本状态</Button>
        </>} />
      : state?.actions.length ? <Space direction="vertical" style={{ width: '100%' }}>
        {state.actions.map(capability => <Space key={capability.action} wrap>
          <Button type={capability.available ? 'primary' : 'default'} disabled={Boolean(disabledReason) || !capability.available} onClick={() => {
            setSelected(capability); setReason(''); setActionError(undefined);
          }}>{capability.label}</Button>
          {capability.reason && <Typography.Text type="secondary">{capability.reason}</Typography.Text>}
        </Space>)}
      </Space> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="此版本没有可执行的发布动作" />}
    <Modal open={Boolean(selected)} title={`确认${selected?.label ?? '发布'}`} onCancel={close}
      destroyOnHidden closable={!busy} maskClosable={!busy} keyboard={!busy}
      footer={<Space><Button disabled={busy} onClick={close}>取消</Button>
        <Button type="primary" loading={busy} disabled={busy || Boolean(disabledReason) || !reason.trim()} onClick={() => void execute()}>确认{selected?.label ?? '发布'}</Button></Space>}>
      <Typography.Paragraph strong style={{ overflowWrap: 'anywhere' }}>{targetLabel}</Typography.Paragraph>
      <Typography.Paragraph type="secondary">提交时会再次校验操作权限、版本内容和当前状态。</Typography.Paragraph>
      <label htmlFor="metadata-publication-reason">操作原因</label>
      <Input.TextArea ref={reasonInput} id="metadata-publication-reason" value={reason} disabled={busy} maxLength={1000}
        autoSize={{ minRows: 3, maxRows: 6 }} onChange={event => setReason(event.target.value)} />
      {actionError && <Alert style={{ marginTop: 12 }} type="error" showIcon message={actionError} />}
    </Modal>
  </section>;
}
