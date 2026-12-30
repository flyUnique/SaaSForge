import { Alert, Button, Card, Input, Select } from 'antd';
import { useState } from 'react';
import type { ImBindingChannel } from '../../entities/im/catalog';
import { imApi } from '../../shared/api/im/imApi';
import { useImRecordPages } from './ImRecordDisclosure';
import { imCursors, imFirstBy } from './imHelpers';
import { useImOptionFocus } from './useImPageFocus';

type Props = {
  panelId: string;
  channel: string;
  subject: string;
  saving: boolean;
  locked: boolean;
  unconfirmed: boolean;
  setChannel: (channel: string) => void;
  setSubject: (subject: string) => void;
  submit: (proof: string) => void;
  close: () => void;
};

/** A new opening can restore the channel and subject, never the proof or pending reads. */
export function ImSelfBindingForm({ panelId, channel, subject, saving, locked, unconfirmed, setChannel, setSubject, submit, close }: Props) {
  const [proof, setProof] = useState('');
  const { scope, rows, load, more } = useImRecordPages<ImBindingChannel>(async (query, signal) => {
    const page = await imApi.bindingChannels(query, signal);
    if (signal.aborted || query.after !== '0' || !channel || !page.length || page.some(row => row.id === channel)) return page;
    // Recheck a later selection without advancing the cursor past the first page.
    const [selected] = await imApi.bindingChannels(imCursors.target(channel), signal);
    return selected?.id === channel ? [selected, ...page] : page;
  }, imCursors.ids);
  const channels = imFirstBy(rows, row => row.id);
  const busy = scope.busy || saving;
  const retry = Boolean(scope.error);
  const choices = useImOptionFocus(busy, retry, load);
  const disabled = locked || unconfirmed;
  return <Card id={panelId} className="im-panel" title="验证外部身份"
    extra={<Button type="text" autoFocus onClick={close}>关闭自助绑定</Button>}>
    <div {...choices.group} className="im-form" aria-busy={busy}>
      {scope.error && <Alert type="error" message={scope.error} />}
      {!scope.denied && <>
        <label className="im-field">签名渠道
          <Select loading={scope.busy} aria-label="签名渠道" disabled={busy || disabled}
            value={unconfirmed ? channel : channels.get(channel)?.id} onChange={(value = '') => { setProof(''); setChannel(value); }}
            style={{ width: '100%' }} showSearch optionFilterProp="label" placeholder="请选择" notFoundContent="暂无可用选项" allowClear
            options={Array.from(channels.values(), item => ({ value: item.id, label: `${item.name} · ${item.id.slice(-6)}` }))} />
        </label>
        {(more || retry) && !disabled && <Button {...choices.next}>{retry ? '重试加载签名渠道' : '加载更多签名渠道'}</Button>}
        {!channels.size && !busy && !retry && <span>暂无可绑定渠道</span>}
      </>}
      <label className="im-field">外部身份
        <Input aria-label="外部身份" disabled={saving || disabled} value={subject} maxLength={256}
          onChange={event => setSubject(event.target.value)} placeholder="输入渠道中的本人身份" />
      </label>
      <label className="im-field">绑定证明
        <Input.Password aria-label="绑定证明" disabled={saving || disabled || scope.denied} value={proof} autoComplete="off"
          onChange={event => setProof(event.target.value)} placeholder="输入渠道签发的当前证明" />
      </label>
      {unconfirmed && !saving && <Alert type="warning" message="绑定请求结果未确认；刷新我的绑定核对原身份，不自动重复提交" />}
      <Button type="primary" disabled={busy || disabled || scope.denied || !channels.has(channel) || !subject.trim() || !proof.trim()}
        onClick={event => {
          choices.remember(event.currentTarget);
          choices.focusResult(() => choices.group.ref.current?.querySelector<HTMLInputElement>('input[aria-label="绑定证明"]:enabled')
            ?? choices.group.ref.current);
          submit(proof);
          setProof('');
        }}>验证并绑定</Button>
    </div>
  </Card>;
}
