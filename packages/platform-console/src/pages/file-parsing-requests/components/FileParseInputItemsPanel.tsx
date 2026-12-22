import { Card, Descriptions } from 'antd';

import type { FileParseRequestRecord } from '../../../entities/file-parsing/types';

type FileParseInputItemsPanelProps = {
  request: FileParseRequestRecord;
};

export function FileParseInputItemsPanel({ request }: FileParseInputItemsPanelProps) {
  return (
    <Card size="small" title="输入文件">
      <Descriptions bordered size="small" column={{ xs: 1, sm: 2 }}>
        <Descriptions.Item label="文件编码">{request.inputFileCode}</Descriptions.Item>
        <Descriptions.Item label="输入项数">{request.inputItemCount}</Descriptions.Item>
        <Descriptions.Item label="工件数">{request.artifactCount}</Descriptions.Item>
        <Descriptions.Item label="候选项数">{request.candidateItemCount}</Descriptions.Item>
      </Descriptions>
    </Card>
  );
}
