import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { usePageFeedback } from '../../../shared/design/usePageFeedback';

import { Alert, Button, Card, Descriptions, Input, Select, Space, Typography} from 'antd';
import { useCallback, useEffect, useMemo, useState } from 'react';

import type {
  ConfirmFileParseCheckpointPayload,
  ConfirmFileParseRoutePayload,
  FileParseCheckpoint,
  FileParseRequestRecord
} from '../../../entities/file-parsing/types';
import {
  confirmFileParseCheckpoint,
  confirmFileParseRoute,
  getFileParseCheckpoint,
  rejectFileParseCheckpoint
} from '../../../shared/api/fileParsingApi';
import { PermissionGate } from '../../../features/permissions/PermissionGate';
import { FileParseSafeSummary } from './FileParseSafeSummary';

const { TextArea } = Input;

type FileParseCheckpointPanelProps = {
  request: FileParseRequestRecord;
  canReview?: boolean;
  onChanged?: () => void | Promise<void>;
  onPendingChange?: (pending: boolean) => void;
  onDirtyChange?: (dirty: boolean) => void;
};

export function FileParseCheckpointPanel(props: FileParseCheckpointPanelProps) {
  return <CheckpointOwner key={`${props.request.requestId}:${props.request.activeCheckpointId ?? ''}`} {...props} />;
}

function CheckpointOwner({
  request,
  canReview = false,
  onChanged,
  onPendingChange,
  onDirtyChange
}: FileParseCheckpointPanelProps) {
  const requests = useRequestEpoch();
  const submissions = useSubmissionLock();
  const { message, feedbackError } = usePageFeedback();
  const [checkpoint, setCheckpoint] = useState<FileParseCheckpoint | null>(null);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string>();
  const [submitting, setSubmitting] = useState(false);
  useEffect(() => onPendingChange?.(submitting), [onPendingChange, submitting]);
  useEffect(() => () => onPendingChange?.(false), [onPendingChange]);
  const [selectedArtifactsByGroup, setSelectedArtifactsByGroup] = useState<Record<string, string[]>>(
    () => initialArtifactSelection(request)
  );
  const validArtifactSelection = useMemo(
    () => reconcileArtifactSelection(request, selectedArtifactsByGroup),
    [request, selectedArtifactsByGroup]
  );
  const [riskAcknowledgements, setRiskAcknowledgements] = useState('');
  const [comment, setComment] = useState('');
  const [selectedRoutes, setSelectedRoutes] = useState<Record<string, string>>({});
  const routeCheckpoint = checkpoint?.checkpointType === 'ROUTE_CONFIRMATION' ? checkpoint : null;
  const [rejectReasonCode, setRejectReasonCode] = useState<string>();
  const initialReasonCode = routeCheckpoint ? 'ROUTE_REJECTED' : 'WRONG_GROUPING';
  const rejectionCode = rejectReasonCode ?? initialReasonCode;
  const [rejectReason, setRejectReason] = useState('');
  const dirty = checkpoint?.state === 'OPEN' && Boolean(
    comment || riskAcknowledgements || rejectReason || rejectionCode !== initialReasonCode
    || Object.keys(selectedRoutes).length
    || JSON.stringify(validArtifactSelection) !== JSON.stringify(initialArtifactSelection(request))
  );
  useEffect(() => onDirtyChange?.(dirty), [dirty, onDirtyChange]);
  useEffect(() => () => onDirtyChange?.(false), [onDirtyChange]);
  const artifactOptions = useMemo(
    () => request.artifacts
      .filter((artifact) => artifact.groupable)
      .map((artifact) => ({
        value: artifact.artifactId,
        label: `${artifact.artifactId} / ${artifact.fileCode}`
      })),
    [request.artifacts]
  );
  const confirmPayload = useMemo(
    () => checkpoint && checkpoint.checkpointType !== 'ROUTE_CONFIRMATION'
      ? buildConfirmPayload(checkpoint, request, validArtifactSelection, riskAcknowledgements, comment) : null,
    [checkpoint, comment, request, riskAcknowledgements, validArtifactSelection]
  );
  const routePayload = routeCheckpoint ? buildRoutePayload(routeCheckpoint, selectedRoutes, comment) : null;
  const canSubmitConfirm = canReview && checkpoint?.state === 'OPEN' && (
    routePayload !== null || (confirmPayload !== null && confirmPayload.confirmedGroups.length > 0
      && confirmPayload.confirmedGroups.every((group) => group.artifactIds.length > 0))
  );

  useEffect(() => {
    setSelectedArtifactsByGroup(current => reconcileArtifactSelection(request, current));
  }, [request]);

  const loadCheckpoint = useCallback(async () => {
    const isCurrent = requests.begin('checkpoint');
    setLoading(true);
    setLoadError(undefined);
    try {
      const loaded = await getFileParseCheckpoint(request.requestId);
      if (isCurrent()) setCheckpoint(loaded);
    } catch (error) {
      if (isCurrent()) setLoadError(resolveErrorMessage(error, '检查点加载失败'));
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }, [request.requestId, requests]);

  useEffect(() => { void loadCheckpoint(); }, [loadCheckpoint]);

  async function confirmCheckpoint() {
    const action = routePayload ? () => confirmFileParseRoute(request.requestId, routePayload)
      : confirmPayload ? () => confirmFileParseCheckpoint(request.requestId, confirmPayload) : null;
    if (!canSubmitConfirm || !action) {
      return;
    }
    return submissions.run(async () => {
      const isCurrent = requests.begin('submission');
      setSubmitting(true);
      try {
        const confirmed = await action();
        if (!isCurrent()) return;
        setCheckpoint(confirmed);
        message.success(routeCheckpoint ? '路由已确认' : 'checkpoint 已确认');
        await onChanged?.();
      } catch (error) {
        if (!isCurrent()) return;
        message.error(resolveErrorMessage(error, routeCheckpoint ? '路由确认失败' : 'checkpoint 确认失败'));
      } finally {
        if (isCurrent()) setSubmitting(false);
      }
    });
  }

  async function rejectCheckpoint() {
    return submissions.run(async () => {
    const isCurrent = requests.begin('submission');
    if (!checkpoint || checkpoint.state !== 'OPEN' || !rejectionCode.trim()) {
      return;
    }
    setSubmitting(true);
    try {
      const rejected = await rejectFileParseCheckpoint(request.requestId, {
        checkpointId: checkpoint.checkpointId,
        checkpointVersionNo: checkpoint.versionNo,
        reasonCode: rejectionCode.trim(),
        reason: rejectReason.trim() || '人工拒绝 checkpoint'
      });
      if (!isCurrent()) return;
      setCheckpoint(rejected);
      message.success('checkpoint 已拒绝');
      await onChanged?.();
    } catch (error) {
      if (!isCurrent()) return;
      message.error(resolveErrorMessage(error, 'checkpoint 拒绝失败'));
    } finally {
      if (isCurrent()) setSubmitting(false);
    }
    });
  }

  return <>{feedbackError}{(
    <Card size="small" title="检查点" loading={loading}>
      {loadError ? <Alert showIcon type="error" message={loadError}
        action={<Button aria-label="重试加载检查点" onClick={() => void loadCheckpoint()}>重试</Button>} /> : checkpoint ? (
        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          <Descriptions bordered size="small" column={{ xs: 1, sm: 2 }}>
            <Descriptions.Item label="检查点 ID">{checkpoint.checkpointId}</Descriptions.Item>
            <Descriptions.Item label="状态">{checkpoint.state}</Descriptions.Item>
            <Descriptions.Item label="类型">{checkpoint.checkpointType}</Descriptions.Item>
            <Descriptions.Item label="阶段编码">{checkpoint.stageCode}</Descriptions.Item>
            <Descriptions.Item label="版本号">{checkpoint.versionNo}</Descriptions.Item>
            <Descriptions.Item label="截止时间">{formatDateTime(checkpoint.deadlineAt)}</Descriptions.Item>
          </Descriptions>
          <FileParseSafeSummary value={checkpoint.safeSummary} />

          {checkpoint.state === 'OPEN' ? (
            <Space direction="vertical" size={12} style={{ width: '100%' }}>
              {routeCheckpoint ? <>
                <Typography.Text strong>请选择每个待确认分组的路由</Typography.Text>
                {routeCheckpoint.routeChoices.map(({ groupId, routeCodes }) => {
                  const groupCode = request.groups.find(group => group.groupId === groupId)?.groupCode ?? groupId;
                  return <div key={groupId}>
                    <Typography.Text>{groupCode}</Typography.Text>
                    <Select showSearch virtual={false} aria-label={`${groupCode} 的路由`}
                      disabled={!canReview || submitting}
                      style={{ width: '100%', marginTop: 4 }}
                      value={selectedRoutes[groupId]}
                      options={routeCodes.map(code => ({ value: code, label: code }))}
                      placeholder="选择路由"
                      onChange={(code) => setSelectedRoutes(current => ({ ...current, [groupId]: code }))}
                    />
                  </div>;
                })}
                <div>
                  <Typography.Text>路由确认原因</Typography.Text>
                  <TextArea disabled={!canReview || submitting} aria-label="路由确认原因"
                    aria-required="true"
                    value={comment}
                    onChange={(event) => setComment(event.target.value)}
                    maxLength={1000}
                    rows={3}
                  />
                </div>
              </> : <>
                <Typography.Text strong>确认分组工件</Typography.Text>
                {request.groups.length && artifactOptions.length ? request.groups.map((group) => (
                  <div key={group.groupCode}>
                    <Typography.Text>{group.groupCode}</Typography.Text>
                    <Select showSearch optionFilterProp="label" aria-label={`${group.groupCode} 包含的工件`}
                      mode="multiple"
                      disabled={!canReview || submitting}
                      notFoundContent="暂无可确认工件"
                      style={{ width: '100%', marginTop: 4 }}
                      value={validArtifactSelection[group.groupCode] ?? []}
                      options={artifactOptions}
                      placeholder="选择该分组包含的工件"
                      onChange={(values) => setSelectedArtifactsByGroup((current) => ({
                        ...current,
                        [group.groupCode]: values
                      }))}
                    />
                  </div>
                )) : (
                  <Alert
                    showIcon
                    type="warning"
                    message="缺少可确认的分组或工件，不能提交 checkpoint 确认。"
                  />
                )}
                <Input disabled={!canReview || submitting} aria-label="风险确认，可用英文逗号分隔"
                  value={riskAcknowledgements}
                  onChange={(event) => setRiskAcknowledgements(event.target.value)}
                  placeholder="风险确认，可用英文逗号分隔"
                />
                <TextArea disabled={!canReview || submitting} aria-label="确认备注"
                  value={comment}
                  onChange={(event) => setComment(event.target.value)}
                  rows={3}
                  placeholder="确认备注"
                />
              </>}
              <Input disabled={!canReview || submitting} aria-label="拒绝原因编码"
                value={rejectionCode}
                onChange={(event) => setRejectReasonCode(event.target.value)}
                placeholder="拒绝原因编码"
              />
              <Input disabled={!canReview || submitting} aria-label="拒绝原因"
                value={rejectReason}
                onChange={(event) => setRejectReason(event.target.value)}
                placeholder="拒绝原因"
              />
              <Space>
                <PermissionGate permissions={['file-parsing:request:review']}>
                  <Button
                    type="primary"
                    loading={submitting}
                    disabled={!canSubmitConfirm}
                    onClick={() => void confirmCheckpoint()}
                  >
                    {routeCheckpoint ? '确认路由' : '确认 checkpoint'}
                  </Button>
                </PermissionGate>
                <PermissionGate permissions={['file-parsing:request:review']}>
                  <Button
                    danger
                    loading={submitting}
                    disabled={!canReview || !rejectionCode.trim()}
                    onClick={() => void rejectCheckpoint()}
                  >
                    拒绝 checkpoint
                  </Button>
                </PermissionGate>
              </Space>
            </Space>
          ) : null}
        </Space>
      ) : loading ? <span role="status">正在加载检查点…</span> : (
        <Alert showIcon type="info" message="当前请求没有打开的 checkpoint。" />
      )}
    </Card>
  )}</>;
}

function initialArtifactSelection(request: FileParseRequestRecord): Record<string, string[]> {
  const eligible = new Set(request.artifacts.filter(artifact => artifact.groupable).map(artifact => artifact.artifactId));
  return Object.fromEntries(request.groups.map(group => {
    const members = group.safeSummary.artifactIds;
    const artifactIds = Array.isArray(members)
      ? [...new Set(members.filter((id): id is string => typeof id === 'string' && eligible.has(id)))] : [];
    return [group.groupCode, artifactIds];
  }));
}

function reconcileArtifactSelection(request: FileParseRequestRecord, current: Record<string, string[]>): Record<string, string[]> {
  const initial = initialArtifactSelection(request);
  const eligible = new Set(request.artifacts.filter(artifact => artifact.groupable).map(artifact => artifact.artifactId));
  return Object.fromEntries(request.groups.map(group => [group.groupCode,
    Object.prototype.hasOwnProperty.call(current, group.groupCode)
      ? current[group.groupCode]!.filter(id => eligible.has(id)) : initial[group.groupCode]!
  ]));
}

function buildRoutePayload(
  checkpoint: Extract<FileParseCheckpoint, { checkpointType: 'ROUTE_CONFIRMATION' }>,
  selectedRoutes: Record<string, string>,
  comment: string
): ConfirmFileParseRoutePayload | null {
  const reason = comment.trim();
  if (!reason || reason.length > 1000) {
    return null;
  }
  const selections: Record<string, string> = {};
  for (const { groupId, routeCodes } of checkpoint.routeChoices) {
    const selected = selectedRoutes[groupId];
    if (selected === undefined || !routeCodes.includes(selected)) {
      return null;
    }
    selections[groupId] = selected;
  }
  return { checkpointId: checkpoint.checkpointId, checkpointVersionNo: checkpoint.versionNo, selectedRoutes: selections, reason };
}

function buildConfirmPayload(
  checkpoint: FileParseCheckpoint,
  request: FileParseRequestRecord,
  selectedArtifactsByGroup: Record<string, string[]>,
  riskAcknowledgements: string,
  comment: string
): ConfirmFileParseCheckpointPayload {
  const confirmedGroups = request.groups.map((group) => ({
    groupCode: group.groupCode,
    artifactIds: selectedArtifactsByGroup[group.groupCode] ?? []
  }));
  const confirmedArtifactOrder = [...new Set(confirmedGroups.flatMap(group => group.artifactIds))];
  return {
    checkpointId: checkpoint.checkpointId,
    checkpointVersionNo: checkpoint.versionNo,
    confirmedGroups,
    confirmedArtifactOrder,
    riskAcknowledgements: riskAcknowledgements
      .split(',')
      .map((item) => item.trim())
      .filter(Boolean),
    comment: comment.trim()
  };
}

function formatDateTime(value?: string) {
  if (!value) {
    return '-';
  }
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString();
}


function resolveErrorMessage(error: unknown, fallback: string) {
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return fallback;
}
