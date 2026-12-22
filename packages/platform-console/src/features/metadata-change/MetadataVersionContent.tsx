import { Alert } from 'antd';
import type { MetadataSnapshot, MetadataVersionPresentation } from '../../entities/metadata-change/types';
import { contentFields, parseContent } from './versionPresentation';

type Props = { snapshot?: MetadataSnapshot; presentation?: MetadataVersionPresentation; showRaw?: boolean };
export function MetadataVersionContent({ snapshot, presentation, showRaw = true }: Props) {
  if (!snapshot) return <Alert type="info" message="此版本没有可展示的内容快照" />;
  const content = parseContent(snapshot.canonicalJson);
  return <>
    {content.valid ? <dl className="metadata-version-fields">
      {contentFields(content.value, presentation).map(field => <div className="metadata-version-field" key={field.path}>
        <dt>{field.label}</dt><dd>{field.value}</dd>
      </div>)}
    </dl> : <Alert type="warning" message="内容无法解析为 JSON，可展开原文查看" />}
    {showRaw && <details className="metadata-version-raw">
      <summary>查看原始 JSON</summary>
      <p>内容协议 v{snapshot.schemaVersion} · SHA-256：<span>{snapshot.digest}</span></p>
      <pre>{content.formatted}</pre>
    </details>}
  </>;
}
