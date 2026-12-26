import { useEffect, useRef, useState } from 'react';
import { Alert, Button, List, Modal, Space, Typography } from 'antd';
import type { FileParsingToolDebugApi, ToolDebugCapability, ToolDebugRun } from '../../../shared/api/fileParsingToolDebugApi';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { downloadBlob } from '../../../shared/utils/downloadBlob';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import { formatJsonWhitespace } from '../../../shared/utils/jsonFormatting';
import { toolDebugError } from './useFileParseToolDebug';

type Artifact = ToolDebugRun['artifacts'][number];
type ArtifactAction = 'preview' | 'download';
const images = new Set(['image/png', 'image/jpeg', 'image/webp', 'image/gif']);
function previewable(artifact: Artifact) { return BigInt(artifact.sizeBytes) <= 2097152n && (images.has(artifact.contentType) || ['application/pdf', 'application/json', 'text/plain'].includes(artifact.contentType)); }
export function ToolDebugArtifacts({ run, api, inputCapability, canUseAsInput, sourceDisabled, onUseAsInput }: { run: ToolDebugRun; api: FileParsingToolDebugApi; inputCapability?: ToolDebugCapability; canUseAsInput: boolean; sourceDisabled: boolean; onUseAsInput: (artifact: Artifact) => void }) {
  const epoch = useRequestEpoch();
  const [pending, setPending] = useState<{ id: string; action: ArtifactAction }>();
  const [error, setError] = useState<string>();
  const [preview, setPreview] = useState<{ filename: string; type: string; url?: string; text?: string }>();
  const objectUrl = useRef<string>();
  useEffect(() => () => { if (objectUrl.current) URL.revokeObjectURL(objectUrl.current); }, []);
  function closePreview() { epoch.invalidate('artifact'); if (objectUrl.current) URL.revokeObjectURL(objectUrl.current); objectUrl.current = undefined; setPreview(undefined); }
  function readButton(artifact: Artifact, action: ArtifactAction) {
    const loading = pending?.id === artifact.artifactId && pending.action === action;
    return { loading, disabled: Boolean(pending) && !loading, onClick: () => void read(artifact, action) };
  }
  async function read(artifact: Artifact, action: ArtifactAction) {
    if (!run.resultAvailable || pending) return;
    const current = epoch.begin('artifact'); setPending({ id: artifact.artifactId, action }); setError(undefined);
    try {
      const response = await api.artifact(run.runId, artifact.artifactId);
      if (!current()) return;
      if (action === 'download') { downloadBlob(response.blob, artifact.filename); return; }
      if (!previewable(artifact) || response.blob.size > 2097152) throw new Error('此产物超出预览范围，请下载查看');
      const type = response.contentType?.split(';')[0].trim().toLowerCase() ?? response.blob.type;
      if (type !== artifact.contentType) throw new Error('产物内容类型与声明不匹配');
      if (type === 'application/json' || type === 'text/plain') {
        const text = await response.blob.text(); if (!current()) return;
        setPreview({ filename: artifact.filename, type, text: type === 'application/json' ? formatJsonWhitespace(parseJsonSource(text).literal) : text });
      } else {
        if (objectUrl.current) URL.revokeObjectURL(objectUrl.current);
        objectUrl.current = URL.createObjectURL(response.blob);
        setPreview({ filename: artifact.filename, type, url: objectUrl.current });
      }
    } catch (failure) { if (current()) setError(toolDebugError(failure)); }
    finally { if (current()) setPending(undefined); }
  }
  function reusable(artifact: Artifact) { return canUseAsInput && inputCapability?.inputKind === 'FILE' && (!inputCapability.contentTypes.length || inputCapability.contentTypes.includes(artifact.contentType)) && BigInt(artifact.sizeBytes) <= BigInt(inputCapability.maximumInputBytes); }
  return <>
    {error && <Alert type="error" message={error} />}
    <List size="small" aria-label="工具产物" dataSource={run.artifacts} renderItem={artifact => <List.Item key={artifact.artifactId}><Space direction="vertical" style={{ minWidth: 0 }}><Typography.Text style={{ overflowWrap: 'anywhere' }}>{artifact.filename} · {artifact.sizeBytes} 字节</Typography.Text><Space wrap>{reusable(artifact) && <Button aria-label={`用作本次输入 ${artifact.filename}`} disabled={sourceDisabled || !!pending} onClick={() => onUseAsInput(artifact)}>用作本次输入</Button>}{previewable(artifact) && <Button {...readButton(artifact, 'preview')}>预览 {artifact.filename}</Button>}<Button {...readButton(artifact, 'download')}>下载 {artifact.filename}</Button></Space></Space></List.Item>} />
    <Modal open={!!preview} title={`产物预览：${preview?.filename ?? ''}`} onCancel={closePreview} footer={<Button onClick={closePreview}>关闭预览</Button>} width={800} destroyOnHidden>
      {preview?.text !== undefined && <pre className="file-parse-tool-debug-output">{preview.text}</pre>}
      {preview?.url && images.has(preview.type) && <img src={preview.url} alt={preview.filename} style={{ maxWidth: '100%', maxHeight: '70vh', objectFit: 'contain' }} />}
      {preview?.url && preview.type === 'application/pdf' && <iframe title={`PDF 预览：${preview.filename}`} src={preview.url} sandbox="" style={{ width: '100%', height: '65vh', border: 0 }} />}
    </Modal>
  </>;
}
