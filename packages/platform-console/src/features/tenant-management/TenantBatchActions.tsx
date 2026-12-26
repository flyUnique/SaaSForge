import { Button, Typography } from 'antd';
import { focusOverlayButtonOnMouseDown } from '../../shared/utils/overlayFocus';
import './TenantBatchActions.css';

type BatchProps = {
  status: string;
  pending: boolean;
  bound: number;
  unbound: number;
  onClear: () => void;
  onBind: () => void;
  onUnbind: () => void;
};

export function TenantBatchActions({ status, pending, bound, unbound, onClear, onBind, onUnbind }: BatchProps) {
  return <div className="tenant-batch-actions">
    <div className="tenant-batch-actions__selection">
      <Typography.Text role="status" type="secondary">{status}</Typography.Text>
      <Button type="link" disabled={pending || !bound && !unbound} onClick={onClear}>清空选择</Button>
    </div>
    <Button disabled={pending || !unbound} onMouseDown={focusOverlayButtonOnMouseDown} onClick={onBind}>
      批量绑定{unbound ? `（${unbound}）` : ''}
    </Button>
    <Button danger disabled={pending || !bound} onMouseDown={focusOverlayButtonOnMouseDown} onClick={onUnbind}>
      批量解绑{bound ? `（${bound}）` : ''}
    </Button>
  </div>;
}
