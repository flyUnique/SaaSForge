import { Button, Card, Flex, Tag } from 'antd';
import { useEffect, useRef, useState } from 'react';
import type { ImRoute } from '../../entities/im/catalog';
import type { ImProvider, ImProviderChannel, ImProviderMode } from '../../entities/im/providerChannels';
import { imApi } from '../../shared/api/im/imApi';
import { ImChannelBindings } from './ImChannelBindings';
import { ImProviderChannelConfiguration } from './ImProviderChannelConfiguration';
import { ImProviderCopyValue } from './ImProviderConnectionFields';
import { imCursors } from './imHelpers';
import { useImEditFocus } from './useImEditFocus';
import { useImPageFocus } from './useImPageFocus';
import { useImControlScope } from './useImControlScope';

export const imProviderModes: Record<ImProviderMode, string> = { WEBHOOK: 'Webhook 回调', STREAM: '长连接', POLLING: '轮询' };
const runtimeLabels: Record<ImProviderChannel['runtime'], string> = {
  DISABLED: '已停用', WAITING_CALLBACK: '等待回调', LAST_CALLBACK_RECEIVED: '已收到回调',
  RETRYING: '正在重试', RUNNING: '运行中', WAITING_CONNECTION: '等待连接'
};
const pageSize = 20;

export function useImProviderChannels(enabled: boolean) {
  const scope = useImControlScope();
  const [catalog, setCatalog] = useState<ImProvider[]>([]);
  const [rows, setRows] = useState<ImProviderChannel[]>([]);
  const [after, setAfter] = useState('0');
  const [more, setMore] = useState(false);
  const changes = useRef(0);

  function acceptPage(next: ImProviderChannel[], reset: boolean) {
    setRows(current => reset ? next : [...current, ...next.filter(item => !current.some(row => row.id === item.id))]);
    setAfter(next.at(-1)?.id ?? (reset ? '0' : after));
    setMore(next.length === pageSize);
  }

  function refresh() {
    const baseline = changes.current;
    return scope.run(signal => Promise.all([imApi.providers(signal), imApi.providerChannels({ after: '0', limit: pageSize }, signal)]),
      ([providers, next]) => { setCatalog(providers); if (changes.current === baseline) acceptPage(next, true); });
  }

  useEffect(() => {
    if (enabled) void refresh();
    // ChannelScope remounts on an auth change. Further reads follow an explicit refresh or page request.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [enabled]);

  function loadMore() {
    const baseline = changes.current;
    return scope.run(signal => imApi.providerChannels({ after, limit: pageSize }, signal), next => {
      if (changes.current === baseline) acceptPage(next, false);
    });
  }

  function acceptChannel(channel: ImProviderChannel) {
    changes.current++;
    setRows(current => current.some(row => row.id === channel.id)
      ? current.map(row => row.id === channel.id ? channel : row) : [channel, ...current]);
  }

  function toggle(channel: ImProviderChannel) {
    return scope.run(signal => imApi.channelStatus(channel.id, {
      status: channel.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE', version: channel.version
    }, signal), updated => {
      changes.current++;
      setRows(current => current.map(row => row.id === updated.id ? {
        ...row, status: updated.status, version: updated.version,
        runtime: updated.status === 'DISABLED' ? 'DISABLED' : row.mode === 'WEBHOOK' ? 'WAITING_CALLBACK' : 'WAITING_CONNECTION'
      } : row));
      // A status receipt lacks runtime details. Recheck this channel, without resetting the list cursor.
      const baseline = changes.current;
      void scope.run(signal => imApi.providerChannels(imCursors.target(updated.id), signal), ([fresh]) => {
        if (baseline !== changes.current) return;
        if (fresh?.id !== updated.id) setRows(current => current.filter(item => item.id !== updated.id));
        else if (BigInt(fresh.version) >= BigInt(updated.version)) {
          setRows(current => current.map(item => item.id === fresh.id ? fresh : item));
        }
      });
    });
  }

  return { ...scope, catalog, rows, more, refresh, loadMore, acceptChannel, toggle };
}

export function ImProviderChannelCards({ channels, catalog, routes, canReadBindings, busy, more, onMore, onToggle, onUpdated }: {
  channels: ImProviderChannel[]; catalog: ImProvider[]; routes: ImRoute[]; canReadBindings: boolean;
  busy: boolean; more: boolean; onMore: () => void; onToggle: (channel: ImProviderChannel) => void; onUpdated: (channel: ImProviderChannel) => void;
}) {
  const [editing, setEditing] = useState<string>();
  const editButton = useImEditFocus(editing);
  const paging = useImPageFocus(busy, onMore);
  useEffect(() => {
    if (editing && !channels.some(item => item.id === editing)) setEditing(undefined);
  }, [channels, editing]);
  if (!channels.length && !more) return null;
  return <Flex vertical gap={16} {...paging.group} role="region" aria-label="平台渠道">
    <div className="im-card-grid">{channels.map(channel => {
      const provider = catalog.find(item => item.id === channel.provider);
      const route = routes.find(item => item.definitionId === channel.definitionId && item.alias === channel.alias);
      const active = channel.status === 'ACTIVE';
      const configuration = provider?.modes.find(item => item.mode === channel.mode);
      return <Card {...paging.row} className="im-panel" key={channel.id} title={`${provider?.label ?? channel.provider} · ${channel.accountId}`}
        extra={<Tag color={active ? 'success' : 'default'}>{active ? '已启用' : '已停用'}</Tag>}>
        <div className="im-channel-content"><dl className="im-facts">
          <dt>Agent 路由</dt><dd>{route?.definitionName ?? 'Agent 定义'} · {channel.alias}</dd>
          <dt>连接方式</dt><dd>{imProviderModes[channel.mode]}</dd>
          {active && <><dt>运行状态</dt><dd>{runtimeLabels[channel.runtime]}</dd></>}
          {channel.lastEventAt && <><dt>最近收到消息</dt><dd>{channel.lastEventAt}</dd></>}
          <dt>允许的群组</dt><dd>{channel.allowedGroups.length ? channel.allowedGroups.join('、') : '未开放群组'}</dd>
          {channel.mode === 'WEBHOOK' && <><dt>回调地址</dt><dd><ImProviderCopyValue label="回调地址"
            value={new URL(imApi.providerCallbackPath(channel.publicKey), window.location.origin).toString()} /></dd></>}
        </dl>
        <div className="im-toolbar"><Button disabled={busy || editing === channel.id} onClick={event => { paging.remember(event.currentTarget); onToggle(channel); }}>{active ? '停用渠道' : '启用渠道'}</Button>
          {configuration && editing !== channel.id && <Button ref={editButton(channel.id)} disabled={busy || Boolean(editing)} onClick={() => setEditing(channel.id)}>编辑平台配置</Button>}
        </div>
        {configuration && editing === channel.id && <ImProviderChannelConfiguration channel={channel} fields={configuration.fields}
          refreshing={busy} onClose={() => setEditing(undefined)} onSaved={updated => { onUpdated(updated); setEditing(undefined); }} />}
        <ImChannelBindings channelId={channel.id} canReadBindings={canReadBindings} />
        </div>
      </Card>;
    })}</div>
    {more && <Button className="im-list-more" {...paging.next}>加载更多平台渠道</Button>}
  </Flex>;
}
