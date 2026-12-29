import { Alert, Button, Select, Space } from 'antd';
import { useState } from 'react';
import type { ImNativeChannel } from '../../entities/im/catalog';
import { imApi } from '../../shared/api/im/imApi';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';
import { useImRecordPages } from './ImRecordDisclosure';
import { imCursors } from './imHelpers';

type Props = {
  canManage: boolean;
  saving: boolean;
  locked: boolean;
  create: (channel: ImNativeChannel) => void;
};

/** The drawer owns the selection and reads. The workbench owns the creation receipt. */
export function ImNativeChannelForm({ canManage, saving, locked, create }: Props) {
  const { scope, rows, setRows, more, load } = useImRecordPages(imApi.nativeChannels, imCursors.ids);
  const [channelId, setChannelId] = useState<string>();
  const channel = rows.find(item => item.id === channelId);
  const busy = scope.busy || saving;
  const paging = useActionGroupFocus(busy);

  function read(trigger: HTMLElement, reset: boolean) {
    paging.remember(trigger);
    if (reset) {
      setChannelId(undefined);
      setRows([]);
    } else {
      paging.focusResult(() => trigger.isConnected ? trigger
        : paging.group.ref.current?.querySelector<HTMLInputElement>('input[role="combobox"]'));
    }
    void load(reset);
  }

  if (scope.denied) return <Alert type="error" message={scope.error} description="请关闭后重新新建会话以核验权限" />;
  return <div {...paging.group} className="im-form" aria-busy={busy}>
    <p className="im-help">选择已启用的渠道，开始一段新的会话。</p>
    <label className="im-field">渠道
      <Select loading={scope.busy} disabled={busy || locked} aria-label="渠道" value={channelId}
        onChange={setChannelId} style={{ width: '100%' }} showSearch optionFilterProp="label"
        placeholder="请选择" notFoundContent="暂无可用选项" allowClear
        options={rows.map(item => ({ value: item.id, label: `${item.name} · ${item.alias}` }))} />
    </label>
    {scope.error && <Alert type="error" message={scope.error} />}
    {!rows.length && !busy && !scope.error && <Alert type="info" message="暂无可用原生渠道" description={canManage
      ? <>请先配置并启用原生渠道，再刷新渠道选项。<Button href="/platform/im/channels">配置原生渠道</Button></>
      : '请联系管理员配置并启用原生渠道，然后刷新渠道选项。'} />}
    <Space wrap>
      <Button disabled={busy || locked} onClick={event => read(event.currentTarget, true)}>刷新渠道选项</Button>
      {(more || scope.error) && <Button disabled={busy || locked} onClick={event => read(event.currentTarget, false)}>加载更多渠道</Button>}
    </Space>
    <Button type="primary" disabled={!channel || busy || locked} onClick={event => {
      if (!channel || busy || locked) return;
      paging.remember(event.currentTarget);
      create(channel);
    }}>创建会话</Button>
  </div>;
}
