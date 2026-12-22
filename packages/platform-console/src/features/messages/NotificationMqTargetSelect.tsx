import { Alert, Button, Select, Space, Typography } from 'antd';
import { forwardRef, useEffect, useImperativeHandle, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { listNotificationDeliveryOptions } from '../../shared/api/notificationApi';
import type { NotificationDeliveryOptions } from '../../shared/api/notificationApi';

export type NotificationMqTargetSelectHandle = { validate: () => void };
const appDefault = '__APP_DEFAULT__';
export const NotificationMqTargetSelect = forwardRef<NotificationMqTargetSelectHandle, {
  active: boolean; identity?: string; value?: string | null; disabled?: boolean; onChange?: (value: string | null) => void;
}>(function NotificationMqTargetSelect({ active, identity, value = null, disabled, onChange }, ref) {
  const { sessionVersion } = useAuth();
  const requests = useRequestEpoch();
  const [options, setOptions] = useState<NotificationDeliveryOptions>();
  const [keyword, setKeyword] = useState('');
  const [page, setPage] = useState(1);
  const [retry, setRetry] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  useEffect(() => {
    setOptions(undefined); setKeyword(''); setPage(1); setError(false);
    return () => requests.invalidate('targets');
  }, [active, identity, sessionVersion, requests]);
  useEffect(() => {
    if (!active) return;
    const current = requests.begin('targets');
    setLoading(true); setError(false);
    void listNotificationDeliveryOptions({ keyword: keyword || undefined, selectedCode: value, pageNo: page, pageSize: 20 })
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
  const selected = options?.selectedTarget;
  const choices = [
    { value: appDefault, label: '自动选择（应用默认 MQ / 后台线程）' },
    ...(options?.items ?? []).map(target => ({ value: target.code, label: `${target.name} (${target.code}) · ${target.brokerType} · ${target.destinationLabel}` }))
  ];
  if (value && !choices.some(choice => choice.value === value)) choices.push({ value, label: selected ? `${selected.name} (${selected.code}) · ${selected.brokerType} · ${selected.destinationLabel}` : value });
  return <Space direction="vertical" size={8} style={{ width: '100%' }}>
    {error ? <Alert type="error" showIcon message="MQ 目标加载失败，当前选择已保留。" action={<Button onClick={() => setRetry(current => current + 1)} disabled={disabled || loading}>重试加载目标</Button>} /> : null}
    <Select aria-label="MQ 发送目标" style={{ width: '100%' }} value={value ?? appDefault} loading={loading}
      disabled={disabled || !options?.canSelectTarget} showSearch filterOption={false} options={choices}
      onSearch={text => { setKeyword(text); setPage(1); }}
      onChange={code => onChange?.(code === appDefault ? null : code)}
      notFoundContent={loading ? '正在加载目标…' : '没有匹配的可用目标'} />
    {value && <Button size="small" disabled={disabled || loading} onClick={() => onChange?.(null)}>自动选择（应用默认 MQ / 后台线程）</Button>}
    {!value && options?.defaultState === 'UNCONFIGURED' ? <Alert type="info" showIcon message="未配置应用默认 MQ，将使用后台线程（THREAD）发送。" /> : null}
    {!value && options?.defaultState === 'AVAILABLE' ? <Alert type="info" showIcon message={`将使用应用默认 MQ：${options.defaultTarget?.name} · ${options.defaultTarget?.brokerType} · ${options.defaultTarget?.destinationLabel}`} /> : null}
    {!value && options?.defaultState === 'UNAVAILABLE' ? <Alert type="error" showIcon message="应用默认 MQ 目标不可用，请恢复、改选或明确取消默认。" /> : null}
    {options && !options.canSelectTarget ? <Typography.Text type="secondary">没有指定 MQ 目标的使用权限，仍可自动选择应用默认 MQ 或后台线程。</Typography.Text> : null}
    {value && options && !selected ? <Alert type="error" showIcon message={`所选目标 ${value} 当前不可用或没有使用权限，请重新选择或清除。`} /> : null}
    {value && selected ? <Typography.Text type="secondary">指定 MQ：{selected.brokerType} · {selected.destinationLabel}</Typography.Text> : null}
    {options?.canSelectTarget ? <Space wrap>
      <Button size="small" disabled={disabled || loading || page <= 1} onClick={() => setPage(current => current - 1)}>上一页</Button>
      <Typography.Text type="secondary">第 {page} 页 · {options.total} 个目标</Typography.Text>
      <Button size="small" disabled={disabled || loading || page * options.pageSize >= options.total} onClick={() => setPage(current => current + 1)}>下一页</Button>
    </Space> : null}
  </Space>;
});
