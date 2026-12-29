import { Alert, Button, Input, Space, Tag, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';

import type { DirectoryItem } from '../../../entities/agent/directoryTypes';
import type { LifecycleAction, LifecycleVersion } from '../../../entities/agent/lifecycleTypes';
import { getLifecycleImpact } from '../../../shared/api/agentLifecycleApi';
import type { LifecycleImpact } from '../../../shared/api/agentLifecycleApi';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { focusDrawerResult, focusOverlayButtonOnMouseDown } from '../../../shared/utils/overlayFocus';
import { stateLabels } from '../agentEnumLabels';
import { ImpactPagination } from '../ImpactPagination';
import { consequences, dependencyLabels, lifecycleError, verbs } from './lifecycleOperations';

export type LifecycleChoice = { action: LifecycleAction; version?: LifecycleVersion };

export function LifecycleImpactPanel({ item, choice, reason, busy, onReason, onSubmit }: {
  item: DirectoryItem; choice: LifecycleChoice; reason: string; busy: boolean;
  onReason: (reason: string) => void;
  onSubmit: () => Promise<boolean>;
}) {
  const { version, action } = choice;
  const [impact, setImpact] = useState<LifecycleImpact>();
  const [error, setError] = useState<string>();
  const [query, setQuery] = useState({ pageNo: 1 });
  const feedback = useRef<HTMLDivElement>(null);
  const requests = useRequestEpoch();
  const verb = verbs[action];
  useEffect(() => {
    if (version || action === 'DELETE') focusDrawerResult(feedback.current);
  }, [action, version]);
  const valid = Boolean(reason.trim()) && !reason.includes('\0') && reason.length <= 1000;
  function load(pageNo: number) {
    feedback.current?.focus();
    setImpact(undefined);
    setError(undefined);
    setQuery({ pageNo });
  }
  useEffect(() => {
    const current = requests.begin('impact');
    void getLifecycleImpact(item, action, version, query.pageNo).then(result => {
      if (current()) setImpact(result);
    }).catch((caught: unknown) => {
      if (current()) setError(lifecycleError(caught));
    });
    return () => requests.invalidate('impact');
  }, [item, action, version, requests, query]);
  async function submit() {
    if (busy || !valid || !impact?.allowed) return;
    const current = requests.begin('submit');
    try { await onSubmit(); }
    catch (caught) {
      if (!current()) return;
      setImpact(undefined);
      setError(lifecycleError(caught));
    }
  }

  return <Space direction="vertical" size="middle" style={{ width: '100%' }}>
    <Typography.Text strong>{verb}{version ? ` v${version.version} · 版本 ID ${version.versionId} · 修订 ${version.versionNo}` : ''}</Typography.Text>
    <Alert showIcon type={action === 'SECURITY_RETIRE' ? 'error' : 'warning'} message={consequences[action]} />
    <div ref={feedback} tabIndex={-1} role="group" aria-label="引用检查">
      {error && <Alert type="error" showIcon message={error} />}
      {!error && !impact && <span role="status">正在检查影响…</span>}
      {impact && <Space direction="vertical">
        {!impact.allowed && <Alert type="error" showIcon message={impact.reasonCode === 'AGENT_LIFECYCLE_IN_USE'
          ? '有引用阻止此操作，请先处理相关引用。' : '当前状态不允许操作，请刷新列表。'} />}
        {impact.hasOtherImpact && <Alert type="warning" showIcon message="还有当前范围外的影响，下列统计仅包含您可见的记录。" />}
        <span role="status">可见引用 {impact.total} · 阻塞 {impact.blockingTotal} · 进行中 {impact.inFlightTotal}</span>
      </Space>}
    </div>
    {impact && <>
      <ImpactPagination pageNo={impact.pageNo} totalPages={impact.totalPages} disabled={busy} onPage={load} />
      {impact.items.map(row => <div key={`${row.type}-${row.id}`}>
        <strong>{dependencyLabels[row.type] ?? row.type} · ID {row.id}</strong>
        <div><Tag>{stateLabels[row.status] ?? row.status}</Tag><Tag>{row.direct ? '直接引用' : '间接引用'}</Tag>
          {row.blocking && <Tag color="error">阻塞</Tag>}{row.inFlight && <Tag color="warning">进行中</Tag>}</div>
      </div>)}
    </>}
    <label>操作原因（必填）
      <Input.TextArea value={reason} disabled={busy || !impact?.allowed} rows={3} maxLength={1000} aria-required
        placeholder="请说明本次操作原因，避免填写敏感信息" onChange={event => onReason(event.target.value)} />
    </label>
    <Space wrap>
      <Button disabled={busy} onClick={() => load(1)}>重新检查影响</Button>
      <Button type="primary" danger loading={busy} disabled={!impact?.allowed || !valid}
        onMouseDown={focusOverlayButtonOnMouseDown} onClick={() => void submit()}>{`提交${verb}`}</Button>
    </Space>
  </Space>;
}
