import { ArrowLeftOutlined } from '@ant-design/icons';
import { Button, Space } from 'antd';
import type { ReactNode } from 'react';
import { ConsolePageHeader } from './ConsolePageHeader';
import './ManagementWorkspace.css';

/** Layout only: each feature owns permissions, submission and navigation decisions. */
export function ManagementWorkspace({ title, description, onBack, backLabel = '返回列表', backDisabled, compactHeader = false, actions, navigation, footer, children }: {
  title: ReactNode; description?: ReactNode; onBack: () => void; backLabel?: string; backDisabled?: boolean; actions?: ReactNode; navigation?: ReactNode; footer?: ReactNode; children: ReactNode
  compactHeader?: boolean;
}) {
  const back = <Button icon={<ArrowLeftOutlined />} aria-label={backLabel} disabled={backDisabled} onClick={onBack}>{!compactHeader && backLabel}</Button>;
  const pageHeader = <ConsolePageHeader title={title} description={description} primaryAction={actions && <Space wrap>{actions}</Space>} />;
  return <section className="management-workspace">
    {compactHeader ? <div className="management-workspace__compact-heading">{back}{pageHeader}</div> : <>
      <header className="management-workspace__header">{back}</header>
      {pageHeader}
    </>}
    <div className={navigation ? 'management-workspace__layout' : undefined}>
      {navigation && <aside className="management-workspace__navigation">{navigation}</aside>}
      <div className="management-workspace__content">{children}</div>
    </div>
    {footer && <footer className="management-workspace__footer">{footer}</footer>}
  </section>;
}
