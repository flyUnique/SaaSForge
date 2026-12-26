import { Alert, Button, Card, Input, Tag, Select } from 'antd';
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { ImEmpty, ImWorkbenchHeader } from './ImWorkbenchHeader';
import { useState, useSyncExternalStore } from 'react';
import type { ImBindingChannel } from '../../entities/im/catalog';
import { getAuthSessionVersion, subscribeAuthSession } from '../../shared/api/authSessionStorage';
import { isAgentMutationRejected } from '../agent-console/mutationOutcome';
import { imApi } from '../../shared/api/im/imApi';
import * as w from '../../shared/api/wire';
import { useImUnkeyedRecovery } from './useImUnkeyedRecovery';
import { useImManagementList } from './useImManagementList';

function BindingScope({ userId }: { userId: string }) {
  const recovery = useImUnkeyedRecovery('self-binding', w.record({ channelId: w.id, externalSubject: w.text }));
  const unconfirmed = Boolean(recovery.snapshot);
  const { scope, availability, checkAvailability, rows, setRows, replaceRow, load, more } = useImManagementList(
    'canManageBindings',
    (query, signal) => imApi.bindings({ ...query, own: true }, signal)
  );
  const [creating, setCreating] = useState(false);
  const [channels, setChannels] = useState<ImBindingChannel[]>([]); const [moreChannels, setMoreChannels] = useState(true);
  const [channel, setChannel] = useState(recovery.snapshot?.channelId ?? ''); const [subject, setSubject] = useState(recovery.snapshot?.externalSubject ?? ''); const [proof, setProof] = useState('');
  const loadChannels = () => scope.run((signal) => imApi.bindingChannels({ after: channels.at(-1)?.id ?? '0', limit: 20 }, signal), (next) => { setChannels([...channels, ...next]); setMoreChannels(next.length > 0); });
  return <div className="im-workbench"><ImWorkbenchHeader title="我的外部身份绑定" description="关联外部渠道身份，在渠道与当前账号之间建立可信连接。" actions={availability?.enabled && availability.canManageBindings && <>
      <Button icon={<ReloadOutlined aria-hidden="true" />} loading={scope.busy} aria-busy={scope.busy} onClick={() => { void load(true); }}>刷新我的绑定</Button>
      <Button type="primary" icon={<PlusOutlined aria-hidden="true" />} onClick={() => { setCreating(true); if (!channels.length) void loadChannels(); }}>自助绑定外部身份</Button>
    </>} />
    {recovery.error && <Alert type="error" message={recovery.error} />}
    {scope.error && <Alert type="error" showIcon message={scope.error}
      action={!availability && !scope.denied && (
        <Button loading={scope.busy} onClick={checkAvailability}>重新读取权限</Button>
      )} />}
    {!availability && !scope.error && <p role="status">加载绑定权限中</p>}
    {availability && (!availability.enabled || !availability.canManageBindings) && <Alert type="warning" message="当前范围未开放身份绑定" />}
    {availability?.enabled && availability.canManageBindings && <>
      <Alert type="info" showIcon message="管理员提议需目标本人激活；自助绑定需渠道签发的当前证明。" />{unconfirmed && !creating && <Alert type="warning" message={`有待核对的自助绑定：${subject}；请刷新列表或打开自助绑定查看`} />}
      {creating && <Card className="im-panel" title="验证外部身份" extra={<Button type="text" onClick={() => { setCreating(false); setProof(''); }}>关闭自助绑定</Button>}><div className="im-form">
        <label className="im-field">签名渠道 <Select loading={scope.busy} aria-label="签名渠道" disabled={unconfirmed} value={(channel) || undefined} onChange={(value = '') => setChannel(value)} style={{ width: '100%' }} showSearch optionFilterProp="label" placeholder="请选择" notFoundContent="暂无可用选项" allowClear options={[...channels.map((c) => ({ value: c.id, label: `${c.name} · ${c.id.slice(-6)}` }))]} /></label>
        {moreChannels && <Button disabled={scope.busy} onClick={() => { void loadChannels(); }}>加载更多签名渠道</Button>}
        {!channels.length && !scope.busy && !scope.error && <span>暂无可绑定渠道</span>}
        <label className="im-field">外部身份<Input aria-label="外部身份" disabled={unconfirmed} value={subject} maxLength={256} onChange={(e) => setSubject(e.target.value)} placeholder="输入渠道中的本人身份" /></label>
        <label className="im-field">绑定证明<Input.Password aria-label="绑定证明" disabled={unconfirmed} value={proof} autoComplete="off" onChange={(e) => setProof(e.target.value)} placeholder="输入渠道签发的当前证明" /></label>
        {unconfirmed && <Alert type="warning" message="绑定请求结果未确认；刷新我的绑定核对原身份，不自动重复提交" />}
        <Button type="primary" disabled={scope.busy || unconfirmed || Boolean(recovery.error) || !channel || !subject.trim() || !proof} onClick={() => { void scope.run((signal) => { recovery.begin({ channelId: channel, externalSubject: subject }); return imApi.bindSelf(channel, { externalSubject: subject, proof }, signal); }, (row) => { setRows((old) => [row, ...old.filter((item) => item.id !== row.id)]); setProof(''); setCreating(false); recovery.clear(); }, (e) => { if (isAgentMutationRejected(e)) recovery.clear(); }); }}>验证并绑定</Button>
      </div></Card>}
      {more !== undefined && !rows.length && !scope.busy && !scope.error && <ImEmpty description="暂无我的绑定" />}
      {rows.length > 0 && <div className="im-list">{!scope.denied && rows.map((row) => <article className="im-list-row" key={row.id}><div className="im-row-main"><div className="im-row-heading"><strong>{row.externalSubject}</strong><Tag color={row.status === 'PENDING' ? 'warning' : row.status === 'ACTIVE' ? 'success' : 'default'}>{row.status === 'PENDING' ? '待本人激活' : row.status === 'ACTIVE' ? '已激活' : '已撤销'}</Tag></div><div className="im-row-meta"><span>渠道 · {row.channelId.slice(-6)}</span><span>绑定于 {row.boundAt}</span></div></div><div className="im-toolbar">
        {row.principalId === userId && row.status === 'PENDING' && <Button type="primary" disabled={scope.busy} onClick={() => { void scope.run((signal) => imApi.activateBinding(row.id, signal), replaceRow); }}>激活我的绑定</Button>}
        {row.principalId === userId && row.status !== 'REVOKED' && <Button disabled={scope.busy} onClick={() => { void scope.run((signal) => imApi.revokeBinding(row.id, signal), () => replaceRow({ ...row, status: 'REVOKED' })); }}>撤销我的绑定</Button>}
        {!scope.denied && unconfirmed && row.status !== 'REVOKED' && row.channelId === channel && row.externalSubject === subject && <Button onClick={() => { recovery.clear(); setCreating(false); setProof(''); }}>使用匹配的已有绑定</Button>}
      </div></article>)}</div>}
      {more && <Button className="im-list-more" disabled={scope.busy} onClick={() => { void load(); }}>加载更多我的绑定</Button>}
    </>}
  </div>;
}
export function ImBindingWorkbench({ userId }: { userId: string }) {
  const version = useSyncExternalStore(subscribeAuthSession, getAuthSessionVersion, getAuthSessionVersion);
  return <BindingScope key={`${version}:${userId}`} userId={userId} />;
}
