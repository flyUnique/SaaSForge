import { Alert, Button, Card, Space, Select, Checkbox } from 'antd';
import { useRef, useState } from 'react';
import type { ImMember } from '../../entities/im/messages';
import type { ImSetMember } from '../../entities/im/requests';
import type { ImUser } from '../../entities/im/catalog';
import { imApi } from '../../shared/api/im/imApi';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';
import { imCursors } from './imHelpers';
import { ImRecordDisclosure, useImRecords } from './ImRecordDisclosure';
import { memberLabel } from './imUi';
import { useImControlScope } from './useImControlScope';

type Props = { id: string; members: ImMember[]; onChanged: () => void };

export function ImMemberControls({ id, members, onChanged }: Props) {
  // A submitted membership change outlives the picker. Its candidate list and pending reads do not.
  const changes = useImControlScope();
  const actions = useActionGroupFocus(changes.busy);
  const toggle = useRef<HTMLButtonElement>(null);
  function update(trigger: HTMLElement, body: ImSetMember, close: () => void) {
    actions.remember(trigger);
    void changes.run(signal => imApi.setMember(id, body, signal), () => {
      actions.focusResult(() => toggle.current);
      close();
      onChanged();
    });
  }

  return <div {...actions.group}>
    {changes.error && <Alert type="error" message={changes.error} />}
    <ImRecordDisclosure key={id} label="管理会话成员" title="成员管理" triggerRef={toggle}>
      {close => <MemberEditor id={id} members={members} saving={changes.busy}
        update={(trigger, body) => update(trigger, body, close)} />}
    </ImRecordDisclosure>
  </div>;
}

function MemberEditor({ id, members, saving, update }: Pick<Props, 'id' | 'members'> & {
  saving: boolean; update: (trigger: HTMLElement, body: ImSetMember) => void;
}) {
  const [target, setTarget] = useState('');
  const [handler, setHandler] = useState(false);
  const { scope, rows: users, more, load } = useImRecords<ImUser>(
    id, (_, query, signal) => imApi.memberCandidates(query, signal), imCursors.ids
  );
  const paging = useActionGroupFocus(scope.busy);
  const busy = scope.busy || saving;
  const retry = Boolean(scope.error);

  function loadCandidates(trigger: HTMLElement) {
    paging.remember(trigger);
    paging.focusResult(() => {
      const group = paging.group.ref.current;
      const retryButton = group?.querySelector<HTMLButtonElement>('button[data-retry]');
      if (retryButton) return retryButton;
      if (!retry && trigger.isConnected) return trigger;
      return group?.querySelector<HTMLInputElement>('input[role="combobox"]');
    });
    void load();
  }

  if (scope.denied) return <Alert type="error" message={scope.error} description="请关闭后重新打开成员管理以核验权限" />;
  return <Card size="small" title="成员管理">
    {retry && <Alert type="error" message={scope.error} />}
    <div {...paging.group} role="group" aria-label="成员管理" aria-busy={busy}>
      <Space direction="vertical" style={{ width: '100%' }}>
        <label className="im-field">候选成员
          <Select loading={scope.busy} aria-label="候选成员" value={target || undefined}
            onChange={(value = '') => setTarget(value)} style={{ width: '100%' }} showSearch optionFilterProp="label"
            placeholder="请选择" notFoundContent="暂无可用选项" allowClear disabled={saving}
            options={users.map(user => ({ value: user.id, label: `${user.displayName} · ${user.id.slice(-6)}` }))} />
        </label>
        {(more || retry || scope.busy) && <Button disabled={busy} data-retry={retry || undefined}
          onClick={event => loadCandidates(event.currentTarget)}>
          {retry ? '重新加载候选成员' : '加载更多候选成员'}
        </Button>}
        {!users.length && !scope.busy && !retry && <span>暂无可用候选成员</span>}
        <Checkbox checked={handler} disabled={saving} onChange={event => setHandler(event.target.checked)}>
          可作为处理人（还需处理权限）
        </Checkbox>
        <Button type="primary" disabled={!target || busy} onClick={event => update(event.currentTarget, { principalId: target, active: true, handler })}>绑定成员</Button>
        {members.filter(member => member.active).map(member => <Space wrap key={member.id}>
          <span>{memberLabel(member)}</span>
          <Button disabled={busy} onClick={event => update(event.currentTarget, { principalId: member.principalId, active: false, handler: member.handler })}>移除 {memberLabel(member)}</Button>
        </Space>)}
      </Space>
    </div>
  </Card>;
}
