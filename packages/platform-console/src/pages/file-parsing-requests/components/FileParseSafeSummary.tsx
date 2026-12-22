import { RightOutlined } from '@ant-design/icons';
import { Collapse, Typography } from 'antd';

import type { FileParseJsonObject } from '../../../entities/file-parsing/types';

export function FileParseSafeSummary({ value }: { value: FileParseJsonObject }) {
  if (Object.keys(value).length === 0) return <Typography.Text type="secondary">—</Typography.Text>;

  return (
    <Collapse ghost size="small" expandIcon={({ isActive }) => (
      <RightOutlined aria-hidden="true" rotate={isActive ? 90 : undefined} />
    )} items={[{
      key: 'summary',
      label: '查看摘要',
      children: (
        <pre style={{ margin: 0, maxHeight: 240, overflow: 'auto', whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
          {JSON.stringify(value, null, 2)}
        </pre>
      )
    }]} />
  );
}
