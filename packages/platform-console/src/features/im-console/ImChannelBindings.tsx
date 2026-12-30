import { Alert, Button, Card, Input, Select, Tag } from 'antd';
import { useId, useRef, useState } from 'react';
import type { ImBinding } from '../../entities/im/catalog';
import { imApi } from '../../shared/api/im/imApi';
import * as w from '../../shared/api/wire';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { isAgentMutationRejected } from '../agent-console/mutationOutcome';
import { useImRecordPages, useImRecords } from './ImRecordDisclosure';
import { imCursors } from './imHelpers';
import { useImControlScope } from './useImControlScope';
import { useImOptionFocus, useImPageFocus } from './useImPageFocus';
import { useImUnkeyedRecovery } from './useImUnkeyedRecovery';

type Props = { channelId: string; canReadBindings: boolean };

function useProposal(channelId: string) {
  const recovery = useImUnkeyedRecovery(`propose-binding:${channelId}`, w.record({
    channelId: w.id, externalSubject: w.text, targetId: w.id
  }));
  const changes = useImControlScope();
  const [receipt, setReceipt] = useState<ImBinding>();
  function accept(row: ImBinding) {
    changes.setError('');
    setReceipt(row);
    recovery.clear();
  }
  return { recovery, changes, receipt, setReceipt, accept };
}

/** Keep submitted writes on the channel. Closing discards only the editor and its reads. */
export function ImChannelBindings({ channelId, canReadBindings }: Props) {
  const [open, setOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null);
  const panelId = useId();
  useOverlayFocusRestore(open, trigger.current);
  const proposal = useProposal(channelId);
  const { changes, recovery } = proposal;
  return <>
    <div className="im-toolbar">
      <Button ref={trigger} disabled={open} aria-disabled={open || changes.busy} aria-expanded={open} aria-controls={open ? panelId : undefined}
        onClick={() => { if (!changes.busy) setOpen(true); }}>管理渠道身份</Button>
      {!open && changes.busy && <span role="status">正在更新渠道身份</span>}
    </div>
    {recovery.error && <Alert type="error" message={recovery.error} />}
    {changes.error && (!open || !changes.denied) && <Alert type="error" message={changes.error} />}
    {recovery.snapshot && !changes.busy && <Alert type="warning" message={canReadBindings
      ? '原提议结果未确认，刷新渠道绑定核对；保留原身份与目标'
      : '原提议结果未确认；当前权限不能读取绑定列表，保留原身份与目标等待核对'} />}
    {open && <Card id={panelId} className="im-panel" size="small" title="管理员提议绑定"
      extra={<Button type="text" autoFocus onClick={() => setOpen(false)}>关闭渠道身份</Button>}>
      <BindingEditor key={`${channelId}:${canReadBindings}`} channelId={channelId} canReadBindings={canReadBindings} proposal={proposal} />
    </Card>}
  </>;
}

function BindingEditor({ channelId, canReadBindings, proposal }: Props & { proposal: ReturnType<typeof useProposal> }) {
  const { changes, recovery, receipt, setReceipt, accept } = proposal;
  const users = useImRecordPages(imApi.users, imCursors.ids);
  const bindings = useImRecords<ImBinding>(channelId, (id, query, signal) => canReadBindings
    ? imApi.channelBindings(id, { ...query, own: false }, signal)
    : Promise.resolve([]), imCursors.ids);
  const [target, setTarget] = useState('');
  const [subject, setSubject] = useState('');
  const pending = recovery.snapshot;
  const userBusy = users.scope.busy || changes.busy;
  const busy = bindings.scope.busy || changes.busy;
  const retry = Boolean(users.scope.error);
  const choices = useImOptionFocus(userBusy, retry, users.load);
  const paging = useImPageFocus(busy, bindings.load);
  const denied = [changes, users.scope, bindings.scope].find(scope => scope.denied);
  const latest = bindings.rows.find(row => row.id === receipt?.id) ?? receipt;

  function confirm(row: ImBinding) {
    accept(row);
    if (!users.scope.current()) return;
    setSubject('');
    setTarget('');
  }

  function propose(trigger: HTMLElement) {
    choices.remember(trigger);
    choices.focusResult(() => trigger.matches(':disabled')
      ? choices.group.ref.current?.querySelector<HTMLInputElement>('input[role="combobox"]:enabled') ?? choices.group.ref.current : trigger);
    void changes.run(signal => {
      recovery.begin({ channelId, externalSubject: subject, targetId: target });
      return imApi.proposeBinding(channelId, { externalSubject: subject, targetId: target }, signal);
    }, confirm, error => { if (isAgentMutationRejected(error)) recovery.clear(); });
  }

  function revoke(trigger: HTMLElement, id: string) {
    paging.rememberRow(trigger);
    void changes.run(signal => imApi.revokeBinding(id, signal), () => {
      if (bindings.scope.current()) bindings.setRows(current => current.map(item => item.id === id ? { ...item, status: 'REVOKED' } : item));
      setReceipt(current => current?.id === id ? undefined : current);
    });
  }

  if (denied) return <Alert type="error" message={denied.error} description="请重新核验渠道身份管理权限" />;
  return <div className="im-form">
    <div className="im-form" {...choices.group} aria-busy={userBusy}>
      <p className="im-help">提议不会代替目标本人激活。目标需在自己的身份绑定页面完成激活。</p>
      <label className="im-field">目标用户
        <Select loading={users.scope.busy} aria-label="目标用户" disabled={userBusy || Boolean(pending)}
          value={(pending?.targetId ?? target) || undefined} onChange={(value = '') => setTarget(value)} style={{ width: '100%' }}
          showSearch optionFilterProp="label" placeholder="请选择" notFoundContent="暂无可用选项" allowClear
          options={users.rows.map(user => ({ value: user.id, label: `${user.displayName} · ${user.id.slice(-6)}` }))} />
      </label>
      {retry && <Alert type="error" message={users.scope.error} />}
      {(users.more || retry) && <Button {...choices.next}>{retry ? '重试加载目标用户' : '加载更多目标用户'}</Button>}
      <label className="im-field">提议的外部身份
        <Input aria-label="提议的外部身份" disabled={Boolean(pending) || changes.busy} value={pending?.externalSubject ?? subject}
          maxLength={256} onChange={event => setSubject(event.target.value)} />
      </label>
      <Button type="primary" disabled={!subject.trim() || !target || userBusy || busy || Boolean(pending || recovery.error)}
        onClick={event => propose(event.currentTarget)}>提议绑定</Button>
      {latest && latest.status !== 'REVOKED' && <Alert type="info"
        message={`${latest.externalSubject} · ${latest.status === 'PENDING' ? '等待目标本人激活' : '已激活'}`} />}
    </div>
    {canReadBindings && <div {...paging.group} className="im-form" role="region" aria-label="渠道绑定">
      {bindings.rows.map(row => <div className="im-queue-row" key={row.id} {...paging.row}>
        <strong>{row.externalSubject}</strong>
        <span>{users.rows.find(user => user.id === row.principalId)?.displayName ?? '用户姓名尚未加载'}{' '}
          <Tag color={row.status === 'ACTIVE' ? 'success' : row.status === 'PENDING' ? 'warning' : 'default'}>
            {row.status === 'ACTIVE' ? '已激活' : row.status === 'PENDING' ? '待本人激活' : '已撤销'}
          </Tag>
        </span>
        {row.status !== 'REVOKED' && <div className="im-toolbar">
          {pending && row.channelId === channelId && row.externalSubject === pending.externalSubject && row.principalId === pending.targetId
            ? <Button key="accept" disabled={busy} onClick={event => { paging.rememberRow(event.currentTarget); confirm(row); }}>使用匹配的已有提议</Button>
            : <Button key="revoke" disabled={busy} onClick={event => revoke(event.currentTarget, row.id)}>撤销此渠道绑定</Button>}
        </div>}
      </div>)}
      {bindings.scope.error && <Alert type="error" message={bindings.scope.error} />}
      <div className="im-toolbar">
        <Button disabled={busy} onClick={event => { paging.remember(event.currentTarget); void bindings.load(true); }}>刷新渠道绑定</Button>
        {bindings.more && <Button {...paging.next}>加载更多渠道绑定</Button>}
      </div>
    </div>}
  </div>;
}
