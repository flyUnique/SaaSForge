import { Alert, Button, Select, Space, Typography } from 'antd';
import { useEffect, useRef, useState, type ComponentRef } from 'react';

import type { AgentSkillContentPreview, AgentSkillDetail } from '../../entities/agent/types';
import {
  getAgentSkill,
  getAgentSkillContent,
  publishAgentSkillRelease
} from '../../shared/api/agentApi';
import { useConfirmAction, useFeedback } from '../../shared/design/useFeedback';
import { captureOverlayOpener } from '../../shared/hooks/useOverlayFocusRestore';
import { usePermission } from '../permissions/usePermission';
import type { SkillOperationReceipt } from '../../entities/agent/types';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useAuth } from '../auth/AuthProvider';
import { MetadataVersionsAction } from '../metadata-change/MetadataVersionsAction';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { canWriteSkillScope } from './skillAccess';
import { releaseStatusLabel } from './agentEnumLabels';
import type { ConsoleRefresh } from './useAgentConsoleData';
import { SkillReleaseActions } from './SkillReleaseActions';

type Props = {
  open: boolean;
  definitionId?: string;
  initialReleaseId?: string;
  allowManagement: boolean;
  onClose: () => void;
  onUpdated?: (change?: ConsoleRefresh) => void | Promise<void>;
};

export function SkillDetailDrawer(props: Props) {
  const { sessionVersion } = useAuth();
  const canRead = usePermission(['agent:skill:read']);
  if (!props.open || !props.definitionId || !canRead) return null;
  return (
    <SkillDetail
      key={JSON.stringify([sessionVersion, props.definitionId, props.initialReleaseId, props.allowManagement])}
      {...props}
      definitionId={props.definitionId}
    />
  );
}

function SkillDetail({ definitionId, initialReleaseId, allowManagement, onClose, onUpdated }: Props & { definitionId: string }) {
  const auth = useAuth();
  const requests = useRequestEpoch();
  const [detail, setDetail] = useState<AgentSkillDetail>();
  const [releaseId, setReleaseId] = useState(initialReleaseId);
  const [error, setError] = useState<string>();
  const [reload, setReload] = useState(0);
  const [publishing, setPublishing] = useState(false);
  const [writing, setWriting] = useState(false);
  const [reason, setReason] = useState('');
  const [editing, setEditing] = useState(false);
  const busy = publishing || writing;
  const blockClose = publishing || (writing && editing);
  const { hasRouter } = useDraftNavigationGuard(Boolean(reason), undefined, { pending: blockClose });
  const confirm = useConfirmAction();
  const feedback = useFeedback();
  const manage = usePermission(['agent:skill:manage']);
  const publish = usePermission(['agent:skill:publish']);
  const security = usePermission(['agent:skill:security-retire']);
  const remove = usePermission(['agent:skill:delete']);

  async function closeDrawer() {
    if (blockClose) return;
    if (!reason || await confirm({ title: '放弃本次操作原因？', content: '关闭后不会保留输入的原因。', okText: '放弃并关闭', danger: true })) onClose();
  }

  useEffect(() => {
    const current = requests.begin('detail');
    setError(undefined);
    void getAgentSkill(definitionId)
      .then(result => {
        if (!current()) return;
        if (result.definition.definitionId !== definitionId) throw new Error('返回的目录不匹配，请重新加载。');
        setDetail(result);
        setReleaseId(id => id ?? result.releases[0]?.releaseId);
      })
      .catch((caught: unknown) => {
        if (current()) setError(message(caught));
      });
  }, [definitionId, reload, requests]);

  const selected = detail?.releases.find(release => release.releaseId === releaseId);
  const owner = detail?.definition.metadataScope;
  const writable = allowManagement && owner && detail.definition.definitionId === definitionId
    && canWriteSkillScope(auth, owner);
  const validRelease = selected && selected.definitionId === definitionId && selected.metadataScope === owner;
  const empty = detail?.definition.lastReleaseNo === 0 && detail.releases.length === 0 && !releaseId;

  // A changed grant replaces the action editor and any unanswered confirmation.
  // Keep its reason in this drawer, and keep an already submitted write single-flight.
  useEffect(() => { setEditing(false); }, [writable, manage, publish, security, remove]);

  // A successful mutation remounts the keyed action editor before its confirmation closes.
  const versionPicker = useRef<ComponentRef<typeof Select>>(null);
  const restoreAction = useRef<ReturnType<typeof captureOverlayOpener>>();
  function rememberAction(trigger: HTMLElement) {
    restoreAction.current = captureOverlayOpener(trigger, () => versionPicker.current?.nativeElement.querySelector('input'));
  }
  useEffect(() => {
    if (busy || !restoreAction.current) return;
    const restore = restoreAction.current;
    restoreAction.current = undefined;
    restore();
  }, [busy, selected]);

  function beginOperation(trigger: HTMLElement) {
    rememberAction(trigger);
    const current = requests.begin('operation');
    setWriting(true);
    return (attached: boolean) => {
      if (!current()) return;
      if (attached) {
        setWriting(false);
        return;
      }
      // The old action editor no longer owns this result. Re-read through the current
      // session before enabling another mutation, without trapping the user in the drawer.
      void refresh().finally(() => { if (current()) setWriting(false); });
    };
  }

  function finishEditing() {
    setEditing(false);
    setReason('');
  }

  async function switchRelease(id: string) {
    if (id === releaseId || busy || editing) return;
    if (reason && !await confirm({
      title: '放弃本次操作原因？', content: '切换版本后不会保留输入的原因。', okText: '放弃并切换', danger: true
    })) return;
    setError(undefined);
    finishEditing();
    setReleaseId(id);
  }

  async function completed(receipt: SkillOperationReceipt) {
    requests.invalidate('operation');
    setWriting(false);
    setError(undefined);
    finishEditing();
    if (receipt.status === 'DELETED') {
      void feedback.message.success('已删除空 Skill 目录');
      onClose();
    } else {
      const status = receipt.status;
      setDetail(old => old && { ...old, releases: old.releases.map(release => release.releaseId === receipt.releaseId
        ? { ...release, status, versionNo: receipt.versionNo } : release) });
      void feedback.message.success(status === 'ABANDONED' ? '已废弃该版本'
        : receipt.action === 'SECURITY_RETIRE' ? '已安全退役该版本' : '已停用该版本');
    }
    try {
      if (receipt.status === 'DELETED') await onUpdated?.({ deletedKey: definitionId });
      else await onUpdated?.();
    } catch {
      void feedback.message.warning('操作已完成，列表刷新失败，请刷新列表。');
    }
  }

  async function refreshStaleRelease(explanation?: string) {
    // The action remounts on revision changes. Keep this explanation in the drawer.
    setError(explanation ?? '版本已变化，请核对最新状态后重新检查。');
    await refresh();
  }

  async function refresh() {
    const current = requests.begin('detail');
    try {
      const latest = await getAgentSkill(definitionId);
      if (!current()) return;
      if (latest.definition.definitionId !== definitionId || latest.definition.metadataScope !== owner) {
        throw new Error('返回的目录或范围不匹配，请重新加载。');
      }
      const previous = selected ?? detail?.definition;
      const updated = selected ? latest.releases.find(item => item.releaseId === selected.releaseId) : latest.definition;
      if (updated?.versionNo !== previous?.versionNo || updated?.status !== previous?.status
        || detail?.definition.versionNo !== latest.definition.versionNo) {
        requests.invalidate('operation');
        setWriting(false);
        setEditing(false);
        if (!updated || updated.status === 'RETIRED' || updated.status === 'ABANDONED' || (!selected && latest.releases.length)) setReason('');
      }
      setDetail(latest);
      await onUpdated?.();
    } catch (caught) {
      if (current()) setError(message(caught));
    }
  }

  async function publishRelease(trigger: HTMLElement) {
    if (!validRelease || !publish || !writable || busy || selected.status !== 'STAGED') return;
    rememberAction(trigger);
    const current = requests.begin('write');
    requests.invalidate('detail');
    setPublishing(true);
    setError(undefined);
    try {
      const result = await publishAgentSkillRelease(definitionId, selected.releaseId, {
        metadataScope: selected.metadataScope,
        expectedVersionNo: selected.versionNo
      });
      if (!current()) return;
      setDetail(old => old && {
        ...old,
        releases: old.releases.map(release => release.releaseId === result.releaseId ? result : release)
      });
      try {
        await onUpdated?.();
      } catch {
        if (current()) setError('版本状态已更新，列表刷新失败，请刷新列表。');
      }
    } catch (caught) {
      if (!current()) return;
      setError(message(caught));
      // Refresh the revision without replaying a potentially committed request.
      await refresh();
    } finally {
      if (current()) setPublishing(false);
    }
  }

  return (
    <DetailDrawer title="Skill 版本详情" open onClose={() => void closeDrawer()} width={736} closable={!blockClose}>
      {hasRouter && <DraftRouteGuard blocked={Boolean(reason)} pending={blockClose} />}
      <Space direction="vertical" style={{ width: '100%' }}>
        {error && <Alert type="error" message={error} action={
          <Button disabled={busy} onClick={() => { setEditing(false); setReload(value => value + 1); }}>重新加载</Button>
        } />}
        {!detail && !error && <div role="status">正在加载版本…</div>}
        {detail && <>
          <Typography.Title level={5}>{detail.definition.skillName}</Typography.Title>
          {allowManagement && !busy && !editing && <MetadataVersionsAction identity={{
            scope: detail.definition.metadataScope,
            resourceType: 'AGENT_SKILL_RELEASE',
            resourceKey: detail.definition.definitionId
          }} onPublished={() => void refresh()} />}
          {detail.releases.length === 0 ? <Typography.Text type="secondary">暂无版本</Typography.Text> : (
            <Select<string> ref={versionPicker} aria-label="查看 Skill 版本" style={{ width: '100%' }}
              value={selected?.releaseId} placeholder="请选择版本" disabled={busy || editing}
              onChange={id => void switchRelease(id)}
              options={detail.releases.map(release => ({
                value: release.releaseId,
                label: `r${release.releaseNo} · ${releaseStatusLabel(release.status)}`
              }))}
            />
          )}
          {releaseId && !validRelease && <Alert type="warning" message="所选版本不可用，请重新选择。" />}
          {writing && !editing
            ? <Alert type="info" message="操作权限已变化，正在核对最新状态。可关闭详情，稍后再查看结果。" />
            : !editing && reason && <Alert type="info" message="操作原因已保留，请重新选择操作并检查。" />}
          {writable && ((validRelease && (manage || publish || security)) || (empty && remove)) && (
            <SkillReleaseActions
              key={JSON.stringify([owner, selected?.releaseId, selected?.versionNo, selected?.status,
                detail.definition.versionNo, manage, publish, security, remove, reload])}
              definition={detail.definition} release={selected} manage={manage} publish={publish} security={security} remove={remove}
              busy={busy} onBegin={beginOperation} onEditing={value => { setEditing(value); if (value) setError(undefined); }} reason={reason} onReason={setReason}
              onPublish={publishRelease} onComplete={completed} onStale={refreshStaleRelease} />
          )}
          {validRelease && <>
            <SkillContent key={selected.releaseId} definitionId={definitionId} releaseId={selected.releaseId} />
            <Typography.Title level={5}>冻结依赖</Typography.Title>
            <pre style={preStyle}>{JSON.stringify({
              skills: selected.skillDependencies,
              capabilities: selected.capabilityDependencies
            }, null, 2)}</pre>
          </>}
        </>}
      </Space>
    </DetailDrawer>
  );
}

const preStyle = { whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' } as const;

function SkillContent({ definitionId, releaseId }: { definitionId: string; releaseId: string }) {
  const [content, setContent] = useState<AgentSkillContentPreview>();
  const [error, setError] = useState<string>();
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    let stale = false;
    setError(undefined);
    void getAgentSkillContent(definitionId, releaseId)
      .then(result => {
        if (stale) return;
        if (result.definitionId !== definitionId || result.releaseId !== releaseId) {
          setError('正文与所选版本不一致，请重新加载。');
        } else {
          setContent(result);
        }
      })
      .catch((caught: unknown) => {
        if (!stale) setError(message(caught));
      });
    return () => { stale = true; };
  }, [definitionId, releaseId, retry]);
  if (error) return <Alert type="error" message={error} action={
    <Button onClick={() => setRetry(value => value + 1)}>重新加载正文</Button>
  } />;
  if (!content) return <div role="status">正在加载正文…</div>;
  return <>
    <Typography.Title level={5}>正文</Typography.Title>
    <pre style={preStyle}>{content.body}</pre>
    <Typography.Title level={5}>资源与适用条件</Typography.Title>
    <pre style={preStyle}>{JSON.stringify({
      resourceRefs: content.resourceRefs, applicability: content.applicability
    }, null, 2)}</pre>
  </>;
}

function message(caught: unknown) {
  return caught instanceof Error ? caught.message : 'Skill 操作失败';
}
