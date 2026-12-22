import { Alert, Button, Card, Space, Select, Checkbox } from 'antd';
import { useState } from 'react';
import type { ImMember } from '../../entities/im/messages';
import type { ImUser } from '../../entities/im/catalog';
import { imApi } from '../../shared/api/im/imApi';
import { memberLabel } from './imUi';
import { useImControlScope } from './useImControlScope';

export function ImMemberControls({ id, members, onChanged }: { id: string; members: ImMember[]; onChanged: () => void }) {
  const scope = useImControlScope(); const [open, setOpen] = useState(false);
  const [users, setUsers] = useState<ImUser[]>([]); const [more, setMore] = useState(true);
  const [target, setTarget] = useState(''); const [handler, setHandler] = useState(false);
  const load = () => scope.run((signal) => imApi.memberCandidates({ after: users.at(-1)?.id ?? '0', limit: 20 }, signal), (rows) => { setUsers([...users, ...rows]); setMore(rows.length > 0); });
  if (!open) return <Button onClick={() => { setOpen(true); void load(); }}>管理会话成员</Button>;
  return <Card size="small" title="成员管理" extra={<Button onClick={() => setOpen(false)}>关闭成员管理</Button>}>
    {scope.error && <Alert type="error" message={scope.error} />}
    <Space direction="vertical" style={{ width: '100%' }}>
      <label className="im-field">候选成员 <Select loading={scope.busy} aria-label="候选成员" value={(target) || undefined} onChange={(value = '') => setTarget(value)} style={{ width: '100%' }} showSearch optionFilterProp="label" placeholder="请选择" notFoundContent="暂无可用选项" allowClear options={[...(!scope.denied ? users.map((user) => ({ value: user.id, label: `${user.displayName} · ${user.id.slice(-6)}` })) : [])]} /></label>
      {more && <Button disabled={scope.busy} onClick={() => { void load(); }}>加载更多候选成员</Button>}
      {!users.length && !scope.busy && <span>暂无可用候选成员</span>}
      <Checkbox checked={handler} onChange={(e) => setHandler(e.target.checked)} >可作为处理人（还需处理权限）</Checkbox>
      <Button type="primary" disabled={!target || scope.busy} onClick={() => { void scope.run((signal) => imApi.setMember(id, { principalId: target, active: true, handler }, signal), onChanged); }}>绑定成员</Button>
      {members.filter((member) => member.active).map((member) => <Space wrap key={member.id}><span>{memberLabel(member)}</span><Button disabled={scope.busy} onClick={() => { void scope.run((signal) => imApi.setMember(id, { principalId: member.principalId, active: false, handler: member.handler }, signal), onChanged); }}>移除 {memberLabel(member)}</Button></Space>)}
    </Space>
  </Card>;
}
