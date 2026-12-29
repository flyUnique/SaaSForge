import { Alert, Button, Select, Space, Typography } from 'antd';
import { useEffect, useState } from 'react';
import type { FileParsingToolDebugApi, ToolDebugTarget, ToolDebugTargetPage } from '../../../shared/api/fileParsingToolDebugApi';
import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { toolDebugError } from './useFileParseToolDebug';

export function ToolDebugTargetPicker({ kind, api, disabled, onChange }: { kind: 'OCR' | 'AI'; api: FileParsingToolDebugApi; disabled: boolean; onChange: (value: ToolDebugTarget | undefined) => void }) {
  const epoch = useRequestEpoch();
  const [pageNo, setPageNo] = useState(1);
  const [revision, setRevision] = useState(0);
  const [page, setPage] = useState<ToolDebugTargetPage>();
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(true);
  const [selected, setSelected] = useState<ToolDebugTarget>();
  const { pager } = usePageStepFocus(loading);
  function move(delta: number) {
    setLoading(true);
    setPageNo(current => current + delta);
  }
  useEffect(() => {
    const current = epoch.begin('targets'), controller = new AbortController(); setLoading(true); setError(undefined);
    void api.targets(kind, pageNo, controller.signal).then(value => { if (current()) setPage(value); }).catch(failure => { if (current()) setError(toolDebugError(failure)); }).finally(() => { if (current()) setLoading(false); });
    return () => { controller.abort(); epoch.invalidate('targets'); };
  }, [api, kind, pageNo, revision, epoch]);
  const options = [...(selected && !page?.items.some(item => item.targetId === selected.targetId) ? [selected] : []), ...(page?.items ?? [])];
  return <Space direction="vertical" style={{ width: '100%' }}>
    <Typography.Text strong>{kind} 授权目标</Typography.Text>
    {error && <Alert type="error" showIcon message={error} action={<Button onClick={() => setRevision(value => value + 1)}>重试目录</Button>} />}
    <Select aria-label={`${kind} 授权目标`} showSearch optionFilterProp="label" style={{ width: '100%' }} value={selected?.targetId} disabled={disabled || loading || !!error} loading={loading} placeholder="选择当前有权使用的目标" notFoundContent="暂无有权使用的目标" options={options.map(item => ({ value: item.targetId, label: item.label }))} onChange={id => { const value = options.find(item => item.targetId === id); setSelected(value); onChange(value); }} />
    <Space wrap {...pager}>
      <Button disabled={disabled || loading || pageNo === 1} onClick={() => move(-1)}>上一页目标</Button>
      <Button disabled={disabled || loading || !page || BigInt(pageNo * page.pageSize) >= BigInt(page.total)} onClick={() => move(1)}>下一页目标</Button>
    </Space>
    <Typography.Text type="secondary">目标由当前授权目录提供，执行前由服务端重新校验并冻结。</Typography.Text>
  </Space>;
}
