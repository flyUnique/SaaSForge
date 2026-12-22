import { Button, Space, Typography, theme } from 'antd';

import type { FileParseArtifact } from '../../entities/file-parsing/types';
import type { FileAccessUrl } from '../../shared/api/fileApi';
import type { FieldSourceEvidence, SourceHighlight } from './fileParseSourceEvidence';
import './FileParseSourceEvidencePreview.css';

export function FileParseSourceEvidenceControls({ evidence, region, available, onSelect }: {
  evidence: FieldSourceEvidence[];
  region?: SourceHighlight | null;
  available: (artifactId: string) => boolean;
  onSelect: (highlight: SourceHighlight) => void;
}) {
  if (!region && !evidence.length) return null;
  return (
    <Space wrap className="file-parse-source-controls" aria-label="来源定位">
      {region ? <Button size="small" disabled={!available(region.artifactId)} onClick={() => onSelect(region)}>
        查看原页区域
      </Button> : null}
      {evidence.length ? <Typography.Text type="secondary">字段来源</Typography.Text> : null}
      {evidence.map(item => <Button key={item.key} size="small" aria-label={`定位字段 ${item.target}`}
        disabled={!available(item.highlight.artifactId)} onClick={() => onSelect(item.highlight)}>
        {item.target}
      </Button>)}
    </Space>
  );
}

/** All image access comes from the existing authorized preview grant for the resolved artifact. */
export function FileParseSourceEvidenceImage({ artifact, access, highlight }: {
  artifact: FileParseArtifact;
  access: FileAccessUrl;
  highlight: SourceHighlight;
}) {
  const { token } = theme.useToken();
  return (
    <svg className="file-parse-source-highlight" viewBox={`0 0 ${artifact.width} ${artifact.height}`}
      preserveAspectRatio="xMidYMid meet" role="img" aria-label={`${highlight.label} 来源高亮`}>
      <title>{highlight.label}</title>
      <image href={access.url} width={artifact.width} height={artifact.height} />
      {highlight.polygons.map((polygon, index) => <polygon key={index}
        points={polygon.map(point => `${point.x},${point.y}`).join(' ')}
        fill={token.colorPrimary} fillOpacity={0.18} stroke={token.colorPrimary} strokeWidth={2}
        vectorEffect="non-scaling-stroke" />)}
    </svg>
  );
}
