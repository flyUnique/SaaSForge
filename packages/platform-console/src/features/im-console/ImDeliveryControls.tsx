import { Alert, Button, Flex, Tag } from 'antd';
import { useRef, useState, type RefObject } from 'react';
import type { ImDelivery } from '../../entities/im/messages';
import { imApi } from '../../shared/api/im/imApi';
import { isMutationRejected } from '../../shared/api/mutationOutcome';
import { id as parseId } from '../../shared/api/wire';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import { ImRecordDisclosure, useImCheckFocus, useImRecords } from './ImRecordDisclosure';
import { imCursors } from './imHelpers';
import { imDeliveryLabels } from './imUi';
import type { useImControlScope } from './useImControlScope';
import { imPageRow, useImPageFocus } from './useImPageFocus';
import { useImUnkeyedRecovery } from './useImUnkeyedRecovery';

type DeliveryProps = { id: string; canManage: boolean };

type DeliveryRowProps = {
  id: string;
  row: ImDelivery;
  scope: ReturnType<typeof useImControlScope>;
  replace: (next: ImDelivery) => void;
};

function DeliveryRetry({ id, row, scope, replace, summary }: DeliveryRowProps & { summary: RefObject<HTMLDivElement> }) {
  const recovery = useImUnkeyedRecovery(`retry-delivery:${id}:${row.id}`, value => {
    if (parseId(value) !== row.id) throw new Error('投递记录与当前目标不匹配');
    return row.id;
  });
  const [checked, setChecked] = useState<ImDelivery>();
  const [accepted, setAccepted] = useState(false);
  const { pendingRef, checkRef, requestFocus } = useImCheckFocus(scope.busy, summary);

  function clear() {
    if (!scope.current()) return;
    try { recovery.clear(); setChecked(undefined); setAccepted(false); }
    catch { scope.setError('无法清除本地核对记录，请检查浏览器存储后重试'); }
  }

  function verify(confirmed: boolean) {
    requestFocus();
    setChecked(undefined);
    void scope.run(async signal => {
      const [next] = await imApi.deliveryDiagnostics(id, imCursors.target(row.id), signal);
      if (next?.id !== row.id || next.messageId !== row.messageId || next.dispatchId !== row.dispatchId) {
        throw new Error('未查到这条投递，已保留核对记录');
      }
      return next;
    }, next => {
      replace(next);
      if (confirmed) clear();
      else setChecked(next);
    });
  }

  function retry() {
    if (!scope.current()) return;
    requestFocus();
    void scope.run(signal => {
      recovery.begin(row.id);
      return imApi.retryDelivery(row.id, signal);
    }, () => {
      setAccepted(true);
      verify(true);
    }, error => { if (isMutationRejected(error)) clear(); });
  }

  if (recovery.issue) return <SessionRecoveryWarning cause={recovery.issue.cause} onRetry={recovery.reload} disabled={scope.busy} />;
  if (recovery.snapshot) {
    if (scope.busy) return <span ref={pendingRef} tabIndex={-1} role="status">正在处理这条投递</span>;
    return <>
      <Alert type={accepted ? 'info' : 'warning'} message={accepted ? '重试请求已受理，请核对最新状态' : '重试请求结果未确认'}
        description={checked === row ? '已显示这条投递的最新状态，无法据此确认上次请求是否受理。确认后将清除本地核对记录。' : '核对只会查询当前状态，不会再次发起投递。'} />
      <Button ref={checkRef} onClick={() => verify(accepted)}>核对本条投递</Button>
      {checked === row && <Button onClick={() => { requestFocus(); clear(); }}>已核对，使用当前状态</Button>}
    </>;
  }
  if (row.attempts >= 5 || !['RETRYABLE', 'UNKNOWN'].includes(row.state)) return null;
  return <Button disabled={scope.busy} onClick={retry}>重试投递</Button>;
}

function DeliveryRow({ canManage, ...props }: DeliveryRowProps & { canManage: boolean }) {
  const { row } = props;
  const summary = useRef<HTMLDivElement>(null);
  return <div className="im-queue-row" {...imPageRow}>
    <Flex ref={summary} tabIndex={-1} wrap gap={8}>
      <Tag>{imDeliveryLabels[row.state]}</Tag><span>尝试 {row.attempts} 次</span><span>消息 {row.messageId?.slice(-6) ?? '尚未关联'}</span>
    </Flex>
    {row.unresolvedAcceptance && <Tag color="warning">远端接受尚未确认</Tag>}
    {row.failureCode && <span>{row.failureCode}</span>}
    {row.receipt && <span>回执 {row.receipt}</span>}
    {row.nextAttemptAt && <span>下次计划 {row.nextAttemptAt}</span>}
    {canManage && <DeliveryRetry {...props} summary={summary} />}
  </div>;
}

function DeliveryPage({ id, canManage }: DeliveryProps) {
  const { scope, rows, more, load, setRows, retryPage } = useImRecords(id, canManage ? imApi.deliveryDiagnostics : imApi.deliveries, imCursors.ids);
  const paging = useImPageFocus(scope.busy, load);
  function replace(next: ImDelivery) {
    setRows(previous => previous.map(row => row.id === next.id ? next : row));
  }
  if (scope.denied) return <Alert type="error" message={scope.error} description="请关闭后重新打开投递记录以核验权限" />;
  return <Flex {...paging.group} vertical gap={8} role="region" aria-label="投递记录">
    <span>接收状态与已读状态分别确认</span>
    {scope.error && !retryPage && <Alert type="error" message={scope.error} />}
    <Button disabled={scope.busy} onClick={event => { paging.remember(event.currentTarget); void load(true); }}>刷新投递状态</Button>
    {!rows.length && !scope.busy && !scope.error && <p>暂无可见投递</p>}
    {scope.busy && !rows.length && <span role="status">正在加载投递记录</span>}
    {rows.map(row => <DeliveryRow key={row.id} id={id} canManage={canManage} row={row} scope={scope} replace={replace} />)}
    {scope.error && retryPage && <Alert type="error" message={scope.error} />}
    {more && <Button {...paging.next}>{retryPage ? '重新加载投递' : '加载更多投递'}</Button>}
  </Flex>;
}

export function ImDeliveryControls({ id, canManage }: DeliveryProps) {
  return <ImRecordDisclosure key={id} label="投递状态" title="投递记录">
    <DeliveryPage key={canManage ? 'diagnostics' : 'visible'} id={id} canManage={canManage} />
  </ImRecordDisclosure>;
}
