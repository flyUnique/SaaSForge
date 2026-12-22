import { Button, Input, Space, Typography } from 'antd';
import { useId, useState } from 'react';

import { maxImpactPage } from '../../shared/api/agentImpactPage';
import { isComposingKey } from '../../shared/utils/keyboard';
import './ImpactPagination.css';

type Props = {
  pageNo: number;
  totalPages: string;
  disabled: boolean;
  onPage: (page: number) => void;
};

export function ImpactPagination({ pageNo, totalPages, disabled, onPage }: Props) {
  const [input, setInput] = useState('');
  const help = useId();
  if (BigInt(totalPages) <= 1n) return null;
  const capped = BigInt(totalPages) > maxImpactPage;
  const last = capped ? maxImpactPage : Number(totalPages);
  const target = /^[1-9]\d{0,9}$/.test(input) ? Number(input) : 0;
  const valid = target > 0 && target <= last;
  const invalid = Boolean(input) && !valid;
  function go(page: number) {
    if (!disabled && page >= 1 && page <= last && page !== pageNo) onPage(page);
  }
  return <nav aria-label="引用分页" className="impact-pagination">
    <Space.Compact>
      {last > 2 && <Button disabled={disabled || pageNo === 1} aria-label="首页" onClick={() => go(1)}>首页</Button>}
      <Button disabled={disabled || pageNo === 1} onClick={() => go(pageNo - 1)}>上一页</Button>
      <Button disabled={disabled || pageNo >= last} onClick={() => go(pageNo + 1)}>下一页</Button>
      {last > 2 && !capped && <Button disabled={disabled || pageNo === last} aria-label="末页" onClick={() => go(last)}>末页</Button>}
    </Space.Compact>
    <span role="status">第 {pageNo} / {totalPages} 页</span>
    {last > 3 && <Space.Compact>
      <Input aria-label="跳转页码" inputMode="numeric" placeholder="页码" style={{ width: 88 }}
        disabled={disabled} value={input} onChange={event => setInput(event.target.value)}
        aria-invalid={invalid} aria-describedby={invalid || capped ? help : undefined} status={invalid ? 'error' : undefined}
        onPressEnter={event => {
          if (isComposingKey(event.nativeEvent) || event.repeat) return;
          event.preventDefault();
          go(target);
        }} />
      <Button disabled={disabled || !valid || target === pageNo} aria-label="跳转" onClick={() => go(target)}>跳转</Button>
    </Space.Compact>}
    {(invalid || capped) && <div role="status" id={help}>
      <Typography.Text type={invalid ? 'danger' : 'secondary'}>请输入 1 至 {last} 之间的整数页码。</Typography.Text>
    </div>}
  </nav>;
}
