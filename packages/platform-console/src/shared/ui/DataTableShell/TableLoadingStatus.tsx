import { Flex, Spin, Typography } from 'antd';

export function TableLoadingStatus({ label = '正在加载…' }: { label?: string }) {
  return <Flex role="status" align="center" justify="center" gap={8}>
    <Spin size="small" aria-hidden />
    <Typography.Text>{label}</Typography.Text>
  </Flex>;
}
