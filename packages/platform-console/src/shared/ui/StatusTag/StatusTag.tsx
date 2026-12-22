import { Tag } from 'antd';

export type StatusTone = 'success' | 'processing' | 'warning' | 'error' | 'default';

type StatusTagProps = {
  tone: StatusTone;
  children: string;
};

const toneColors: Record<StatusTone, string> = {
  success: 'success',
  processing: 'processing',
  warning: 'warning',
  error: 'error',
  default: 'default'
};

export function StatusTag({ tone, children }: StatusTagProps) {
  return <Tag color={toneColors[tone]}>{children}</Tag>;
}
