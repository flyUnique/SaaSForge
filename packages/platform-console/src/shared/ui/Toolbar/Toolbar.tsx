import { Space } from 'antd';
import type { ReactNode } from 'react';

import './Toolbar.css';

type ToolbarProps = {
  filters?: ReactNode;
  actions?: ReactNode;
};

export function Toolbar({ filters, actions }: ToolbarProps) {
  return (
    <div className="toolbar">
      <Space wrap>{filters}</Space>
      <Space wrap>{actions}</Space>
    </div>
  );
}
