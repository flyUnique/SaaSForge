import { Empty, Typography } from 'antd';
import type { ReactNode } from 'react';
import './im-console.css';

export function ImWorkbenchHeader({ title, description, actions, level = 1 }: {
  title: string; description: string; actions?: ReactNode; level?: 1 | 2;
}) {
  return <header className="im-workbench-header">
    <div><Typography.Title level={level}>{title}</Typography.Title><p>{description}</p></div>
    {actions && <div className="im-toolbar">{actions}</div>}
  </header>;
}

export function ImEmpty({ description }: { description: string }) {
  return <div className="im-empty"><Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={description} /></div>;
}
