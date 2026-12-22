import { Typography } from 'antd';
import type { ReactNode } from 'react';
import './ConsolePageHeader.css';

export type ConsolePageHeaderProps = {
  title: ReactNode;
  description?: ReactNode;
  primaryAction?: ReactNode;
  status?: ReactNode;
};

/** Shared composition of Ant Design typography and caller-owned actions. */
export function ConsolePageHeader({ title, description, primaryAction, status }: ConsolePageHeaderProps) {
  return <header className="console-page-header">
    <div className="console-page-header__main">
      <div>
        <Typography.Title level={1}>{title}</Typography.Title>
        {description && <Typography.Paragraph type="secondary">{description}</Typography.Paragraph>}
      </div>
      {primaryAction && <div className="console-page-header__primary">{primaryAction}</div>}
    </div>
    {status && <div className="console-page-header__context">{status}</div>}
  </header>;
}
