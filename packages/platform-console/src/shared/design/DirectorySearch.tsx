import { SearchOutlined } from '@ant-design/icons';
import { Button, Input, Space, Typography } from 'antd';
import type { ReactNode } from 'react';
import './DirectorySearch.css';

/** For already-authorized, bounded catalogs. Server pages keep their own query and totals. */
export function DirectorySearch({ label, placeholder, count, total, value, onChange, children, disabled, loadingMessage }: {
  label: string; placeholder: string; count: number; total: number;
  value: string; onChange: (next: string) => void; children?: ReactNode; disabled?: boolean; loadingMessage?: string;
}) {
  return <Space wrap className="directory-search">
    <Input prefix={<SearchOutlined aria-hidden />} aria-label={label} placeholder={placeholder}
      value={value} allowClear disabled={disabled}
      onChange={event => onChange(event.target.value)}
      onKeyDown={event => {
        if (event.key === 'Escape' && value && !event.nativeEvent.isComposing) {
          event.stopPropagation();
          onChange('');
        }
      }} />
    {value && <Button type="link" disabled={disabled} onClick={() => onChange('')}>清除搜索</Button>}
    <Typography.Text type="secondary" role="status">{loadingMessage ?? (value.trim() ? `匹配 ${count} / ${total} 条` : `共 ${total} 条`)}</Typography.Text>
    {children}
  </Space>;
}
