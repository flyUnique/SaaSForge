import { Alert, Button, Select, Space, Typography, type RefSelectProps } from 'antd';
import { forwardRef, useEffect, useImperativeHandle, useRef, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { DEFAULT_PAGE_SIZE } from '../../shared/api/pageTypes';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import type { ResourceFieldProps } from '../../shared/ui/ResourceSelectField';
import { listNotificationDeliveryOptions } from '../../shared/api/notificationApi';
import type { NotificationDeliveryOptions, NotificationMqTarget } from '../../shared/api/notificationApi';

export type NotificationMqTargetSelectHandle = { validate: () => void };
const appDefault = '__APP_DEFAULT__';
const automatic = '自动选择（应用默认 MQ / 后台线程）';
function targetLabel(target: NotificationMqTarget) {
  return `${target.name} (${target.code}) · ${target.brokerType} · ${target.destinationLabel}`;
}

type TargetFieldProps = Pick<ResourceFieldProps, 'id' | 'aria-required' | 'aria-invalid' | 'aria-describedby'>;

export const NotificationMqTargetSelect = forwardRef<NotificationMqTargetSelectHandle, TargetFieldProps & {
  active: boolean; identity?: string; value?: string | null; disabled?: boolean; onChange?: (value: string | null) => void;
}>(function NotificationMqTargetSelect({ active, identity, value = null, disabled, onChange, ...field }, ref) {
  const { sessionVersion } = useAuth();
  const requests = useRequestEpoch();
  const [options, setOptions] = useState<NotificationDeliveryOptions>();
  const [keyword, setKeyword] = useState('');
  const [page, setPage] = useState(1);
  const [retry, setRetry] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  const selector = useRef<RefSelectProps>(null);
  const [expanded, setExpanded] = useState(false);
  const paging = useActionGroupFocus(loading);

  useEffect(() => {
    setOptions(undefined); setKeyword(''); setPage(1); setError(false);
    return () => requests.invalidate('targets');
  }, [active, identity, sessionVersion, requests]);
  useEffect(() => {
    if (!active) { setExpanded(false); return; }
    const current = requests.begin('targets');
    setLoading(true); setError(false);
    void listNotificationDeliveryOptions({ keyword: keyword || undefined, selectedCode: value, pageNo: page, pageSize: DEFAULT_PAGE_SIZE })
      .then(result => { if (current()) setOptions(result); })
      .catch(() => { if (current()) setError(true); })
      .finally(() => { if (current()) setLoading(false); });
    return () => requests.invalidate('targets');
  }, [active, identity, sessionVersion, requests, keyword, page, retry, value]);
  useImperativeHandle(ref, () => ({ validate() {
    if (loading || !options || error) throw new Error('请先加载并确认通知执行方式与目标。');
    if (value && (!options.canSelectTarget || options.selectedTarget?.code !== value)) throw new Error('指定 MQ 目标不可用或没有使用权限，请重新选择。');
    if (!value && options.defaultState === 'UNAVAILABLE') throw new Error('应用默认 MQ 目标不可用，请恢复、改选或明确取消默认。');
  } }), [loading, options, error, value]);
  if (!active) return null;
  const ready = !error && !loading && options;
  const selected = value && options?.selectedTarget?.code === value ? options.selectedTarget : undefined;
  const choices = ready ? ready.items.map(target => ({ value: target.code, label: targetLabel(target) })) : [];
  if (!keyword && ready) choices.unshift({ value: appDefault, label: automatic });

  function search(next: string) {
    if (next === keyword) return;
    setKeyword(next);
    setPage(1);
    setLoading(true);
    setError(false);
  }

  function turn(trigger: HTMLElement, next: number) {
    paging.remember(trigger);
    paging.focusResult(() => {
      if (trigger.isConnected && !trigger.matches(':disabled')) return trigger;
      const group = paging.group.ref.current;
      return group?.querySelector<HTMLButtonElement>('button[data-mq-step]:enabled')
        ?? group?.querySelector<HTMLInputElement>('input[role="combobox"]:enabled');
    });
    setLoading(true);
    setError(false);
    if (next === page) setRetry(current => current + 1);
    else setPage(next);
  }

  return <Space direction="vertical" size={8} style={{ width: '100%' }}>
    <div {...paging.group}>
      <Select {...field} ref={selector} aria-label="MQ 发送目标" style={{ width: '100%' }} value={value ?? appDefault} loading={loading}
        disabled={disabled || !options?.canSelectTarget} showSearch filterOption={false} options={choices}
        labelRender={() => !value ? automatic : selected ? targetLabel(selected) : value}
        searchValue={expanded ? keyword : ''}
        onOpenChange={setExpanded}
        onInputKeyDown={event => { if (event.key === 'Escape') search(''); }}
        onSearch={text => {
          // Closing the popup clears rc-select's search. Keep the query when moving to the external pager.
          if (text || expanded) search(text);
        }}
        onSelect={() => search('')}
        onChange={code => onChange?.(code === appDefault ? null : code)}
        notFoundContent={loading ? '正在加载目标…' : error ? 'MQ 目标加载失败' : '没有匹配的可用目标'} />
      {keyword && <Space wrap style={{ display: 'flex', marginTop: 8 }}>
        <Typography.Text type="secondary" style={{ overflowWrap: 'anywhere' }}>筛选：{keyword}</Typography.Text>
        <Button size="small" disabled={disabled} onClick={() => { selector.current?.focus(); search(''); }}>清除目标筛选</Button>
      </Space>}
      {error ? <Alert type="error" showIcon message="MQ 目标加载失败，当前选择已保留。"
        action={<Button data-mq-step="" onClick={event => turn(event.currentTarget, page)} disabled={disabled}>重试加载目标</Button>} /> : null}
      {options?.canSelectTarget && !error && <Space wrap style={{ marginTop: 8 }}>
        <Button size="small" disabled={disabled || loading || page <= 1} data-mq-step="" onClick={event => turn(event.currentTarget, page - 1)}>上一页</Button>
        <Typography.Text type="secondary">{loading ? '正在加载目标…' : `第 ${options.pageNo} 页 · ${options.total} 个目标`}</Typography.Text>
        <Button size="small" disabled={disabled || loading || page * options.pageSize >= options.total} data-mq-step="" onClick={event => turn(event.currentTarget, page + 1)}>下一页</Button>
      </Space>}
    </div>
    {value && <Button size="small" disabled={disabled || loading}
      onClick={() => { selector.current?.focus(); search(''); onChange?.(null); }}>{automatic}</Button>}
    {!value && ready && ready.defaultState === 'UNCONFIGURED' ? <Alert type="info" showIcon message="未配置应用默认 MQ，将使用后台线程（THREAD）发送。" /> : null}
    {!value && ready && ready.defaultState === 'AVAILABLE' ? <Alert type="info" showIcon message={`将使用应用默认 MQ：${ready.defaultTarget?.name} · ${ready.defaultTarget?.brokerType} · ${ready.defaultTarget?.destinationLabel}`} /> : null}
    {!value && ready && ready.defaultState === 'UNAVAILABLE' ? <Alert type="error" showIcon message="应用默认 MQ 目标不可用，请恢复、改选或明确取消默认。" /> : null}
    {options && !options.canSelectTarget ? <Typography.Text type="secondary">没有指定 MQ 目标的使用权限，仍可自动选择应用默认 MQ 或后台线程。</Typography.Text> : null}
    {value && ready && !selected ? <Alert type="error" showIcon message={`所选目标 ${value} 当前不可用或没有使用权限，请重新选择或清除。`} /> : null}
    {value && selected ? <Typography.Text type="secondary">指定 MQ：{selected.brokerType} · {selected.destinationLabel}</Typography.Text> : null}
  </Space>;
});
