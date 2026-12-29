import { Alert, Button, Card, Descriptions, Flex, Input, List, Space, Tag, Typography } from 'antd';
import { useRef, useState } from 'react';
import type { ImActionCard, ImActionPreview } from '../../entities/im/actions';
import { imApi } from '../../shared/api/im/imApi';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import { formatDateTime } from '../../shared/utils/dateTime';
import { riskLabels } from '../agent-console/agentEnumLabels';
import { ImRecordDisclosure, useImCheckFocus, useImRecords } from './ImRecordDisclosure';
import { imCursors } from './imHelpers';
import { useImPageFocus } from './useImPageFocus';
import { useImActionDecision } from './useImActionDecision';

const approvalStates: Record<ImActionPreview['detail']['approval']['status'], string> = {
  PENDING: '待审批', APPROVED: '已批准', REJECTED: '已拒绝', EXPIRED: '已过期', CANCELLED: '已取消', CONSUMED: '已使用'
};

type ActionProps = { id: string; canDecide: boolean; onChanged: () => void };

function ActionList({ id, canDecide, onChanged, onSelect, locked }: ActionProps & {
  onSelect: (card: ImActionCard, trigger: HTMLElement) => void;
  locked: boolean;
}) {
  const { scope, rows, more, load, retryPage } = useImRecords(id, imApi.actions, imCursors.actions);
  const paging = useImPageFocus(scope.busy, load);
  if (scope.denied) return <Alert type="error" message={scope.error} description="请关闭后重新打开审批列表以核验权限" />;
  return <Card {...paging.group} size="small" title="当前授权审批">
    {scope.error && !retryPage && <Alert type="error" message={scope.error} action={<Button disabled={scope.busy} onClick={event => { paging.remember(event.currentTarget); void load(true); }}>重新加载审批</Button>} />}
    {canDecide && <Button disabled={scope.busy} onClick={event => {
      paging.remember(event.currentTarget);
      void scope.run(signal => imApi.discoverActions(id, signal), () => { void load(true); onChanged(); });
    }}>发现待处理审批</Button>}
    <List size="small" rowKey="actionId" dataSource={rows} loading={scope.busy} locale={{ emptyText: scope.error ? null : '暂无授权审批' }}
      renderItem={row => <List.Item {...paging.row}><Flex align="center" justify="space-between" gap={8} wrap style={{ width: '100%' }}>
        <Space wrap><Tag>{row.used ? '已使用' : '待核验'}</Tag><Typography.Text type="secondary">截止 {formatDateTime(row.expiresAt)}</Typography.Text></Space>
        <Button disabled={row.used || locked} onClick={event => onSelect(row, event.currentTarget)}>查看审批 · {row.actionId.slice(-6)}</Button>
      </Flex></List.Item>} />
    {scope.error && retryPage && <Alert type="error" message={scope.error} />}
    {more && <Button {...paging.next}>{retryPage ? '重新加载审批' : '加载更多审批'}</Button>}
  </Card>;
}

function ActionScope({ id, canDecide, onChanged }: ActionProps) {
  const [revision, setRevision] = useState(0);
  const {
    selected, select, pending, preview, reason, setReason, receipt, error, issue, reload, busy, canRetry, decide: submit, reconcile
  } = useImActionDecision(id, canDecide, () => { setRevision(value => value + 1); onChanged(); });
  const listButton = useRef<HTMLButtonElement>(null);
  const resume = useRef<HTMLButtonElement>(null);
  const opener = useRef<HTMLElement>();
  const { pendingRef, checkRef, requestFocus } = useImCheckFocus(busy);
  function returnFocusTo() {
    const target = pending && resume.current && !resume.current.disabled ? resume.current
      : !receipt && opener.current?.isConnected && !opener.current.matches(':disabled') ? opener.current : listButton.current;
    target?.scrollIntoView?.({ block: 'nearest' });
    return target;
  }
  function decide(decision: Parameters<typeof submit>[0]) {
    requestFocus();
    submit(decision);
  }
  const approval = preview?.detail.approval;
  const decisionDisabled = !preview?.canDecide || !reason.trim() || busy;
  const close = () => select();
  return <>
    {issue && <SessionRecoveryWarning cause={issue.cause} onRetry={reload} disabled={busy} />}
    {receipt && <Alert type="info" message={receipt} />}
    {!selected && pending && <>
      <Alert type="warning" message="有一条审批决定待核对" />
      <Button ref={resume} disabled={busy} onClick={() => select('resume')}>继续核对审批</Button>
    </>}
    <ImRecordDisclosure label="审批事项" title="审批列表" triggerRef={listButton}>
      <ActionList key={revision} id={id} canDecide={canDecide} onChanged={onChanged}
        onSelect={(card, trigger) => { opener.current = trigger; select(card); }} locked={busy || !!pending || !!issue} />
    </ImRecordDisclosure>
    <Drawer rootClassName="im-workbench im-drawer" title="审批预览" open={Boolean(selected)} onClose={close} returnFocusTo={returnFocusTo}
      footer={<Flex justify="end" gap={8} wrap>
        <Button onClick={close}>{pending ? '稍后核对' : '关闭审批预览'}</Button>
        {canDecide && !pending && <>
          <Button danger aria-label="拒绝" disabled={decisionDisabled} onClick={() => decide('REJECT')}>拒绝</Button>
          <Button type="primary" aria-label="批准" disabled={decisionDisabled} onClick={() => decide('APPROVE')}>批准</Button>
        </>}
        {pending && canRetry && <Button type="primary" danger={pending.decision === 'REJECT'} onClick={() => decide(pending.decision)}>
          {pending.decision === 'REJECT' ? '重试原拒绝决定' : '重试原批准决定'}
        </Button>}
      </Flex>}>
      <Flex vertical gap={12}>
        {error && <Alert type="error" showIcon message={error} />}
        {selected && selected !== 'resume' && !preview && !pending && !error &&
          <span role="status" ref={pendingRef} tabIndex={-1}>正在核对审批内容</span>}
        {preview && approval && <>
          <Descriptions size="small" column={1} items={[
            { key: 'capability', label: '能力', children: preview.capabilityCode },
            { key: 'risk', label: '风险等级', children: riskLabels[approval.riskLevel] },
            { key: 'status', label: '状态', children: <Tag>{approvalStates[approval.status]}</Tag> },
            { key: 'progress', label: '审批进度', children: `${approval.acceptedDecisionCount} / ${approval.requiredDecisionCount}` },
            { key: 'expiry', label: '截止时间', children: formatDateTime(approval.expiresAt) }
          ]} />
          {preview.previewTruncated && <Alert type="warning" showIcon message="预览已截断" />}
          <Card size="small" title="待执行参数">
            {preview.argumentsAvailable ? <pre style={{ margin: 0, whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{JSON.stringify(preview.arguments, null, 2)}</pre>
              : <Typography.Text type="secondary">参数不可查看</Typography.Text>}
          </Card>
          {!preview.canDecide && <Alert type="warning" showIcon message={preview.decisionUnavailableReason ?? '当前不可审批'} />}
        </>}
        {pending && (busy ? <span role="status" ref={pendingRef} tabIndex={-1}>正在核验审批状态</span> : <Alert type="warning" showIcon
          message="审批结果未知，保留原决定" description="核对只会查询审批状态，不会重新提交决定。"
          action={<Button ref={checkRef} onClick={() => { requestFocus(); reconcile(); }}>核对原审批</Button>} />)}
        {pending && canRetry && <Descriptions size="small" column={1} items={[
          { key: 'decision', label: '原决定', children: pending.decision === 'REJECT' ? '拒绝' : '批准' },
          { key: 'reason', label: '原理由', children: pending.reason }
        ]} />}
        {!pending && canDecide && <label className="im-field">审批理由
          <Input.TextArea aria-label="审批理由" maxLength={1000} value={reason} disabled={busy} onChange={e => setReason(e.target.value)} />
        </label>}
      </Flex>
    </Drawer>
  </>;
}

export function ImActions(props: ActionProps) {
  return <ActionScope key={`${props.id}:${props.canDecide}`} {...props} />;
}
