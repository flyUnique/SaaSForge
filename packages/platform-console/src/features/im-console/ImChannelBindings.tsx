import { Alert, Button, Card, Input, Tag, Select } from 'antd';
import { useState } from 'react';
import type { ImBinding, ImUser } from '../../entities/im/catalog';
import { isAgentMutationRejected } from '../agent-console/mutationOutcome';
import { imApi } from '../../shared/api/im/imApi';
import * as w from '../../shared/api/wire';
import { useImUnkeyedRecovery } from './useImUnkeyedRecovery';
import { useImControlScope } from './useImControlScope';

export function ImChannelBindings({ channelId, canReadBindings }: { channelId: string; canReadBindings: boolean }) {
  const recovery = useImUnkeyedRecovery(`propose-binding:${channelId}`, w.record({ channelId: w.id, externalSubject: w.text, targetId: w.id }));
  const unknown = Boolean(recovery.snapshot);
  const scope = useImControlScope(); const [open, setOpen] = useState(false); const [users, setUsers] = useState<ImUser[]>([]); const [moreUsers, setMoreUsers] = useState(true);
  const [rows, setRows] = useState<ImBinding[]>([]); const [more, setMore] = useState(true); const [target, setTarget] = useState(recovery.snapshot?.targetId ?? ''); const [subject, setSubject] = useState(recovery.snapshot?.externalSubject ?? ''); const [receipt, setReceipt] = useState<ImBinding>();
  const loadUsers = () => scope.run((signal) => imApi.users({ after: users.at(-1)?.id ?? '0', limit: 20 }, signal), (next) => { setUsers([...users, ...next]); setMoreUsers(next.length > 0); });
  const load = (reset = false) => scope.run((signal) => imApi.channelBindings(channelId, { own: false, after: reset ? '0' : rows.at(-1)?.id ?? '0', limit: 20 }, signal), (next) => { setRows(reset ? next : [...rows, ...next]); setMore(next.length > 0); });
  return <><div className="im-toolbar"><Button onClick={() => { setOpen(true); if (!users.length) void loadUsers(); if (canReadBindings && !rows.length) void load(); }}>管理渠道身份</Button></div>
    {recovery.error && <Alert type="error" message={recovery.error} />}
    {unknown && <Alert type="warning" message={canReadBindings ? '原提议结果未确认，刷新渠道绑定核对；保留原身份与目标' : '原提议结果未确认；当前权限不能读取绑定列表，保留原身份与目标等待核对'} />}
    {open && <Card className="im-panel" size="small" title="管理员提议绑定" extra={<Button type="text" onClick={() => setOpen(false)}>关闭渠道身份</Button>}>
    {scope.error && <Alert type="error" message={scope.error} />}
    <div className="im-form"><p className="im-help">提议不会代替目标本人激活。目标需在自己的身份绑定页面完成激活。</p><label className="im-field">目标用户 <Select loading={scope.busy} aria-label="目标用户" disabled={unknown} value={(target) || undefined} onChange={(value = '') => setTarget(value)} style={{ width: '100%' }} showSearch optionFilterProp="label" placeholder="请选择" notFoundContent="暂无可用选项" allowClear options={[...(!scope.denied ? users.map((user) => ({ value: user.id, label: `${user.displayName} · ${user.id.slice(-6)}` })) : [])]} /></label>
      {moreUsers && <Button disabled={scope.busy} onClick={() => { void loadUsers(); }}>加载更多目标用户</Button>}
      <label className="im-field">提议的外部身份<Input aria-label="提议的外部身份" disabled={unknown} value={subject} maxLength={256} onChange={(e) => setSubject(e.target.value)} /></label>
      <Button type="primary" disabled={!subject.trim() || !target || scope.busy || unknown || Boolean(recovery.error)} onClick={() => { void scope.run((signal) => { recovery.begin({ channelId, externalSubject: subject, targetId: target }); return imApi.proposeBinding(channelId, { externalSubject: subject, targetId: target }, signal); }, (row) => { setReceipt(row); recovery.clear(); }, (e) => { if (isAgentMutationRejected(e)) recovery.clear(); }); }}>提议绑定</Button>
      {receipt && <Alert type="info" message={`${receipt.externalSubject} · ${receipt.status === 'PENDING' ? '等待目标本人激活' : receipt.status}`} />}
      {!scope.denied && rows.map((row) => <div className="im-queue-row" key={row.id}><strong>{row.externalSubject}</strong><span>{users.find((u) => u.id === row.principalId)?.displayName ?? '用户姓名尚未加载'} <Tag color={row.status === 'ACTIVE' ? 'success' : row.status === 'PENDING' ? 'warning' : 'default'}>{row.status === 'ACTIVE' ? '已激活' : row.status === 'PENDING' ? '待本人激活' : '已撤销'}</Tag></span><div className="im-toolbar">{!scope.denied && unknown && row.externalSubject === subject && row.principalId === target && <Button onClick={() => { recovery.clear(); setReceipt(row); }}>使用匹配的已有提议</Button>}{row.status !== 'REVOKED' && <Button disabled={scope.busy} onClick={() => { void scope.run((signal) => imApi.revokeBinding(row.id, signal), () => {
        setRows(current => current.map(item => item.id === row.id ? { ...item, status: 'REVOKED' } : item));
        setReceipt(current => current?.id === row.id ? undefined : current);
      }); }}>撤销此渠道绑定</Button>}</div></div>)}
      <div className="im-toolbar">{canReadBindings && <Button disabled={scope.busy} onClick={() => { void load(true); }}>刷新渠道绑定</Button>}{canReadBindings && more && <Button disabled={scope.busy} onClick={() => { void load(); }}>加载更多渠道绑定</Button>}</div>
    </div>
  </Card>}</>;
}
