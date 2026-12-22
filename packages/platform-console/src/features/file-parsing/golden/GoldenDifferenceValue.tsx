import { Typography } from 'antd';
import type { FileParseGoldenDifferenceValueKind } from '../../../entities/file-parsing/debugTypes';
import type { JsonSourceNode } from '../../../shared/utils/jsonSource';

const omittedLabels = {
  STRING: '字符串', NUMBER: '数字', BOOLEAN: '布尔值', OBJECT: '对象', ARRAY: '数组'
};

export function GoldenDifferenceValue({ kind, value }: { kind: FileParseGoldenDifferenceValueKind; value: JsonSourceNode }) {
  if (kind === 'UNRECORDED') {
    if (value.literal === 'null') return <Typography.Text type="secondary">未提供可区分摘要（类型未记录）</Typography.Text>;
    return <><pre className="golden-literal">{value.literal}</pre><Typography.Text type="secondary">类型未记录</Typography.Text></>;
  }
  if (kind === 'MISSING') return <Typography.Text type="secondary">字段不存在</Typography.Text>;
  if (kind === 'NULL') return <Typography.Text>null（JSON空值）</Typography.Text>;
  if (value.literal === 'null') return <Typography.Text type="secondary">{omittedLabels[kind]} · 摘要已省略</Typography.Text>;
  return <pre className="golden-literal">{value.literal}</pre>;
}
