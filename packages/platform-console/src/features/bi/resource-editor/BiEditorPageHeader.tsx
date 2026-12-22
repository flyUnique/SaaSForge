import { ArrowLeftOutlined } from '@ant-design/icons';
import { Button, Space, Typography } from 'antd';
import { useNavigate } from 'react-router-dom';

export type BiEditorPageHeaderProps = {
  title: string;
  backTo: string;
  backLabel: string;
  subtitle?: string;
};

export function BiEditorPageHeader({
  title,
  backTo,
  backLabel,
  subtitle
}: BiEditorPageHeaderProps) {
  const navigate = useNavigate();

  return (
    <Space direction="vertical" size={4}>
      <Space align="center" wrap>
        <Button aria-label={backLabel} icon={<ArrowLeftOutlined />} onClick={() => navigate(backTo)}>
          {backLabel}
        </Button>
        <Typography.Title level={3} style={{ margin: 0 }}>
          {title}
        </Typography.Title>
      </Space>
      {subtitle && <Typography.Text type="secondary">{subtitle}</Typography.Text>}
    </Space>
  );
}
