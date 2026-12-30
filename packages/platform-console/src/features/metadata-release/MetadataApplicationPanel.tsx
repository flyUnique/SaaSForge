import { Alert, Button, Card, Space, Tag, Typography } from 'antd';
import { useEffect, useRef, type ComponentRef } from 'react';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import type { ApplicationReceiptView } from '../../shared/api/metadataApplicationApi';
import { usePermission } from '../permissions/usePermission';
import { MetadataApplicationHistory } from './MetadataApplicationHistory';
import { MetadataApplicationPreviewDrawer } from './MetadataApplicationPreviewDrawer';
import { MetadataAppliedResources } from './MetadataAppliedResources';
import { useMetadataApplication } from './useMetadataApplication';
import { useDrawerFocusReturn } from '../../shared/hooks/useDrawerFocusReturn';

type Props = { installationId: string; onChanged?: (operation: ApplicationReceiptView['operation']) => void };

export function MetadataApplicationPanel(props: Props) {
  const canRead = usePermission(['metadata-release:application:read']);
  return canRead ? <Content key={props.installationId} {...props} /> : null;
}
function Content({ installationId, onChanged }: Props) {
  const state = useMetadataApplication(installationId);
  const canApply = usePermission(['metadata-release:application:apply']);
  const canRevert = usePermission(['metadata-release:application:revert']);
  const applied = state.latest?.operation === 'APPLY';
  const { captureOpener, returnFocusTo } = useDrawerFocusReturn(Boolean(state.preview));
  const history = useRef<HTMLDetailsElement>(null);
  const feedback = useRef<ComponentRef<typeof Alert>>(null);
  useEffect(() => {
    if (!state.error || state.preview || state.pending || state.historyUnavailable) return;
    const target = feedback.current?.nativeElement;
    const opener = returnFocusTo();
    if (!target || !opener) return;
    target.tabIndex = -1;
    focusDrawerResult(target, opener);
  }, [returnFocusTo, state.error, state.historyUnavailable, state.pending, state.preview]);
  function openPreview(element: HTMLElement, applicationId?: string) {
    captureOpener(element);
    void state.openPreview(applicationId);
  }
  return <Card className="metadata-application-panel" title="正式应用" extra={state.latest
    && <Tag color={applied ? 'success' : 'default'}>{applied ? '已正式应用' : '已撤回'}</Tag>}>
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Typography.Paragraph style={{ margin: 0 }}>验收完成后，将安装的资源应用为当前 App 的本地稳定版本，供本地业务使用和复用。操作前会展示全部变更并检查依赖。</Typography.Paragraph>
      {state.error && !state.preview && <Alert ref={feedback} type="error" showIcon message={state.error} />}
      <Space wrap>
        {canApply && !applied && <Button type="primary" loading={state.pending === 'preview'} disabled={Boolean(state.pending) || state.uncertain || state.historyUnavailable}
          onClick={(event) => openPreview(event.currentTarget)}>预览正式应用</Button>}
        <Button aria-label="刷新应用记录" disabled={Boolean(state.pending)} aria-busy={state.readingHistory} loading={state.readingHistory}
          onClick={() => void state.refresh()}>刷新应用记录</Button>
      </Space>
      {applied && <Typography.Text type="secondary">正式应用已完成。本地版本可独立维护；如有后续本地修改，撤回时会提示冲突。</Typography.Text>}
      {applied && state.latest && <MetadataAppliedResources key={state.latest.applicationId} receipt={state.latest} />}
      <details ref={history}><summary>应用历史{state.history ? ` · ${state.history.total} 次` : ''}</summary>
        <MetadataApplicationHistory history={state.history} pending={Boolean(state.pending) || state.uncertain}
          loading={state.readingHistory} canRevert={canRevert && !state.historyUnavailable}
          onPage={state.setPageNo} onRevert={(id, element) => openPreview(element, id)} />
      </details>
      {state.preview && <MetadataApplicationPreviewDrawer key={state.preview.previewId} preview={state.preview}
        pending={state.pending === 'confirm'} uncertain={state.uncertain} error={state.error} onClose={state.closePreview} returnFocusTo={returnFocusTo}
        onRefresh={() => void state.openPreview(state.preview?.revertsApplicationId)}
        onConfirm={(reason, replacements) => { void state.confirm(reason, replacements).then((receipt) => {
          if (!receipt) return;
          if (history.current) history.current.open = false;
          onChanged?.(receipt.operation);
        }); }} />}
    </Space>
  </Card>;
}
