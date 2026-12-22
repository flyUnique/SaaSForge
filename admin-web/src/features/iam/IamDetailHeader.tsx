import { ArrowLeftOutlined } from '@ant-design/icons';
import { Button, Typography } from 'antd';
import type { ReactNode } from 'react';
import './IamDetailHeader.css';

type IamDetailHeaderProps = {
  title: string;
  backLabel: string;
  onBack: () => void;
  busy?: boolean;
  children?: ReactNode;
};

export function IamDetailHeader({ title, backLabel, onBack, busy, children }: IamDetailHeaderProps) {
  return (
    <header className="iam-detail-header">
      <div className="iam-detail-header__heading">
        <Button
          autoFocus
          aria-label={backLabel}
          title={backLabel}
          icon={<ArrowLeftOutlined />}
          disabled={busy}
          onClick={onBack}
        />
        <Typography.Title level={1} className="console-workspace-heading">
          {title}
        </Typography.Title>
      </div>
      {children}
    </header>
  );
}
