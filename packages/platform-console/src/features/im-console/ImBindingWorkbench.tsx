import { PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Tag } from 'antd';
import { useId, useRef, useState, useSyncExternalStore } from 'react';
import type { ImBinding } from '../../entities/im/catalog';
import { getAuthSessionVersion, subscribeAuthSession } from '../../shared/api/authSessionStorage';
import { imApi } from '../../shared/api/im/imApi';
import * as w from '../../shared/api/wire';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { isAgentMutationRejected } from '../agent-console/mutationOutcome';
import { ImSelfBindingForm } from './ImSelfBindingForm';
import { ImEmpty, ImWorkbenchHeader } from './ImWorkbenchHeader';
import { useImManagementList } from './useImManagementList';
import { useImPageFocus } from './useImPageFocus';
import { useImUnkeyedRecovery } from './useImUnkeyedRecovery';

function BindingScope({ userId }: { userId: string }) {
  const recovery = useImUnkeyedRecovery('self-binding', w.record({ channelId: w.id, externalSubject: w.text }));
  const pending = recovery.snapshot;
  const { scope, availability, checkAvailability, rows, setRows, replaceRow, load, more } = useImManagementList(
    'canManageBindings',
    (query, signal) => imApi.bindings({ ...query, own: true }, signal)
  );
  const [creating, setCreating] = useState(false);
  const [channel, setChannel] = useState(pending?.channelId ?? '');
  const [subject, setSubject] = useState(pending?.externalSubject ?? '');
  const trigger = useRef<HTMLButtonElement>(null);
  const panelId = useId();
  useOverlayFocusRestore(creating, trigger.current);
  const paging = useImPageFocus(scope.busy, load);
  const allowed = availability?.enabled && availability.canManageBindings;
  const submitting = scope.busy && Boolean(pending);

  function finish() {
    setCreating(false);
    setSubject('');
    setChannel('');
    scope.setError('');
    recovery.clear();
  }

  function submit(proof: string) {
    void scope.run(signal => {
      recovery.begin({ channelId: channel, externalSubject: subject });
      return imApi.bindSelf(channel, { externalSubject: subject, proof }, signal);
    }, row => {
      setRows(old => [row, ...old.filter(item => item.id !== row.id)]);
      finish();
    }, error => { if (isAgentMutationRejected(error)) recovery.clear(); });
  }

  function actions(row: ImBinding) {
    if (row.principalId !== userId || row.status === 'REVOKED') return null;
    if (pending && row.status === 'ACTIVE' && row.channelId === pending.channelId && row.externalSubject === pending.externalSubject) {
      return <Button key="accept" disabled={scope.busy} onClick={event => {
        paging.rememberRow(event.currentTarget);
        finish();
      }}>使用匹配的已有绑定</Button>;
    }
    return <>
      {row.status === 'PENDING' && <Button type="primary" disabled={scope.busy} onClick={event => {
        paging.rememberRow(event.currentTarget);
        void scope.run(signal => imApi.activateBinding(row.id, signal), replaceRow);
      }}>激活我的绑定</Button>}
      <Button disabled={scope.busy} onClick={event => {
        paging.rememberRow(event.currentTarget);
        void scope.run(signal => imApi.revokeBinding(row.id, signal), () => replaceRow({ ...row, status: 'REVOKED' }));
      }}>撤销我的绑定</Button>
    </>;
  }

  return <div className="im-workbench" {...paging.group}>
    <ImWorkbenchHeader title="我的外部身份绑定" description="关联外部渠道身份，在渠道与当前账号之间建立可信连接。" actions={allowed && <>
      <Button icon={<ReloadOutlined aria-hidden="true" />} loading={scope.busy} disabled={scope.busy} aria-busy={scope.busy}
        onClick={event => { paging.remember(event.currentTarget); void load(true); }}>刷新我的绑定</Button>
      <Button ref={trigger} type="primary" icon={<PlusOutlined aria-hidden="true" />} disabled={creating}
        aria-disabled={creating || submitting} aria-expanded={creating} aria-controls={creating ? panelId : undefined}
        onClick={() => { if (!submitting) setCreating(true); }}>自助绑定外部身份</Button>
    </>} />
    {recovery.error && <Alert type="error" message={recovery.error} />}
    {scope.error && <Alert type="error" showIcon message={scope.error}
      action={!availability && !scope.denied && (
        <Button loading={scope.busy} onClick={checkAvailability}>重新读取权限</Button>
      )} />}
    {!availability && !scope.error && <p role="status">加载绑定权限中</p>}
    {availability && !allowed && <Alert type="warning" message="当前范围未开放身份绑定" />}
    {allowed && <>
      <Alert type="info" showIcon message="管理员提议需目标本人激活；自助绑定需渠道签发的当前证明。" />
      {pending && !creating && !submitting && <Alert type="warning" message={`有待核对的自助绑定：${pending.externalSubject}；请刷新列表或打开自助绑定查看`} />}
      {creating && <ImSelfBindingForm panelId={panelId} saving={scope.busy} locked={scope.denied || Boolean(recovery.error)}
        unconfirmed={Boolean(pending)} channel={channel} subject={subject} setChannel={setChannel} setSubject={setSubject}
        submit={submit} close={() => setCreating(false)} />}
      {more !== undefined && !rows.length && !scope.busy && !scope.error && <ImEmpty description="暂无我的绑定" />}
      {!scope.denied && rows.length > 0 && <div className="im-list">
        {rows.map(row => <article className="im-list-row" key={row.id} {...paging.row}>
          <div className="im-row-main">
            <div className="im-row-heading">
              <strong>{row.externalSubject}</strong>
              <Tag color={row.status === 'PENDING' ? 'warning' : row.status === 'ACTIVE' ? 'success' : 'default'}>
                {row.status === 'PENDING' ? '待本人激活' : row.status === 'ACTIVE' ? '已激活' : '已撤销'}
              </Tag>
            </div>
            <div className="im-row-meta"><span>渠道 · {row.channelId.slice(-6)}</span><span>绑定于 {row.boundAt}</span></div>
          </div>
          <div className="im-toolbar">{actions(row)}</div>
        </article>)}
      </div>}
      {more && !scope.denied && <Button className="im-list-more" {...paging.next}>加载更多我的绑定</Button>}
    </>}
  </div>;
}

export function ImBindingWorkbench({ userId }: { userId: string }) {
  const version = useSyncExternalStore(subscribeAuthSession, getAuthSessionVersion, getAuthSessionVersion);
  return <BindingScope key={`${version}:${userId}`} userId={userId} />;
}
